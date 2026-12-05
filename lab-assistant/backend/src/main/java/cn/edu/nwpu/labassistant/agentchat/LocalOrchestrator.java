package cn.edu.nwpu.labassistant.agentchat;

import cn.edu.nwpu.labassistant.auth.CurrentUser;
import cn.edu.nwpu.labassistant.booking.BookingModels;
import cn.edu.nwpu.labassistant.knowledge.KnowledgeExceptions;
import cn.edu.nwpu.labassistant.knowledge.KnowledgeIndexService;
import cn.edu.nwpu.labassistant.knowledge.KnowledgeModels;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

@Service
public class LocalOrchestrator {

    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");

    private final BookingToolClient bookingToolClient;
    private final KnowledgeIndexService knowledgeIndexService;

    public LocalOrchestrator(BookingToolClient bookingToolClient, KnowledgeIndexService knowledgeIndexService) {
        this.bookingToolClient = bookingToolClient;
        this.knowledgeIndexService = knowledgeIndexService;
    }

    public Outcome run(CurrentUser user, String message, ChatMemory memory, String requestId, String sessionId) {
        LocalDate today = LocalDate.now(SHANGHAI);
        UtteranceParser.Intent previous = memory.intent();
        UtteranceParser.Parsed parsed = UtteranceParser.parse(message, today, previous);
        if (parsed.intent() != null && previous != null && parsed.intent() != previous) {
            memory.clearSlots();
        }
        memory.apply(parsed);
        if (parsed.problem() != null) {
            String reply = parsed.problem();
            if (parsed.date() != null) {
                reply = "日期按 " + parsed.date() + " 计。" + reply;
            }
            return Outcome.text(reply);
        }
        UtteranceParser.Intent intent = memory.intent();
        if (intent == null) {
            return Outcome.text("请说明你是要查规定、查空位、预约、取消，还是报修。");
        }
        BookingToolClient.Round tools = bookingToolClient.open(requestId, sessionId, user.id());
        return switch (intent) {
            case RULE -> rules(tools, message);
            case AVAILABILITY -> schedule(tools, memory, message, false);
            case RESERVE -> schedule(tools, memory, message, true);
            case CANCEL -> cancel(tools, message, parsed);
            case REPAIR -> repair(tools, memory);
        };
    }

    private Outcome rules(BookingToolClient.Round tools, String message) {
        String query = TraceScrubber.scrub(message);
        if (query == null || query.isBlank()) {
            return Outcome.text("当前知识库没有足够信息。我不能另编规定。");
        }
        List<KnowledgeModels.SearchHit> hits;
        try {
            hits = tools.invoke(
                    "searchKnowledge",
                    "query=" + TraceScrubber.clip(query, 200),
                    () -> knowledgeIndexService.search(query),
                    found -> {
                        int count = found == null ? 0 : found.size();
                        return new BookingToolClient.Outcome(
                                "hits=" + count,
                                count == 0 ? "INSUFFICIENT_EVIDENCE" : null
                        );
                    }
            );
        } catch (ChatProblems.ToolLimitException ex) {
            return Outcome.text("工具调用已达 8 次上限，知识检索没有执行。");
        } catch (KnowledgeExceptions.Unavailable ex) {
            return Outcome.text("知识检索失败，知识库暂不可用。我不能改用记忆回答这条规定。");
        } catch (RuntimeException ex) {
            return Outcome.text("知识检索失败。我不能改用记忆回答这条规定。");
        }
        if (hits == null || hits.isEmpty()) {
            return Outcome.text("当前知识库没有足够信息。我不能另编规定。");
        }
        StringBuilder reply = new StringBuilder("检索到以下已发布内容：");
        int limit = Math.min(hits.size(), 6);
        for (int i = 0; i < limit; i++) {
            KnowledgeModels.SearchHit hit = hits.get(i);
            reply.append("《").append(text(hit.title())).append("》")
                    .append("版本 ").append(text(hit.version()))
                    .append("，分块 ").append(text(hit.chunkCode()))
                    .append("。摘录：").append(excerpt(hit.excerpt()));
        }
        reply.append("未在以上摘录中出现的规定，我不能补充。");
        return Outcome.text(reply.toString());
    }

