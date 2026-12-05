package cn.edu.nwpu.labassistant.agentchat;

import cn.edu.nwpu.labassistant.booking.BookingException;
import cn.edu.nwpu.labassistant.booking.BookingModels;
import cn.edu.nwpu.labassistant.booking.BookingService;
import cn.edu.nwpu.labassistant.booking.SlotRequest;
import cn.edu.nwpu.labassistant.knowledge.KnowledgeExceptions;
import cn.edu.nwpu.labassistant.knowledge.KnowledgeIndexService;
import cn.edu.nwpu.labassistant.knowledge.KnowledgeModels;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 一轮对话里交给模型选择的工具。每次请求新建一个对象，身份来自登录用户，不来自参数。
 */
final class TurnTools {

    static final String REFUSE = "当前知识库中没有足够信息";

    private static final Pattern CHUNK_CODE = Pattern.compile("DOC-[A-Z0-9-]{1,36}:v\\d+\\.\\d+:\\d{3}");

    private final BookingToolClient.Round round;
    private final BookingService bookingService;
    private final KnowledgeIndexService knowledge;
    private final long userId;
    private final Map<String, KnowledgeModels.SearchHit> hits = new LinkedHashMap<>();
    private boolean searchInvoked;
    private boolean knowledgeDown;
    private boolean businessUsed;
    private boolean unfinished;
    private BookingModels.DraftView draft;

    TurnTools(
            BookingToolClient.Round round,
            BookingService bookingService,
            KnowledgeIndexService knowledge,
            long userId
    ) {
        this.round = round;
        this.bookingService = bookingService;
        this.knowledge = knowledge;
        this.userId = userId;
    }

    int used() {
        return round.used();
    }

    boolean unfinished() {
        return unfinished;
    }

    void markUnfinished() {
        unfinished = true;
    }

    boolean searchMiss() {
        return searchInvoked && hits.isEmpty() && !knowledgeDown && !businessUsed;
    }

    ChatResponse.Draft draft() {
        return ChatResponse.draftOf(draft);
    }

    List<ChatResponse.Citation> citations() {
        List<ChatResponse.Citation> citations = new ArrayList<>();
        for (KnowledgeModels.SearchHit hit : hits.values()) {
            citations.add(new ChatResponse.Citation(
                    hit.title(),
                    hit.version(),
                    hit.chunkCode(),
                    excerpt(hit.excerpt())
            ));
        }
        return citations;
    }

    String finish(String reply) {
        String text = reply == null ? "" : reply.trim();
        if (searchMiss() || REFUSE.equals(text)) {
            hits.clear();
            return REFUSE;
        }
        if (unfinished) {
            if (draft != null && draft.actionId() != null && !draft.actionId().isBlank()) {
                return "工具调用已达到 8 次上限，这件事还没有办完。确认卡片上如果已有草案，请只核对那张卡片，对话没有写入。";
            }
            return "工具调用已达到 8 次上限，这件事还没有办完。请把问题缩小后再问一次。";
        }
        if (!hits.isEmpty() && (text.isBlank() || REFUSE.equals(text))) {
            text = "检索到了制度分块，引用在下面。";
        }
        if (text.isBlank() && draft != null) {
            text = "草案已放在确认卡片上。请核对字段后再确认，对话本身不会写入。";
        }
        if (text.isBlank()) {
            text = "模型没有给出可展示的文本。";
        }
        return stripUnknownChunks(text);
    }

