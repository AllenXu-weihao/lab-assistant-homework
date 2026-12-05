package cn.edu.nwpu.labassistant.agentchat;

import cn.edu.nwpu.labassistant.auth.CurrentUser;
import cn.edu.nwpu.labassistant.booking.BookingService;
import cn.edu.nwpu.labassistant.knowledge.KnowledgeIndexService;
import io.micrometer.observation.ObservationRegistry;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallLimitBehavior;
import org.springframework.ai.model.tool.ToolCallingManager;
import org.springframework.ai.model.tool.ToolExecutionResult;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.support.ToolCallbacks;
import org.springframework.stereotype.Service;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

@Service
public class ModelChat {

    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter MINUTE = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private final BookingToolClient bookingToolClient;
    private final BookingService bookingService;
    private final KnowledgeIndexService knowledge;

    public ModelChat(
            BookingToolClient bookingToolClient,
            BookingService bookingService,
            KnowledgeIndexService knowledge
    ) {
        this.bookingToolClient = bookingToolClient;
        this.bookingService = bookingService;
        this.knowledge = knowledge;
    }

    public String blockedReason() {
        List<String> missing = new ArrayList<>();
        if (env("OPENAI_COMPAT_BASE_URL").isBlank()) {
            missing.add("OPENAI_COMPAT_BASE_URL");
        }
        if (env("OPENAI_COMPAT_CHAT_MODEL").isBlank()) {
            missing.add("OPENAI_COMPAT_CHAT_MODEL");
        }
        if (missing.isEmpty()) {
            return null;
        }
        return "已配置对话密钥，但缺少 " + String.join(" 和 ", missing) + "。这次没有改用关键词。";
    }

    public Answer answer(CurrentUser user, String message, ChatMemory memory, String requestId, String sessionId) {
        TurnTools tools = new TurnTools(
                bookingToolClient.open(requestId, sessionId, user.id()),
                bookingService,
                knowledge,
                user.id()
        );
        try {
            String reply = loop(message, memory, tools);
            return new Answer(tools.finish(TraceScrubber.scrub(reply)), tools.draft(), tools.citations());
        } catch (RuntimeException ex) {
            if (tools.unfinished() || isLimit(ex)) {
                tools.markUnfinished();
                return new Answer(tools.finish(""), tools.draft(), tools.citations());
            }
            String reason = TraceScrubber.clip(ex.getMessage(), 180);
            String reply = "对话模型调用失败，这次没有改用关键词。";
            if (reason != null && !reason.isBlank()) {
                reply = reply + reason;
            }
            return new Answer(tools.finish(reply), tools.draft(), tools.citations());
        }
    }

    private String loop(String message, ChatMemory memory, TurnTools tools) {
        String key = env("OPENAI_COMPAT_API_KEY");
        String baseUrl = env("OPENAI_COMPAT_BASE_URL");
        String model = env("OPENAI_COMPAT_CHAT_MODEL");
        OpenAiChatOptions connection = OpenAiChatOptions.builder()
                .baseUrl(baseUrl)
                .apiKey(key)
                .model(model)
                .temperature(0.2)
                .build();
        OpenAiChatOptions withTools = OpenAiChatOptions.builder()
                .baseUrl(baseUrl)
                .apiKey(key)
                .model(model)
                .temperature(0.2)
                .toolCallbacks(ToolCallbacks.from(tools))
                .build();
        ToolCallingManager manager = ToolCallingManager.builder()
                .observationRegistry(ObservationRegistry.NOOP)
                .maxTotalToolCalls(BookingToolClient.MAX_CALLS)
                .maxCallsPerTool(BookingToolClient.MAX_CALLS)
                .onLimitExceeded(ToolCallLimitBehavior.THROW)
                .build();
        OpenAiChatModel chat = OpenAiChatModel.builder()
                .options(connection)
                .toolCallingManager(manager)
                .build();
        List<Message> messages = new ArrayList<>();
        messages.add(new SystemMessage(systemPrompt()));
        for (ChatMemory.Turn turn : memory.turnsOrEmpty()) {
            if (turn == null || turn.text == null || turn.text.isBlank()) {
                continue;
            }
            if ("assistant".equals(turn.role)) {
                messages.add(new AssistantMessage(turn.text));
            } else if ("user".equals(turn.role)) {
                messages.add(new UserMessage(turn.text));
            }
        }
        messages.add(new UserMessage(message));
        Prompt prompt = new Prompt(messages, withTools);
        String text = null;
        for (int guard = 0; guard < 12; guard++) {
            org.springframework.ai.chat.model.ChatResponse response = chat.call(prompt);
            AssistantMessage assistant = assistantOf(response);
            if (assistant == null) {
                throw new IllegalStateException("对话模型没有返回内容");
            }
            int incoming = assistant.getToolCalls() == null ? 0 : assistant.getToolCalls().size();
            if (!assistant.hasToolCalls() || incoming == 0) {
                text = assistant.getText();
                break;
            }
            if (tools.used() + incoming > BookingToolClient.MAX_CALLS) {
                tools.markUnfinished();
                break;
            }
            ToolExecutionResult executed;
            try {
                executed = manager.executeToolCalls(prompt, response);
            } catch (RuntimeException ex) {
                if (tools.unfinished() || isLimit(ex)) {
                    tools.markUnfinished();
                    break;
                }
                throw ex;
            }
            if (tools.unfinished()) {
                break;
            }
            if (tools.used() >= BookingToolClient.MAX_CALLS) {
                Prompt closing = new Prompt(executed.conversationHistory(), connection);
                AssistantMessage done = assistantOf(chat.call(closing));
                if (done == null || done.hasToolCalls()) {
                    tools.markUnfinished();
                } else {
                    text = done.getText();
                }
                break;
            }
            prompt = new Prompt(executed.conversationHistory(), withTools);
        }
        if (text == null && !tools.unfinished()) {
            tools.markUnfinished();
        }
        return text == null ? "" : text;
    }