    private Outcome schedule(BookingToolClient.Round tools, ChatMemory memory, String message, boolean prepare) {
        LocalDate date = parseDate(memory.date);
        LocalTime start = parseTime(memory.start);
        Integer hours = memory.hours;
        Integer people = memory.people;
        List<String> missing = new ArrayList<>();
        if (date == null) {
            missing.add("日期");
        }
        if (start == null) {
            missing.add("开始时间（整点）");
        }
        if (hours == null) {
            missing.add("时长（1、2或3小时）");
        }
        if (people == null) {
            missing.add("人数");
        }
        if (!missing.isEmpty()) {
            StringBuilder reply = new StringBuilder();
            if (date != null) {
                reply.append("日期按 ").append(date).append(" 计。");
            }
            reply.append("还需要补充：").append(String.join("、", missing)).append("。");
            return Outcome.text(reply.toString());
        }
        if (hours < 1 || hours > 3 || people < 1 || start.getMinute() != 0 || start.getSecond() != 0) {
            return Outcome.text("日期、整点开始时间、1 到 3 小时的时长和人数都要来自你的原话。没有生成草案。");
        }
        LocalDateTime slot = LocalDateTime.of(date, start);
        List<BookingModels.AvailableLab> found;
        try {
            found = tools.searchAvailable(slot, hours, people);
        } catch (ChatProblems.ToolLimitException ex) {
            return Outcome.text("工具调用已达 8 次上限，没有查询空位，也没有生成草案。");
        } catch (RuntimeException ex) {
            return Outcome.text(failure(ex, "查询空位失败。"));
        }
        List<BookingModels.AvailableLab> all = found == null ? List.of() : found;
        String labCode = memory.labCode;
        List<BookingModels.AvailableLab> scoped = labCode == null
                ? all
                : all.stream().filter(lab -> labCode.equals(lab.labCode())).toList();
        StringBuilder reply = new StringBuilder("日期按 ").append(date).append(" 计。");
        if (needsEquipmentNote(message) && labCode == null) {
            reply.append("空位查询不能按设备过滤，下面是服务返回的实验室。");
        }
        if (labCode != null && scoped.isEmpty()) {
            reply.append("查询结果里没有 ").append(labCode).append("，不能把它当成可预约。没有生成草案。");
            if (!all.isEmpty()) {
                reply.append("本次返回：").append(formatLabs(all));
            }
            return Outcome.text(reply.toString());
        }
        reply.append(formatLabs(scoped));
        if (!prepare) {
            reply.append("这是空位查询，没有生成草案。");
            return Outcome.text(reply.toString());
        }
        long bookable = scoped.stream().filter(BookingModels.AvailableLab::bookable).count();
        if (scoped.size() == 1 && bookable == 1) {
            try {
                BookingModels.DraftView view = tools.prepareReservation(scoped.get(0).labCode(), slot, hours, people);
                return finishDraft(reply.toString(), view);
            } catch (ChatProblems.ToolLimitException ex) {
                reply.append("工具调用已达 8 次上限，没有生成草案。");
                return Outcome.text(reply.toString());
            } catch (RuntimeException ex) {
                reply.append(failure(ex, "准备预约草案失败。"));
                return Outcome.text(reply.toString());
            }
        }
        if (bookable == 0) {
            reply.append("没有可预约的实验室，没有生成草案。");
            return Outcome.text(reply.toString());
        }
        reply.append("有多间实验室，请回复实验室编号。选定之前不会生成草案。");
        return Outcome.text(reply.toString());
    }

