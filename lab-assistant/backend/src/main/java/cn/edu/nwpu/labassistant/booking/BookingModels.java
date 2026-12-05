package cn.edu.nwpu.labassistant.booking;

import java.util.List;

public final class BookingModels {

    private BookingModels() {
    }

    public record AvailableLab(String labCode, String name, int capacity, boolean bookable, String reason) {
    }

    public record ReservationView(
            String reservationNo,
            String labCode,
            String start,
            String end,
            int participantCount,
            String status) {
    }

    public record DraftView(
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
            String message) {
    }

    public record ConfirmView(boolean replayed, String code, String message, String businessNo, String status) {
    }

    public record ResultItem(String resultNo, String title, String summary, String storageKind, String objectKey) {
    }

    public record CollaborationView(
            String reservationNo,
            String planNo,
            String department,
            String equipment,
            String principle,
            String steps,
            String dueAt,
            String leadStatus,
            List<ResultItem> results) {
    }

    public record EngineerPlan(
            String reservationNo,
            String labCode,
            String start,
            String username,
            String department,
            String equipment,
            String principle,
            String steps,
            String dueAt,
            String leadStatus) {
    }

    public record PlanPayload(String department, String equipment, String principle, String steps) {
    }

    public record ResultPayload(String title, String summary) {
    }

    public record SyncView(String storageKind, String detail) {
    }
}
