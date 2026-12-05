package cn.edu.nwpu.labassistant.booking;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;

/**
 * 页面字段到领域时间窗口的转换。开放日、整点和人数上下限仍由预约服务判断。
 */
public record SlotRequest(LocalDateTime start, int hours, int people) {

    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");

    public static SlotRequest from(String start, String end, Integer hours, Integer people, Integer participantCount) {
        LocalDateTime startTime = parseWhen(start);
        return new SlotRequest(startTime, hoursOf(startTime, end, hours), peopleOf(people, participantCount));
    }

    private static int peopleOf(Integer people, Integer participantCount) {
        if (people != null) {
            return people;
        }
        if (participantCount != null) {
            return participantCount;
        }
        throw new BookingException("INVALID_ARGUMENT", "人数不能为空");
    }

    private static int hoursOf(LocalDateTime start, String end, Integer hours) {
        if (hours != null) {
            return hours;
        }
        if (end == null || end.isBlank()) {
            throw new BookingException("INVALID_ARGUMENT", "时长或结束时间不能为空");
        }
        long minutes = ChronoUnit.MINUTES.between(start, parseWhen(end));
        if (minutes <= 0 || minutes % 60 != 0) {
            throw new BookingException("INVALID_ARGUMENT", "结束时间必须比开始时间晚 1、2 或 3 个整点");
        }
        return (int) (minutes / 60);
    }

    private static LocalDateTime parseWhen(String text) {
        if (text == null || text.isBlank()) {
            throw new BookingException("INVALID_ARGUMENT", "开始时间不能为空");
        }
        try {
            boolean offset = text.endsWith("Z") || text.contains("+")
                    || (text.contains("T") && text.lastIndexOf('-') > 9);
            if (offset) {
                return OffsetDateTime.parse(text).atZoneSameInstant(SHANGHAI).toLocalDateTime();
            }
            return LocalDateTime.parse(text);
        } catch (DateTimeParseException ex) {
            throw new BookingException("INVALID_ARGUMENT", "时间格式无法识别");
        }
    }
}