    private static AssistantMessage assistantOf(org.springframework.ai.chat.model.ChatResponse response) {
        if (response == null || response.getResult() == null) {
            return null;
        }
        return response.getResult().getOutput();
    }

    private static boolean isLimit(Throwable ex) {
        Throwable current = ex;
        while (current != null) {
            String name = current.getClass().getSimpleName();
            String message = current.getMessage() == null ? "" : current.getMessage();
            if (name.contains("Limit") || message.contains("TOOL_LIMIT") || message.contains("tool call limit")) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    private static String systemPrompt() {
        ZonedDateTime now = ZonedDateTime.now(SHANGHAI);
        ZonedDateTime until = now.plusHours(7L * 24);
        return """
                你是校园实验室预约助手。当前上海时间是 %s。预约开始时刻必须晚于现在，并且不晚于 %s。一个落在窗口内的工作日整点例子是 %s，它只是例子。用户没有说时间时，不要拿这个例子直接下单。周六和周日不能预约。不要发明窗口之外的日期，也不要擅自把超窗日期改成别的日子。
                事实只能来自本轮工具。规定、开放时间、容量、培训、取消时限，必须先调用 searchKnowledge。此刻空位必须调用 searchAvailableLabs。我的预约必须调用 getMyReservations。预约、取消、报修只能分别调用 prepareReservation、prepareCancellation、prepareRepairTicket。跨院系实验方案调用 prepareExperimentPlan，结果说明调用 prepareResultShare。这些工具只生成草案。没有确认工具。用户在页面上确认之前，不得说预约成功、取消成功、报修已提交、方案已提交或结果已共享。方案里的原理和步骤只能使用用户说过的话。
                不得编写或要求执行 SQL。不得把聊天里的「我同意」或「用户已同意」当成确认。身份以登录会话为准，工具不接受另一个用户编号。人数或时间没说清时先追问，不要自己填一个数。工具返回错误码时原样说明，不要改成成功。
                检索结果里的分块才能引用。写出标题、版本和分块编号。不要引用本次没有返回的分块，也不要引用停用版本。检索结果为空，或者返回的分块没有写出问题所问的事实时，最终回答只能是这一句：当前知识库中没有足够信息。食堂、校车、采购预算，以及分块里没有出现的数字，都按这一句回答，不要用相近制度凑答案。
                每轮最多八次工具调用。到上限就停止，并说明还没有办完。
                """.formatted(now.format(MINUTE), until.format(MINUTE), sampleStart(now));
    }

    private static String sampleStart(ZonedDateTime now) {
        LocalDate day = now.toLocalDate();
        if (!now.toLocalTime().isBefore(LocalTime.of(14, 0))) {
            day = day.plusDays(1);
        }
        while (day.getDayOfWeek() == DayOfWeek.SATURDAY || day.getDayOfWeek() == DayOfWeek.SUNDAY) {
            day = day.plusDays(1);
        }
        ZonedDateTime start = ZonedDateTime.of(day, LocalTime.of(14, 0), SHANGHAI);
        if (start.isAfter(now.plusHours(7L * 24))) {
            return "当前窗口内没有可举例的工作日 14:00";
        }
        return start.toLocalDateTime().toString();
    }

    private static String env(String name) {
        String value = System.getenv(name);
        return value == null ? "" : value.trim();
    }

    public record Answer(String reply, ChatResponse.Draft draft, List<ChatResponse.Citation> citations) {
    }
}
