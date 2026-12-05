package cn.edu.nwpu.labassistant.booking;

import java.time.LocalDateTime;
import java.time.LocalTime;

public final class BookingRows {

    private BookingRows() {
    }

    public record UserRow(long id, String role, String trainingStatus) {
    }

    public record LabRow(
            long id,
            String labCode,
            String name,
            int capacity,
            LocalTime openStart,
            LocalTime openEnd,
            boolean requireTraining,
            String status) {
    }

    public record ReservationDetail(
            long id,
            String reservationNo,
            long userId,
            long labId,
            LocalDateTime startTime,
            LocalDateTime endTime,
            int participantCount,
            String status,
            String labCode) {
    }

    public record ReservationRow(
            long id,
            String reservationNo,
            long userId,
            long labId,
            LocalDateTime startTime,
            LocalDateTime endTime,
            int participantCount,
            String status) {
    }

    public record ReservationListRow(
            String reservationNo,
            String labCode,
            LocalDateTime startTime,
            LocalDateTime endTime,
            int participantCount,
            String status) {
    }

    public record ActionRow(
            long id,
            String actionId,
            long userId,
            String actionType,
            String status,
            String businessNo,
            String resultSummary) {
    }

    public static class ReservationInsert {
        private Long id;
        private String reservationNo;
        private long userId;
        private long labId;
        private LocalDateTime startTime;
        private LocalDateTime endTime;
        private int participantCount;

        public Long getId() {
            return id;
        }

        public void setId(Long id) {
            this.id = id;
        }

        public String getReservationNo() {
            return reservationNo;
        }

        public void setReservationNo(String reservationNo) {
            this.reservationNo = reservationNo;
        }

        public long getUserId() {
            return userId;
        }

        public void setUserId(long userId) {
            this.userId = userId;
        }

        public long getLabId() {
            return labId;
        }

        public void setLabId(long labId) {
            this.labId = labId;
        }

        public LocalDateTime getStartTime() {
            return startTime;
        }

        public void setStartTime(LocalDateTime startTime) {
            this.startTime = startTime;
        }

        public LocalDateTime getEndTime() {
            return endTime;
        }

        public void setEndTime(LocalDateTime endTime) {
            this.endTime = endTime;
        }

        public int getParticipantCount() {
            return participantCount;
        }

        public void setParticipantCount(int participantCount) {
            this.participantCount = participantCount;
        }
    }

    public static class TicketInsert {
        private Long id;
        private String ticketNo;
        private long userId;
        private long labId;
        private String description;

        public Long getId() {
            return id;
        }

        public void setId(Long id) {
            this.id = id;
        }

        public String getTicketNo() {
            return ticketNo;
        }

        public void setTicketNo(String ticketNo) {
            this.ticketNo = ticketNo;
        }

        public long getUserId() {
            return userId;
        }

        public void setUserId(long userId) {
            this.userId = userId;
        }

        public long getLabId() {
            return labId;
        }

        public void setLabId(long labId) {
            this.labId = labId;
        }

        public String getDescription() {
            return description;
        }

        public void setDescription(String description) {
            this.description = description;
        }
    }
}
