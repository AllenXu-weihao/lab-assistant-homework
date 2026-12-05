package cn.edu.nwpu.labassistant.agentchat;

import cn.edu.nwpu.labassistant.booking.BookingModels;
import cn.edu.nwpu.labassistant.booking.BookingService;
import cn.edu.nwpu.labassistant.knowledge.KnowledgeExceptions;
import org.springframework.stereotype.Component;

import java.lang.reflect.Method;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;

@Component
public class BookingToolClient {

    public static final int MAX_CALLS = 8;

    private static final Set<String> ALLOWED = Set.of(
            "searchAvailable",
            "myReservations",
            "prepareReservation",
            "prepareCancellation",
            "prepareRepair",
            "prepareRepairTicket",
            "searchKnowledge",
            "searchAvailableLabs",
            "getMyReservations",
            "prepareExperimentPlan",
            "prepareResultShare"
    );

    private final BookingService bookingService;
    private final AgentTraceWriter traces;

    public BookingToolClient(BookingService bookingService, AgentTraceWriter traces) {
        this.bookingService = bookingService;
        this.traces = traces;
    }

    public Round open(String requestId, String sessionId, long userId) {
        return new Round(requestId, sessionId, userId);
    }

    public final class Round {

        private final String requestId;
        private final String sessionId;
        private final long userId;
        private int used;

        private Round(String requestId, String sessionId, long userId) {
            this.requestId = requestId;
            this.sessionId = sessionId;
            this.userId = userId;
        }

        public int used() {
            return used;
        }

        public List<BookingModels.AvailableLab> searchAvailable(LocalDateTime start, int hours, int people) {
            String args = "start=" + start + ",hours=" + hours + ",people=" + people;
            return invoke("searchAvailable", args, () -> bookingService.searchAvailable(start, hours, people), labs -> {
                int count = labs == null ? 0 : labs.size();
                return new Outcome("count=" + count, null);
            });
        }

        public List<BookingModels.ReservationView> myReservations() {
            return invoke("myReservations", "scope=currentUser", () -> bookingService.myReservations(userId), rows -> {
                int count = rows == null ? 0 : rows.size();
                return new Outcome("count=" + count, count == 0 ? "NONE_MATCHED" : null);
            });
        }

        public BookingModels.DraftView prepareReservation(String labCode, LocalDateTime start, int hours, int people) {
            String args = "labCode=" + labCode + ",start=" + start + ",hours=" + hours + ",people=" + people;
            return invoke("prepareReservation", args,
                    () -> bookingService.prepareReservation(userId, labCode, start, hours, people),
                    Round::draftOutcome);
        }

        public BookingModels.DraftView prepareCancellation(String reservationNo) {
            return invoke("prepareCancellation", "reservationNo=" + reservationNo,
                    () -> bookingService.prepareCancellation(userId, reservationNo),
                    Round::draftOutcome);
        }

        public BookingModels.DraftView prepareRepair(String labCode, String description) {
            String args = "labCode=" + labCode + ",description=" + TraceScrubber.clip(description, 400);
            return invoke("prepareRepair", args,
                    () -> bookingService.prepareRepair(userId, labCode, description),
                    Round::draftOutcome);
        }

        public <T> T invoke(String toolName, String maskedArgs, Supplier<T> call, Function<T, Outcome> outcome) {
            if (!ALLOWED.contains(toolName)) {
                throw new IllegalArgumentException("tool not registered");
            }
            if (used >= MAX_CALLS) {
                throw new ChatProblems.ToolLimitException();
            }
            used++;
            long started = System.nanoTime();
            try {
                T value = call.get();
                Outcome result = outcome.apply(value);
                traces.write(requestId, sessionId, userId, toolName, maskedArgs,
                        result.summary(), elapsed(started), result.errorCode());
                return value;
            } catch (ChatProblems.ToolLimitException ex) {
                throw ex;
            } catch (RuntimeException ex) {
                traces.write(requestId, sessionId, userId, toolName, maskedArgs,
                        failureSummary(ex), elapsed(started), errorCode(ex));
                throw ex;
            }
        }

        private static Outcome draftOutcome(BookingModels.DraftView view) {
            if (view == null) {
                return new Outcome("empty", "NO_DRAFT");
            }
            String summary = "actionId=" + view.actionId()
                    + ",actionType=" + view.actionType()
                    + ",code=" + view.code()
                    + ",labCode=" + view.labCode()
                    + ",reservationNo=" + view.reservationNo();
            if (view.actionId() == null || view.actionId().isBlank()) {
                String code = view.code() == null || view.code().isBlank() ? "NO_DRAFT" : view.code();
                return new Outcome(summary, code);
            }
            return new Outcome(summary, null);
        }
    }

    public record Outcome(String summary, String errorCode) {
    }

    private static int elapsed(long started) {
        long millis = (System.nanoTime() - started) / 1_000_000L;
        return millis > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) millis;
    }

    private static String failureSummary(RuntimeException ex) {
        if (ex instanceof KnowledgeExceptions.Unavailable) {
            return "知识服务暂不可用";
        }
        String message = TraceScrubber.clip(ex.getMessage(), 300);
        return message == null || message.isBlank() ? ex.getClass().getSimpleName() : message;
    }

    static String errorCode(Throwable ex) {
        if (ex instanceof KnowledgeExceptions.Unavailable) {
            return "KNOWLEDGE_UNAVAILABLE";
        }
        for (String name : List.of("code", "getCode", "errorCode", "getErrorCode")) {
            try {
                Method method = ex.getClass().getMethod(name);
                if (method.getParameterCount() == 0 && method.getReturnType() == String.class) {
                    Object value = method.invoke(ex);
                    if (value instanceof String text && !text.isBlank()) {
                        return TraceScrubber.clip(text, 64);
                    }
                }
            } catch (ReflectiveOperationException ignored) {
                // 异常类型没有这个读取方法时继续看下一个名字。
            }
        }
        String message = ex.getMessage();
        if (message != null && message.matches("[A-Z0-9_]{3,64}")) {
            return message;
        }
        return ex.getClass().getSimpleName();
    }
}