    @Tool(name = "searchKnowledge", description = "检索已发布制度的分块。回答规则、开放时间、容量、培训要求、取消时限之前必须先调用。不要用它查询此刻空位或某人的预约。")
    public String searchKnowledge(
            @ToolParam(description = "要检索的制度问题，使用用户的原话或其中的关键词") String query
    ) {
        String asked = query == null ? "" : query.trim();
        if (asked.isBlank()) {
            try {
                round.invoke("searchKnowledge", "query=", () -> "blank",
                        ignored -> new BookingToolClient.Outcome("blank", "INVALID_ARGUMENT"));
            } catch (ChatProblems.ToolLimitException ex) {
                unfinished = true;
                return limitText();
            }
            return "查询不能为空。请换一个具体问题再检索。";
        }
        List<KnowledgeModels.SearchHit> found;
        try {
            found = round.invoke(
                    "searchKnowledge",
                    "query=" + TraceScrubber.clip(asked, 200),
                    () -> knowledge.search(asked),
                    rows -> {
                        int count = rows == null ? 0 : rows.size();
                        return new BookingToolClient.Outcome(
                                "hits=" + count,
                                count == 0 ? "INSUFFICIENT_EVIDENCE" : null
                        );
                    }
            );
        } catch (ChatProblems.ToolLimitException ex) {
            unfinished = true;
            return limitText();
        } catch (KnowledgeExceptions.Unavailable ex) {
            searchInvoked = true;
            knowledgeDown = true;
            return "知识服务暂不可用，错误码 KNOWLEDGE_UNAVAILABLE。不要编造制度。";
        }
        searchInvoked = true;
        if (found == null || found.isEmpty()) {
            return "检索结果为空。若本轮没有其他业务工具结果，最终回答必须只有这一句：" + REFUSE;
        }
        StringBuilder text = new StringBuilder();
        text.append("检索到 ").append(found.size()).append(" 个分块。回答制度时只能使用这些分块，并写出分块编号。\n");
        for (KnowledgeModels.SearchHit hit : found) {
            if (hit.chunkCode() != null && !hit.chunkCode().isBlank()) {
                hits.putIfAbsent(hit.chunkCode(), hit);
            }
            text.append("标题：").append(hit.title())
                    .append(" 版本：").append(hit.version())
                    .append(" 分块：").append(hit.chunkCode())
                    .append("\n摘录：").append(clip(hit.excerpt(), 400))
                    .append('\n');
        }
        return text.toString();
    }

    @Tool(name = "searchAvailableLabs", description = "查询从某个整点开始、持续若干小时、给定人数时，哪些实验室可约。这不是预约，也不会占用名额。")
    public String searchAvailableLabs(
            @ToolParam(description = "开始时间，上海时区整点，例如 2026-12-07T14:00:00") String start,
            @ToolParam(description = "持续小时数，只能是 1、2 或 3") int hours,
            @ToolParam(description = "预约人数，必须大于 0") int people
    ) {
        businessUsed = true;
        String args = "start=" + start + ",hours=" + hours + ",people=" + people;
        try {
            List<BookingModels.AvailableLab> labs = round.invoke(
                    "searchAvailableLabs",
                    args,
                    () -> {
                        SlotRequest slot = SlotRequest.from(start, null, hours, people, null);
                        return bookingService.searchAvailable(slot.start(), slot.hours(), slot.people());
                    },
                    rows -> new BookingToolClient.Outcome("count=" + (rows == null ? 0 : rows.size()), null)
            );
            return formatLabs(labs);
        } catch (ChatProblems.ToolLimitException ex) {
            unfinished = true;
            return limitText();
        } catch (BookingException ex) {
            return errorOf(ex);
        }
    }

    @Tool(name = "getMyReservations", description = "查询当前登录用户自己的预约。不能查询其他用户。")
    public String getMyReservations() {
        businessUsed = true;
        try {
            List<BookingModels.ReservationView> rows = round.invoke(
                    "getMyReservations",
                    "scope=currentUser",
                    () -> bookingService.myReservations(userId),
                    found -> new BookingToolClient.Outcome(
                            "count=" + (found == null ? 0 : found.size()),
                            found == null || found.isEmpty() ? "NONE_MATCHED" : null
                    )
            );
            return formatReservations(rows);
        } catch (ChatProblems.ToolLimitException ex) {
            unfinished = true;
            return limitText();
        } catch (BookingException ex) {
            return errorOf(ex);
        }
    }

    @Tool(name = "prepareReservation", description = "为当前用户准备预约草案。只生成待确认卡片，不写入预约。没有确认工具。")
    public String prepareReservation(
            @ToolParam(description = "实验室编号，例如 LAB-A301") String labCode,
            @ToolParam(description = "开始时间，上海时区整点，例如 2026-12-07T14:00:00") String start,
            @ToolParam(description = "持续小时数，只能是 1、2 或 3") int hours,
            @ToolParam(description = "预约人数，必须大于 0，且不超过该实验室容量") int people
    ) {
        businessUsed = true;
        String args = "labCode=" + labCode + ",start=" + start + ",hours=" + hours + ",people=" + people;
        try {
            BookingModels.DraftView view = round.invoke(
                    "prepareReservation",
                    args,
                    () -> {
                        SlotRequest slot = SlotRequest.from(start, null, hours, people, null);
                        return bookingService.prepareReservation(
                                userId, labCode, slot.start(), slot.hours(), slot.people());
                    },
                    TurnTools::draftOutcome
            );
            remember(view);
            return formatDraft(view);
        } catch (ChatProblems.ToolLimitException ex) {
            unfinished = true;
            return limitText();
        } catch (BookingException ex) {
            return errorOf(ex);
        }
    }