    private Outcome cancel(BookingToolClient.Round tools, String message, UtteranceParser.Parsed parsed) {
        List<BookingModels.ReservationView> rows;
        try {
            rows = tools.myReservations();
        } catch (ChatProblems.ToolLimitException ex) {
            return Outcome.text("工具调用已达 8 次上限，没有查询预约，也没有生成草案。");
        } catch (RuntimeException ex) {
            return Outcome.text(failure(ex, "查询预约失败。"));
        }
        List<BookingModels.ReservationView> all = rows == null ? List.of() : rows;
        List<BookingModels.ReservationView> matched = new ArrayList<>(all);
        if (parsed.reservationNo() != null) {
            matched = all.stream()
                    .filter(row -> parsed.reservationNo().equals(row.reservationNo()))
                    .toList();
            if (matched.isEmpty()) {
                return Outcome.text("编号 " + parsed.reservationNo() + " 不在你的预约里。我不能取消它，也没有生成草案。");
            }
        } else {
            List<BookingModels.ReservationView> mentioned = all.stream()
                    .filter(row -> row.reservationNo() != null && !row.reservationNo().isBlank()
                            && message.contains(row.reservationNo()))
                    .toList();
            if (!mentioned.isEmpty()) {
                matched = mentioned;
            } else if (parsed.date() != null) {
                String day = parsed.date().toString();
                matched = all.stream()
                        .filter(row -> row.start() != null && row.start().startsWith(day))
                        .toList();
            } else if (parsed.labCode() != null) {
                matched = all.stream()
                        .filter(row -> parsed.labCode().equals(row.labCode()))
                        .toList();
            }
        }
        if (matched.isEmpty()) {
            return Outcome.text("没有查到符合条件的预约，没有生成草案。");
        }
        List<BookingModels.ReservationView> confirmed = matched.stream()
                .filter(row -> "CONFIRMED".equals(row.status()))
                .toList();
        if (confirmed.size() != 1) {
            StringBuilder reply = new StringBuilder();
            if (confirmed.isEmpty()) {
                reply.append("没有可取消的 CONFIRMED 预约，没有生成草案。");
            } else {
                reply.append("有多条预约，请回复要取消的预约编号。选定之前不会生成草案。");
            }
            reply.append(formatReservations(confirmed.isEmpty() ? matched : confirmed));
            return Outcome.text(reply.toString());
        }
        String reservationNo = confirmed.get(0).reservationNo();
        try {
            BookingModels.DraftView view = tools.prepareCancellation(reservationNo);
            return finishDraft("", view);
        } catch (ChatProblems.ToolLimitException ex) {
            return Outcome.text("工具调用已达 8 次上限，没有生成取消草案。");
        } catch (RuntimeException ex) {
            return Outcome.text(failure(ex, "准备取消草案失败。"));
        }
    }

    private Outcome repair(BookingToolClient.Round tools, ChatMemory memory) {
        List<String> missing = new ArrayList<>();
        if (memory.labCode == null || memory.labCode.isBlank()) {
            missing.add("实验室编号");
        }
        if (memory.description == null || memory.description.isBlank()) {
            missing.add("故障描述");
        }
        if (!missing.isEmpty()) {
            return Outcome.text("还需要补充：" + String.join("、", missing) + "。没有生成草案。");
        }
        try {
            BookingModels.DraftView view = tools.prepareRepair(memory.labCode, memory.description);
            return finishDraft("", view);
        } catch (ChatProblems.ToolLimitException ex) {
            return Outcome.text("工具调用已达 8 次上限，没有生成报修草案。");
        } catch (RuntimeException ex) {
            return Outcome.text(failure(ex, "准备报修草案失败。"));
        }
    }

    private Outcome finishDraft(String prefix, BookingModels.DraftView view) {
        ChatResponse.Draft draft = ChatResponse.draftOf(view);
        if (draft == null) {
            return Outcome.text(prefix + "没有生成草案。" + codeText(view));
        }
        return new Outcome(prefix + draftText(view), draft);
    }

    private static String draftText(BookingModels.DraftView view) {
        StringBuilder reply = new StringBuilder("已生成待确认草案，尚未写入业务表。请核对草案后调用确认接口。");
        append(reply, "动作编号", view.actionId());
        append(reply, "类型", view.actionType());
        append(reply, "失效时间", view.expiresAt());
        append(reply, "实验室", view.labCode());
        append(reply, "开始", view.start());
        append(reply, "结束", view.end());
        if (view.participantCount() != null) {
            reply.append("人数 ").append(view.participantCount()).append("。");
        }
        append(reply, "预约编号", view.reservationNo());
        append(reply, "故障描述", view.description());
        if (view.code() != null && !view.code().isBlank()) {
            reply.append("草案码 ").append(view.code()).append("。");
        }
        String message = view.message();
        if (message != null && !message.isBlank() && !forbidden(message)) {
            reply.append(message);
        }
        return reply.toString();
    }

