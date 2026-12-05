package cn.edu.nwpu.labassistant.booking;

public class BookingException extends RuntimeException {

    private final String code;

    public BookingException(String code, String message) {
        super(message);
        this.code = code;
    }

    public String code() {
        return code;
    }

    public int httpStatus() {
        return statusOf(code);
    }

    public static int statusOf(String code) {
        return switch (code) {
            case "OK" -> 200;
            case "UNAUTHENTICATED" -> 401;
            case "INVALID_ARGUMENT", "NOT_ON_THE_HOUR", "INVALID_DURATION", "CROSSES_MIDNIGHT" -> 400;
            case "FORBIDDEN" -> 403;
            case "LAB_NOT_FOUND", "RESERVATION_NOT_FOUND", "TICKET_NOT_FOUND" -> 404;
            case "REDIS_UNAVAILABLE" -> 503;
            default -> 409;
        };
    }
}