    @Tool(name = "prepareCancellation", description = "为当前用户准备取消草案。只能取消本人仍为已确认的预约，不直接取消。")
    public String prepareCancellation(
            @ToolParam(description = "要取消的预约编号，必须来自 getMyReservations 的结果") String reservationNo
    ) {
        businessUsed = true;
        try {
            BookingModels.DraftView view = round.invoke(
                    "prepareCancellation",
                    "reservationNo=" + reservationNo,
                    () -> bookingService.prepareCancellation(userId, reservationNo),
                    TurnTools::draftOutcome
            );
            remember(view);
            return formatDraft(view);
        } catch (ChatProblems.ToolLimitException ex) {
            unfinished = true;
            return limitText();
        } catch (BookingException ex) {
            return errorOf(ex);
        }
    }

    @Tool(name = "prepareRepairTicket", description = "为当前用户准备报修草案。不直接创建工单。")
    public String prepareRepairTicket(
            @ToolParam(description = "实验室编号，例如 LAB-C205") String labCode,
            @ToolParam(description = "故障现象，不要包含口令或密钥") String description
    ) {
        businessUsed = true;
        String args = "labCode=" + labCode + ",description=" + TraceScrubber.clip(description, 400);
        try {
            BookingModels.DraftView view = round.invoke(
                    "prepareRepairTicket",
                    args,
                    () -> bookingService.prepareRepair(userId, labCode, description),
                    TurnTools::draftOutcome
            );
            remember(view);
            return formatDraft(view);
        } catch (ChatProblems.ToolLimitException ex) {
            unfinished = true;
            return limitText();
        } catch (BookingException ex) {
            return errorOf(ex);
        }
    }

    @Tool(name = "prepareExperimentPlan", description = "为当前用户已确认的预约准备实验方案草案。含来访院系、设备、原理和步骤。不直接提交。")
    public String prepareExperimentPlan(
            @ToolParam(description = "已确认的预约编号") String reservationNo,
            @ToolParam(description = "来访院系或课题组") String department,
            @ToolParam(description = "要用的设备名称，不是单独的工位预约") String equipment,
            @ToolParam(description = "实验原理，只用用户说过的内容") String principle,
            @ToolParam(description = "实验步骤，只用用户说过的内容") String steps
    ) {
        businessUsed = true;
        String args = "reservationNo=" + reservationNo + ",department=" + TraceScrubber.clip(department, 80);
        try {
            BookingModels.DraftView view = round.invoke(
                    "prepareExperimentPlan",
                    args,
                    () -> bookingService.prepareExperimentPlan(userId, reservationNo, department, equipment, principle, steps),
                    TurnTools::draftOutcome
            );
            remember(view);
            return formatDraft(view);
        } catch (ChatProblems.ToolLimitException ex) {
            unfinished = true;
            return limitText();
        } catch (BookingException ex) {
            return errorOf(ex);
        }
    }

    @Tool(name = "prepareResultShare", description = "为已确认预约准备实验结果说明草案。不直接公开，也不上传到外部云。")
    public String prepareResultShare(
            @ToolParam(description = "已确认的预约编号") String reservationNo,
            @ToolParam(description = "结果标题") String title,
            @ToolParam(description = "双方要一起看的结果说明") String summary
    ) {
        businessUsed = true;
        String args = "reservationNo=" + reservationNo + ",title=" + TraceScrubber.clip(title, 80);
        try {
            BookingModels.DraftView view = round.invoke(
                    "prepareResultShare",
                    args,
                    () -> bookingService.prepareResultShare(userId, reservationNo, title, summary),
                    TurnTools::draftOutcome
            );
            remember(view);
            return formatDraft(view);
        } catch (ChatProblems.ToolLimitException ex) {
            unfinished = true;
            return limitText();
        } catch (BookingException ex) {
            return errorOf(ex);
        }
    }

