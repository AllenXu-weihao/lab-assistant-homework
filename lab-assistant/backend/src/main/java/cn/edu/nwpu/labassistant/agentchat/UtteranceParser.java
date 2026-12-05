package cn.edu.nwpu.labassistant.agentchat;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class UtteranceParser {

    public enum Intent {
        RULE,
        AVAILABILITY,
        RESERVE,
        CANCEL,
        REPAIR
    }

    public record Parsed(
            Intent intent,
            LocalDate date,
            LocalTime start,
            Integer hours,
            Integer people,
            String labCode,
            boolean ambiguousLab,
            String reservationNo,
            String description,
            String problem
    ) {
    }

    private record Alias(String name, String code) {
    }

    private record DateHit(int start, int end, LocalDate date) {
    }

    private record TimeHit(int start, int end, int hour, int minute) {
    }

    private static final List<Alias> ALIASES = List.of(
            new Alias("人工智能实验室", "LAB-B402"),
            new Alias("软件工程实验室", "LAB-A301"),
            new Alias("嵌入式实验室", "LAB-C205"),
            new Alias("人工智能", "LAB-B402"),
            new Alias("软件工程", "LAB-A301"),
            new Alias("嵌入式", "LAB-C205")
    );

    private static final Pattern LAB_CODE = Pattern.compile("(?i)LAB-[A-Za-z0-9]+");
    private static final Pattern WEEKDAY = Pattern.compile("(下下周|下周|这周|本周|星期|礼拜|周)([一二三四五六日天])");
    private static final Pattern RELATIVE_DAY = Pattern.compile("大后天|后天|明天|今天");
    private static final Pattern FULL_DATE = Pattern.compile("(\\d{4})[-/年](\\d{1,2})[-/月](\\d{1,2})日?");
    private static final Pattern MONTH_DAY = Pattern.compile("(\\d{1,2})月(\\d{1,2})[日号]");
    private static final Pattern CLOCK = Pattern.compile(
            "(上午|下午|晚上|中午)?\\s*(\\d{1,2}|[零一二三四五六七八九十两]{1,3})\\s*(?:点|时)(?!间)(?:\\s*(半|\\d{1,2})\\s*分?)?");
    private static final Pattern COLON_TIME = Pattern.compile("(\\d{1,2})\\s*[:：]\\s*(\\d{2})");
    private static final Pattern HOURS = Pattern.compile("(\\d{1,2}|[零一二三四五六七八九十两]{1,3})\\s*个?\\s*小时");
    private static final Pattern PEOPLE = Pattern.compile("(\\d{1,3}|[零一二三四五六七八九十两]{1,3})\\s*个?\\s*人");
    private static final Pattern PEOPLE_LABEL = Pattern.compile("人数\\s*[:：为是]?\\s*(\\d{1,3}|[零一二三四五六七八九十两]{1,3})");
    private static final Pattern RESERVATION_NO = Pattern.compile("(?:预约编号|编号|单号)\\s*[:：]?\\s*([A-Za-z0-9][A-Za-z0-9-]{3,31})");

    private UtteranceParser() {
    }

    public static Parsed parse(String message, LocalDate today, Intent current) {
        String text = message == null ? "" : message.trim();
        Intent intent = detect(text);
        String problem = null;

        List<DateHit> dates = findDates(text, today);
        LocalDate date = null;
        if (dates.size() > 1 && dates.stream().map(DateHit::date).distinct().count() > 1) {
            problem = "一句话里有多个日期，请只保留一个。没有查询，也没有生成草案。";
        } else if (!dates.isEmpty()) {
            date = dates.get(0).date();
        }

        List<TimeHit> times = findTimes(text);
        LocalTime start = null;
        Integer hours = null;
        boolean halfHour = text.contains("半小时") || text.contains("个半");
        if (problem == null && times.stream().anyMatch(hit -> hit.hour() > 23)) {
            problem = "时间不在 0 点到 23 点之间。没有生成草案。";
        } else if (problem == null && times.stream().anyMatch(hit -> hit.minute() != 0)) {
            problem = "开始和结束都要落在整点，我没有把分钟取整，也没有生成草案。";
        } else if (problem == null && halfHour) {
            problem = "时长只能是 1、2 或 3 个整小时，我没有改成别的时长，也没有生成草案。";
        } else if (problem == null) {
            Integer stated = statedHours(text);
            Integer computed = null;
            if (times.size() == 1) {
                start = LocalTime.of(times.get(0).hour(), 0);
            } else if (times.size() == 2 && hasRange(text, times.get(0), times.get(1))) {
                start = LocalTime.of(times.get(0).hour(), 0);
                LocalTime end = LocalTime.of(times.get(1).hour(), 0);
                long minutes = ChronoUnit.MINUTES.between(start, end);
                if (minutes <= 0 || minutes % 60 != 0) {
                    problem = "结束时间必须晚于开始时间，并且不能跨天。我没有改时间，也没有生成草案。";
                    start = null;
                } else {
                    computed = (int) (minutes / 60);
                }
            } else if (times.size() >= 2) {
                problem = "有多个时刻。请说明开始时间，以及时长或结束时间。没有生成草案。";
            }
            if (problem == null && stated != null && computed != null && !stated.equals(computed)) {
                problem = "时长和结束时间对不上，我没有选其中一个，也没有生成草案。";
                hours = null;
            } else if (problem == null) {
                hours = stated != null ? stated : computed;
            }
            if (problem == null && hours != null && (hours < 1 || hours > 3)) {
                problem = "时长只能是 1、2 或 3 小时，我没有把它改成别的时长，也没有生成草案。";
                hours = null;
            }
        }

        Integer people = people(text);
        if (problem == null && people != null && people < 1) {
            problem = "人数要大于 0。我没有填默认人数，也没有生成草案。";
            people = null;
        }

        Set<String> labs = labs(text);
        String labCode = null;
        boolean ambiguousLab = false;
        if (labs.size() > 1) {
            ambiguousLab = true;
            if (problem == null) {
                problem = "一句话里有多间实验室，请指定一个实验室编号。没有生成草案。";
            }
        } else if (labs.size() == 1) {
            labCode = labs.iterator().next();
        }

        if (intent == null && problem == null && date != null && start != null && hours != null && people != null) {
            intent = Intent.RESERVE;
        }

        String reservationNo = reservationNo(text);
        Intent effective = intent != null ? intent : current;
        String description = null;
        if (effective == Intent.REPAIR && hasFaultText(text)) {
            description = text;
            if (description.length() > 1000 && problem == null) {
                problem = "故障描述请控制在 1000 字以内。我没有改写原文，也没有生成草案。";
                description = null;
            }
        }

        return new Parsed(intent, date, start, hours, people, labCode, ambiguousLab, reservationNo, description, problem);
    }

    static Intent detect(String text) {
        boolean howTo = text.contains("如何") || text.contains("怎么") || text.contains("怎样");
        boolean policy = text.contains("规定") || text.contains("制度") || text.contains("须知")
                || text.contains("规章") || text.contains("守则") || text.contains("开放时间");
        boolean eligibility = text.contains("能不能") || text.contains("能否") || text.contains("可不可以")
                || text.contains("是否可以") || text.contains("可以吗");
        boolean training = text.contains("培训");
        boolean action = text.contains("帮我") || text.contains("我要") || text.contains("给我")
                || text.contains("请帮") || text.contains("想预约") || text.contains("想取消") || text.contains("想报修");
        boolean declinedReserve = text.contains("不要预约") || text.contains("先别预约") || text.contains("不预约");
        boolean repair = text.contains("报修") || text.contains("故障") || text.contains("坏了")
                || text.contains("维修") || text.contains("黑屏") || text.contains("花屏");
        boolean cancel = text.contains("取消");
        boolean reserve = !declinedReserve && (text.contains("预约") || text.contains("预订") || text.contains("预定")
                || text.contains("想预约") || text.contains("帮我约") || text.contains("约一下")
                || text.contains("约个") || text.contains("约实验室") || text.contains("约一间"));
        boolean availability = text.contains("空位") || text.contains("空闲") || text.contains("有空")
                || text.contains("可约") || text.contains("哪些实验室");

        if ((policy || howTo || eligibility || (training && (eligibility || policy || text.contains("吗"))))
                && !(action && (reserve || cancel || repair))) {
            return Intent.RULE;
        }
        if (repair && !(policy && !action)) {
            return Intent.REPAIR;
        }
        if (cancel && !howTo && !policy) {
            return Intent.CANCEL;
        }
        if (reserve) {
            return Intent.RESERVE;
        }
        if (availability) {
            return Intent.AVAILABILITY;
        }
        return null;
    }

    private static List<DateHit> findDates(String text, LocalDate today) {
        List<DateHit> hits = new ArrayList<>();
        Matcher full = FULL_DATE.matcher(text);
        while (full.find()) {
            LocalDate date = safeDate(intOrZero(full.group(1)), intOrZero(full.group(2)), intOrZero(full.group(3)));
            if (date != null) {
                addDate(hits, new DateHit(full.start(), full.end(), date));
            }
        }
        Matcher relative = RELATIVE_DAY.matcher(text);
        while (relative.find()) {
            LocalDate date = switch (relative.group()) {
                case "今天" -> today;
                case "明天" -> today.plusDays(1);
                case "后天" -> today.plusDays(2);
                case "大后天" -> today.plusDays(3);
                default -> null;
            };
            if (date != null) {
                addDate(hits, new DateHit(relative.start(), relative.end(), date));
            }
        }
        Matcher week = WEEKDAY.matcher(text);
        while (week.find()) {
            int day = weekday(week.group(2).charAt(0));
            if (day == 0) {
                continue;
            }
            LocalDate monday = today.minusDays(today.getDayOfWeek().getValue() - 1L);
            LocalDate date = switch (week.group(1)) {
                case "下下周" -> monday.plusWeeks(2).plusDays(day - 1L);
                case "下周" -> monday.plusWeeks(1).plusDays(day - 1L);
                case "这周", "本周" -> monday.plusDays(day - 1L);
                default -> today.plusDays((day - today.getDayOfWeek().getValue() + 7L) % 7);
            };
            addDate(hits, new DateHit(week.start(), week.end(), date));
        }
        Matcher monthDay = MONTH_DAY.matcher(text);
        while (monthDay.find()) {
            int month = intOrZero(monthDay.group(1));
            int day = intOrZero(monthDay.group(2));
            LocalDate date = safeDate(today.getYear(), month, day);
            if (date != null && date.isBefore(today)) {
                date = safeDate(today.getYear() + 1, month, day);
            }
            if (date != null) {
                addDate(hits, new DateHit(monthDay.start(), monthDay.end(), date));
            }
        }
        return hits;
    }

    private static void addDate(List<DateHit> hits, DateHit hit) {
        for (DateHit existing : hits) {
            if (hit.start() < existing.end() && existing.start() < hit.end()) {
                return;
            }
        }
        hits.add(hit);
    }

    private static List<TimeHit> findTimes(String text) {
        List<TimeHit> hits = new ArrayList<>();
        Matcher clock = CLOCK.matcher(text);
        while (clock.find()) {
            Integer hour = number(clock.group(2));
            if (hour == null) {
                continue;
            }
            int minute = minute(clock.group(3));
            hits.add(new TimeHit(clock.start(), clock.end(), hour, minute));
        }
        Matcher colon = COLON_TIME.matcher(text);
        while (colon.find()) {
            int start = colon.start();
            boolean covered = false;
            for (TimeHit hit : hits) {
                if (start >= hit.start() && start < hit.end()) {
                    covered = true;
                    break;
                }
            }
            if (covered) {
                continue;
            }
            Integer hour = number(colon.group(1));
            Integer minute = number(colon.group(2));
            if (hour == null || minute == null) {
                continue;
            }
            hits.add(new TimeHit(colon.start(), colon.end(), hour, minute));
        }
        hits.sort((left, right) -> Integer.compare(left.start(), right.start()));
        List<TimeHit> adjusted = new ArrayList<>();
        String period = null;
        for (TimeHit hit : hits) {
            String explicit = markerIn(text.substring(hit.start(), hit.end()));
            if (explicit != null) {
                period = explicit;
            } else {
                int window = Math.max(0, hit.start() - 8);
                String marker = markerIn(text.substring(window, hit.start()));
                if (marker != null) {
                    period = marker;
                }
            }
            int hour = applyPeriod(period, hit.hour());
            adjusted.add(new TimeHit(hit.start(), hit.end(), hour < 0 ? 99 : hour, hit.minute()));
        }
        List<TimeHit> unique = new ArrayList<>();
        for (TimeHit hit : adjusted) {
            if (!unique.isEmpty()) {
                TimeHit previous = unique.get(unique.size() - 1);
                if (previous.hour() == hit.hour() && previous.minute() == hit.minute()) {
                    continue;
                }
            }
            unique.add(hit);
        }
        return unique;
    }

    private static boolean hasRange(String text, TimeHit first, TimeHit second) {
        String between = text.substring(first.end(), second.start());
        return between.contains("到") || between.contains("至") || between.contains("-") || between.contains("—");
    }

    private static Integer statedHours(String text) {
        Matcher matcher = HOURS.matcher(text);
        Integer value = null;
        while (matcher.find()) {
            Integer parsed = number(matcher.group(1));
            if (parsed == null) {
                return null;
            }
            if (value != null && !value.equals(parsed)) {
                return null;
            }
            value = parsed;
        }
        return value;
    }

    private static Integer people(String text) {
        Matcher labeled = PEOPLE_LABEL.matcher(text);
        if (labeled.find()) {
            return number(labeled.group(1));
        }
        Matcher matcher = PEOPLE.matcher(text);
        if (matcher.find()) {
            return number(matcher.group(1));
        }
        return null;
    }

    private static Set<String> labs(String text) {
        boolean[] covered = new boolean[text.length()];
        Set<String> codes = new LinkedHashSet<>();
        Matcher matcher = LAB_CODE.matcher(text);
        while (matcher.find()) {
            mark(covered, matcher.start(), matcher.end());
            codes.add(matcher.group().toUpperCase(java.util.Locale.ROOT));
        }
        for (Alias alias : ALIASES) {
            int from = 0;
            while (from < text.length()) {
                int at = text.indexOf(alias.name(), from);
                if (at < 0) {
                    break;
                }
                int end = at + alias.name().length();
                if (!overlaps(covered, at, end)) {
                    mark(covered, at, end);
                    codes.add(alias.code());
                }
                from = end;
            }
        }
        return codes;
    }

    private static String reservationNo(String text) {
        Matcher matcher = RESERVATION_NO.matcher(text);
        if (!matcher.find()) {
            return null;
        }
        String token = matcher.group(1);
        if (token.toUpperCase(java.util.Locale.ROOT).startsWith("LAB-") || token.toUpperCase(java.util.Locale.ROOT).startsWith("LAB")) {
            return null;
        }
        return token;
    }

    static boolean hasFaultText(String text) {
        String stripped = text.replaceAll("(?i)LAB-[A-Za-z0-9]+", "");
        for (Alias alias : ALIASES) {
            stripped = stripped.replace(alias.name(), "");
        }
        stripped = stripped.replaceAll("请|帮我|帮忙|我要|想要|报修|报个修|维修|故障|一下|谢谢|实验室", "");
        stripped = stripped.replaceAll("\\s+", "");
        return stripped.length() >= 2;
    }

    private static int minute(String token) {
        if (token == null || token.isBlank()) {
            return 0;
        }
        if ("半".equals(token)) {
            return 30;
        }
        Integer value = number(token);
        return value == null ? 0 : value;
    }

    private static String markerIn(String window) {
        String[] marks = {"上午", "下午", "晚上", "中午"};
        int best = -1;
        String found = null;
        for (String mark : marks) {
            int at = window.lastIndexOf(mark);
            if (at > best) {
                best = at;
                found = mark;
            }
        }
        return found;
    }

    private static int applyPeriod(String period, int hour) {
        if (hour < 0 || hour > 23) {
            return -1;
        }
        if (period == null) {
            return hour;
        }
        int adjusted = switch (period) {
            case "下午", "晚上" -> hour <= 11 ? hour + 12 : hour;
            case "中午" -> hour == 0 ? 12 : hour;
            default -> hour;
        };
        return adjusted > 23 ? -1 : adjusted;
    }

    static Integer number(String token) {
        if (token == null || token.isBlank()) {
            return null;
        }
        if (token.chars().allMatch(Character::isDigit)) {
            try {
                return Integer.parseInt(token);
            } catch (NumberFormatException ex) {
                return null;
            }
        }
        int total = 0;
        int current = 0;
        boolean any = false;
        for (int i = 0; i < token.length(); i++) {
            char c = token.charAt(i);
            if (c == '十') {
                any = true;
                total += (current == 0 ? 1 : current) * 10;
                current = 0;
                continue;
            }
            int digit = switch (c) {
                case '零' -> 0;
                case '一' -> 1;
                case '二', '两' -> 2;
                case '三' -> 3;
                case '四' -> 4;
                case '五' -> 5;
                case '六' -> 6;
                case '七' -> 7;
                case '八' -> 8;
                case '九' -> 9;
                default -> -1;
            };
            if (digit < 0) {
                return null;
            }
            any = true;
            current = digit;
        }
        return any ? total + current : null;
    }

    private static int weekday(char c) {
        return switch (c) {
            case '一' -> 1;
            case '二' -> 2;
            case '三' -> 3;
            case '四' -> 4;
            case '五' -> 5;
            case '六' -> 6;
            case '日', '天' -> 7;
            default -> 0;
        };
    }

    private static LocalDate safeDate(int year, int month, int day) {
        try {
            return LocalDate.of(year, month, day);
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private static int intOrZero(String token) {
        Integer value = number(token);
        return value == null ? 0 : value;
    }

    private static void mark(boolean[] covered, int start, int end) {
        for (int i = start; i < end && i < covered.length; i++) {
            covered[i] = true;
        }
    }

    private static boolean overlaps(boolean[] covered, int start, int end) {
        for (int i = start; i < end && i < covered.length; i++) {
            if (covered[i]) {
                return true;
            }
        }
        return false;
    }
}