    private static String codeText(BookingModels.DraftView view) {
        if (view == null) {
            return "";
        }
        StringBuilder reply = new StringBuilder();
        if (view.code() != null && !view.code().isBlank()) {
            reply.append("错误码 ").append(view.code()).append("。");
            if ("DATE_OUT_OF_WINDOW".equals(view.code())) {
                reply.append("没有改用别的日期再查。");
            }
        }
        String message = view.message();
        if (message != null && !message.isBlank() && !forbidden(message) && !message.equals(view.code())) {
            reply.append(message);
        }
        return reply.toString();
    }

    private static String failure(RuntimeException ex, String action) {
        String code = BookingToolClient.errorCode(ex);
        StringBuilder reply = new StringBuilder(action);
        if (code != null && !code.isBlank()) {
            reply.append("错误码 ").append(code).append("。");
        }
        String message = TraceScrubber.clip(ex.getMessage(), 200);
        if (message != null && !message.isBlank() && !message.equals(code) && !forbidden(message)) {
            reply.append(message);
        }
        if ("DATE_OUT_OF_WINDOW".equals(code)) {
            reply.append("没有改用别的日期再查，也没有生成草案。");
        } else {
            reply.append("没有生成草案。");
        }
        return reply.toString();
    }

    private static String formatLabs(List<BookingModels.AvailableLab> labs) {
        if (labs.isEmpty()) {
            return "没有查到实验室。";
        }
        StringBuilder reply = new StringBuilder();
        for (BookingModels.AvailableLab lab : labs) {
            reply.append(text(lab.labCode())).append(" ").append(text(lab.name()))
                    .append("，容量 ").append(lab.capacity());
            if (lab.bookable()) {
                reply.append("，可预约。");
            } else {
                reply.append("，不可预约。");
                if (lab.reason() != null && !lab.reason().isBlank()) {
                    reply.append("原因：").append(lab.reason()).append("。");
                }
            }
        }
        return reply.toString();
    }

    private static String formatReservations(List<BookingModels.ReservationView> rows) {
        StringBuilder reply = new StringBuilder();
        int limit = Math.min(rows.size(), 20);
        for (int i = 0; i < limit; i++) {
            BookingModels.ReservationView row = rows.get(i);
            reply.append("预约编号 ").append(text(row.reservationNo()))
                    .append("，实验室 ").append(text(row.labCode()))
                    .append("，开始 ").append(text(row.start()))
                    .append("，结束 ").append(text(row.end()))
                    .append("，人数 ").append(row.participantCount())
                    .append("，状态 ").append(text(row.status()))
                    .append("。");
        }
        return reply.toString();
    }

    private static boolean needsEquipmentNote(String message) {
        return message.contains("示波器") || message.contains("GPU") || message.contains("投影仪")
                || message.contains("工作站") || message.contains("开发板") || message.contains("设备");
    }

    private static boolean forbidden(String text) {
        return text.contains("预约成功") || text.contains("已取消") || text.contains("已经取消")
                || text.contains("报修已提交") || text.contains("工单已提交");
    }

    private static void append(StringBuilder reply, String label, String value) {
        if (value != null && !value.isBlank()) {
            reply.append(label).append(" ").append(value).append("。");
        }
    }

    private static LocalDate parseDate(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(value);
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private static LocalTime parseTime(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return LocalTime.parse(value);
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private static String text(String value) {
        return value == null || value.isBlank() ? "（无）" : value;
    }

    private static String excerpt(String value) {
        String cleaned = TraceScrubber.scrub(value);
        if (cleaned == null || cleaned.isBlank()) {
            return "（无）";
        }
        String flat = cleaned.replaceAll("\\s+", " ").trim();
        return flat.length() <= 800 ? flat : flat.substring(0, 800);
    }

    public record Outcome(String reply, ChatResponse.Draft draft) {
        static Outcome text(String reply) {
            return new Outcome(reply, null);
        }
    }
}