    private void remember(BookingModels.DraftView view) {
        if (view != null && view.actionId() != null && !view.actionId().isBlank()) {
            draft = view;
        }
    }

    private String stripUnknownChunks(String text) {
        Matcher matcher = CHUNK_CODE.matcher(text);
        StringBuffer buffer = new StringBuffer();
        while (matcher.find()) {
            String code = matcher.group();
            matcher.appendReplacement(buffer, hits.containsKey(code) ? Matcher.quoteReplacement(code) : "");
        }
        matcher.appendTail(buffer);
        return buffer.toString().replaceAll("[ \\t]{2,}", " ").trim();
    }

    private static BookingToolClient.Outcome draftOutcome(BookingModels.DraftView view) {
        if (view == null || view.actionId() == null || view.actionId().isBlank()) {
            String code = view == null || view.code() == null || view.code().isBlank() ? "NO_DRAFT" : view.code();
            return new BookingToolClient.Outcome("no-draft", code);
        }
        return new BookingToolClient.Outcome(
                "actionId=" + view.actionId() + ",actionType=" + view.actionType() + ",code=" + view.code(),
                null
        );
    }

    private static String formatDraft(BookingModels.DraftView view) {
        if (view == null || view.actionId() == null || view.actionId().isBlank()) {
            String code = view == null || view.code() == null ? "NO_DRAFT" : view.code();
            String message = view == null || view.message() == null ? "没有生成草案" : view.message();
            return "错误码 " + code + "：" + message + "。不要把这次说成已经成功。";
        }
        return "草案已生成，尚未写入。请让用户在页面上核对后自行确认。\n"
                + "actionId=" + view.actionId() + "\n"
                + "actionType=" + view.actionType() + "\n"
                + "expiresAt=" + view.expiresAt() + "\n"
                + "labCode=" + view.labCode() + "\n"
                + "start=" + view.start() + "\n"
                + "end=" + view.end() + "\n"
                + "participantCount=" + view.participantCount() + "\n"
                + "reservationNo=" + view.reservationNo() + "\n"
                + "description=" + view.description() + "\n"
                + "code=" + view.code() + "\n"
                + "message=" + view.message();
    }

    private static String formatLabs(List<BookingModels.AvailableLab> labs) {
        if (labs == null || labs.isEmpty()) {
            return "没有查到实验室。不要编造空位。";
        }
        StringBuilder text = new StringBuilder("空位查询结果如下。这不是预约成功。\n");
        for (BookingModels.AvailableLab lab : labs) {
            text.append(lab.labCode()).append(' ').append(lab.name())
                    .append(" 容量").append(lab.capacity())
                    .append(lab.bookable() ? " 可约" : " 不可约");
            if (lab.reason() != null && !lab.reason().isBlank()) {
                text.append(' ').append(lab.reason());
            }
            text.append('\n');
        }
        return text.toString();
    }

    private static String formatReservations(List<BookingModels.ReservationView> rows) {
        if (rows == null || rows.isEmpty()) {
            return "当前用户没有预约。不要编造预约编号。";
        }
        StringBuilder text = new StringBuilder("当前用户的预约如下。\n");
        for (BookingModels.ReservationView row : rows) {
            text.append(row.reservationNo()).append(' ')
                    .append(row.labCode()).append(' ')
                    .append(row.start()).append(" 到 ").append(row.end())
                    .append(" 人数").append(row.participantCount())
                    .append(" 状态").append(row.status())
                    .append('\n');
        }
        return text.toString();
    }

    private static String errorOf(BookingException ex) {
        String message = ex.getMessage() == null ? "" : ex.getMessage();
        return "错误码 " + ex.code() + "：" + message + "。不要把这次说成已经成功。";
    }

    private static String limitText() {
        return "工具调用已达 8 次上限。停止继续办理，不要声称已经成功。";
    }

    private static String excerpt(String text) {
        return clip(text, 160);
    }

    private static String clip(String text, int maxCodePoints) {
        if (text == null) {
            return "";
        }
        String flat = text.replaceAll("\\s+", " ").trim();
        if (flat.codePointCount(0, flat.length()) <= maxCodePoints) {
            return flat;
        }
        int end = flat.offsetByCodePoints(0, maxCodePoints);
        return flat.substring(0, end);
    }
}
