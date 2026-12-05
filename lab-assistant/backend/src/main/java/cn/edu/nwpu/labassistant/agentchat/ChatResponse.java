package cn.edu.nwpu.labassistant.agentchat;

import cn.edu.nwpu.labassistant.booking.BookingModels;

import java.util.List;

public record ChatResponse(
        String sessionId,
        String reply,
        Draft draft,
        List<Citation> citations,
        String requestId
) {

    public ChatResponse {
        citations = citations == null ? List.of() : List.copyOf(citations);
    }

    public record Citation(String title, String version, String chunkCode, String excerpt) {
    }

    public record Draft(
            String actionId,
            String actionType,
            String expiresAt,
            String labCode,
            String start,
            String end,
            Integer participantCount,
            String reservationNo,
            String description,
            String code,
            String message
    ) {
    }

    public static Draft draftOf(BookingModels.DraftView view) {
        if (view == null || view.actionId() == null || view.actionId().isBlank()) {
            return null;
        }
        return new Draft(
                view.actionId(),
                view.actionType(),
                view.expiresAt(),
                view.labCode(),
                view.start(),
                view.end(),
                view.participantCount(),
                view.reservationNo(),
                view.description(),
                view.code(),
                view.message()
        );
    }
}
