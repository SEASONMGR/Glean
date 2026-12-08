package com.soothingtech.glean.task.extract;

import com.soothingtech.glean.common.Times;
import org.springframework.stereotype.Component;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.temporal.TemporalAdjusters;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 中文时间表达式解析（#31）。
 *
 * <p><b>基准</b>一律取自消息捕获时间 {@code capturedAt}（由调用方传入），
 * 绝不用 {@code now()}——补投的旧消息也要按当时的语境算对。所有输出统一走 {@link Times#of}。
 *
 * <p>能解析的：
 * <ul>
 *   <li>绝对日：{@code 周三 / 星期三 / 下周三 / 12月5日 / 2026-12-05}</li>
 *   <li>相对日：{@code 今天 / 明天 / 后天 / 大后天 / 本周内 / 下周 / 月底 / 下月底}</li>
 *   <li>时刻：{@code 下午三点 / 15:30 / 上午十点 / 晚上八点半}</li>
 *   <li>期限词：{@code 前 / 之前 / 截止} → 归到 {@code deadline}</li>
 *   <li>模糊词：{@code 尽快 / 有空再说 / 看情况 / 回头 / 改天} → 精度 UNKNOWN，绝不瞎猜</li>
 * </ul>
 *
 * <p>解析不出任何时间时返回 {@link TimeRange#unknown(String)}，<b>不抛异常</b>。
 */
@Component
public class TimeExpressionParser {

    // ---------- 模糊词：出现即判定"说不清"，优先级最高 ----------
    private static final List<String> VAGUE_WORDS = List.of(
            "尽快", "有空再说", "有空再", "看情况", "回头", "改天", "再说",
            "方便的时候", "合适的时候", "晚点", "找时间", "抽时间", "什么时候都行");

    // ---------- 期限词：命中则结果写 deadline 而不是窗口 ----------
    private static final Pattern DEADLINE_WORDS = Pattern.compile("(之前|以前|前|截止|截至|最迟|最晚)");

    // ---------- 相对日 ----------
    private static final Pattern RELATIVE_DAYS = Pattern.compile("(大后天|后天|明天|明日|今天|今日|今晚|明早|明晚)");
    private static final Pattern WEEK_SCOPE = Pattern.compile("(本周内|这周内|下周末|下周内|本周末|这周末|下周|本周|这周|下周初)");
    private static final Pattern MONTH_END = Pattern.compile("(下个?月底|本月底|这个?月底|月底|下月|下个月)");

    // ---------- 绝对日 ----------
    private static final Pattern FULL_DATE = Pattern.compile("(\\d{4})[-/年](\\d{1,2})[-/月](\\d{1,2})[日号]?");
    private static final Pattern MONTH_DAY = Pattern.compile("(\\d{1,2})月(\\d{1,2})[日号]");
    private static final Pattern WEEKDAY = Pattern.compile("(下下|下|本|这)?(?:周|星期|礼拜)([一二三四五六日天1-7])");

    // ---------- 时刻 ----------
    private static final Pattern COLON_TIME = Pattern.compile("(\\d{1,2})[:：](\\d{2})");
    private static final Pattern PERIOD_HOUR = Pattern.compile(
            "(凌晨|早上|早晨|上午|中午|下午|傍晚|晚上|夜里|半夜)?\\s*(\\d{1,2}|[一二三四五六七八九十]{1,3})\\s*[点时](?:(半)|(\\d{1,2})分)?");

    private static final Map<String, Integer> CN_DIGITS = Map.ofEntries(
            Map.entry("一", 1), Map.entry("二", 2), Map.entry("三", 3), Map.entry("四", 4),
            Map.entry("五", 5), Map.entry("六", 6), Map.entry("七", 7), Map.entry("八", 8),
            Map.entry("九", 9), Map.entry("十", 10), Map.entry("十一", 11), Map.entry("十二", 12));

    private static final Set<String> MORNING = Set.of("凌晨", "早上", "早晨", "上午");
    private static final Set<String> AFTERNOON = Set.of("下午", "傍晚");
    private static final Set<String> EVENING = Set.of("晚上", "夜里", "半夜");

    /**
     * 解析原文中的时间。
     *
     * @param text       原文
     * @param capturedAt 消息捕获时间（**唯一基准**）；为 null 时无法解析相对时间，返回 UNKNOWN
     */
    public TimeRange parse(String text, OffsetDateTime capturedAt) {
        if (text == null || text.isBlank() || capturedAt == null) {
            return TimeRange.unknown(null);
        }
        LocalDate today = Times.of(capturedAt).toLocalDate();

        // 1. 模糊词优先：宁可标待定，也不猜
        String vague = firstVagueWord(text);
        if (vague != null) {
            return TimeRange.unknown(vague, spanOf(text, vague));
        }

        // 2. 收集候选日 / 候选时刻
        LocalDate date = null;
        String datePhrase = null;
        TimePrecision datePrecision = null;

        AbsoluteDate abs = matchAbsoluteDate(text, today);
        if (abs != null) {
            date = abs.date();
            datePhrase = abs.raw();
            datePrecision = TimePrecision.DAY;
        }
        if (date == null) {
            RelativeDate rel = matchRelativeDate(text, today);
            if (rel != null) {
                date = rel.date();
                datePhrase = rel.raw();
                datePrecision = rel.precision();
            }
        }

        Clock clock = matchClock(text);

        // 3. 区间结构（本周内 / 下周）优先于单日
        ScopeRange range = matchRange(text, today);
        if (range != null) {
            return range.toTimeRange(text);
        }

        // 4. 期限词：有日无时刻 → 当天 23:59:59；有日有时刻 → 就用该时刻
        boolean hasDeadlineWord = DEADLINE_WORDS.matcher(text).find();

        if (date == null && clock == null) {
            return TimeRange.unknown(null);
        }
        if (date == null) {
            // 只有时刻（「下午三点前」但没说哪天）：默认以基准当天为准，属于弱推断 → RANGE
            date = today;
            datePhrase = clock.raw();
            datePrecision = TimePrecision.HOUR;
        }

        // 只有日期没有时刻：落在当天 23:59:59（纳秒清零，避免写入 DB 后与断言不一致）
        LocalDateTime at = date.atTime(clock == null ? java.time.LocalTime.of(23, 59, 59) : clock.time());
        OffsetDateTime resolved = Times.of(at.atZone(Times.ZONE).toOffsetDateTime());

        TimePrecision precision = clock == null
                ? (datePrecision == null ? TimePrecision.DAY : datePrecision)
                : clock.precision();

        EvidenceSpan span = spanOf(text, datePhrase);
        if (hasDeadlineWord) {
            return new TimeRange(null, null, resolved, precision, span, datePhrase);
        }
        // 没有期限词：当作"某时之前完成都行"的窗口
        return new TimeRange(resolved, resolved, null, precision, span, datePhrase);
    }

    // ---------------------------------------------------------------- 各段匹配

    private static String firstVagueWord(String text) {
        int bestIndex = Integer.MAX_VALUE;
        String best = null;
        for (String word : VAGUE_WORDS) {
            int index = text.indexOf(word);
            if (index >= 0 && index < bestIndex) {
                bestIndex = index;
                best = word;
            }
        }
        return best;
    }

    private record AbsoluteDate(LocalDate date, String raw) {
    }

    private record RelativeDate(LocalDate date, String raw, TimePrecision precision) {
    }

    private record Clock(java.time.LocalTime time, TimePrecision precision, String raw) {
    }

    private record ScopeRange(OffsetDateTime windowStart, OffsetDateTime windowEnd, String raw) {
        TimeRange toTimeRange(String text) {
            return new TimeRange(windowStart, windowEnd, windowEnd,
                    TimePrecision.RANGE, TimeExpressionParser.spanOf(text, raw), raw);
        }
    }

    private static AbsoluteDate matchAbsoluteDate(String text, LocalDate today) {
        Matcher full = FULL_DATE.matcher(text);
        if (full.find()) {
            try {
                LocalDate d = LocalDate.of(Integer.parseInt(full.group(1)),
                        Integer.parseInt(full.group(2)), Integer.parseInt(full.group(3)));
                return new AbsoluteDate(d, full.group());
            } catch (RuntimeException ignored) {
                // 非法日期（2月30日之类）落到下一段
            }
        }
        Matcher md = MONTH_DAY.matcher(text);
        if (md.find()) {
            int month = Integer.parseInt(md.group(1));
            int day = Integer.parseInt(md.group(2));
            try {
                LocalDate candidate = LocalDate.of(today.getYear(), month, day);
                // 已过去的月份顺延到下一年
                if (candidate.isBefore(today)) {
                    candidate = candidate.plusYears(1);
                }
                return new AbsoluteDate(candidate, md.group());
            } catch (RuntimeException ignored) {
                return null;
            }
        }
        Matcher wd = WEEKDAY.matcher(text);
        if (wd.find()) {
            int dow = parseWeekday(wd.group(2));
            if (dow > 0) {
                DayOfWeek target = DayOfWeek.of(dow);
                LocalDate base = today;
                String modifier = wd.group(1);
                LocalDate candidate;
                if ("下".equals(modifier)) {
                    candidate = base.with(TemporalAdjusters.nextOrSame(target)).plusWeeks(1);
                } else if ("下下".equals(modifier)) {
                    candidate = base.with(TemporalAdjusters.nextOrSame(target)).plusWeeks(2);
                } else {
                    candidate = base.with(TemporalAdjusters.nextOrSame(target));
                }
                return new AbsoluteDate(candidate, wd.group());
            }
        }
        return null;
    }

    private static RelativeDate matchRelativeDate(String text, LocalDate today) {
        Matcher rel = RELATIVE_DAYS.matcher(text);
        if (rel.find()) {
            String raw = rel.group(1);
            LocalDate d = switch (raw) {
                case "明天", "明日", "明早", "明晚" -> today.plusDays(1);
                case "后天" -> today.plusDays(2);
                case "大后天" -> today.plusDays(3);
                default -> today;
            };
            return new RelativeDate(d, raw, TimePrecision.DAY);
        }
        Matcher me = MONTH_END.matcher(text);
        if (me.find()) {
            String raw = me.group(1);
            boolean next = raw.startsWith("下");
            LocalDate day = today.withDayOfMonth(today.lengthOfMonth());
            if (next) {
                day = today.plusMonths(1).withDayOfMonth(today.plusMonths(1).lengthOfMonth());
            } else if (day.isBefore(today)) {
                day = today.withDayOfMonth(today.lengthOfMonth());
            }
            return new RelativeDate(day, raw, TimePrecision.RANGE);
        }
        return null;
    }

    private static ScopeRange matchRange(String text, LocalDate today) {
        Matcher ws = WEEK_SCOPE.matcher(text);
        if (!ws.find()) {
            return null;
        }
        String raw = ws.group(1);
        LocalDate start;
        LocalDate end;
        if (raw.startsWith("下周")) {
            start = today.with(TemporalAdjusters.nextOrSame(DayOfWeek.MONDAY)).plusWeeks(1);
            end = start.plusDays(6);
        } else {
            start = today;
            end = today.with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY));
        }
        OffsetDateTime startAt = Times.of(start.atStartOfDay().atZone(Times.ZONE).toOffsetDateTime());
        OffsetDateTime endAt = Times.of(end.atTime(23, 59, 59).atZone(Times.ZONE).toOffsetDateTime());
        return new ScopeRange(startAt, endAt, raw);
    }

    private static Clock matchClock(String text) {
        Matcher colon = COLON_TIME.matcher(text);
        if (colon.find()) {
            int hour = Integer.parseInt(colon.group(1));
            int minute = Integer.parseInt(colon.group(2));
            if (hour <= 23 && minute <= 59) {
                if (hasPmMarker(text)) {
                    hour = hour < 12 ? hour + 12 : hour;
                }
                return new Clock(java.time.LocalTime.of(hour, minute), TimePrecision.MINUTE, colon.group());
            }
        }
        Matcher ph = PERIOD_HOUR.matcher(text);
        if (ph.find()) {
            String period = ph.group(1);
            Integer hour = toHour(ph.group(2));
            if (hour == null) {
                return null;
            }
            int minute = ph.group(3) != null ? 30 : (ph.group(4) != null ? Integer.parseInt(ph.group(4)) : 0);
            if (period != null) {
                if (AFTERNOON.contains(period) && hour < 12) {
                    hour += 12;
                } else if (EVENING.contains(period) && hour < 12) {
                    hour += 12;
                } else if (MORNING.contains(period) && hour == 12) {
                    hour = 0;
                }
            } else if (hour <= 7) {
                // 「三点」不带时段词：多半指下午，标 HOUR 以体现不确定性
                hour += 12;
            }
            if (hour > 23) {
                hour = hour % 24;
            }
            TimePrecision precision = minute == 0 && ph.group(3) == null && ph.group(4) == null
                    ? TimePrecision.HOUR : TimePrecision.MINUTE;
            return new Clock(java.time.LocalTime.of(hour, minute), precision, ph.group());
        }
        return null;
    }

    private static boolean hasPmMarker(String text) {
        return text.contains("下午") || text.contains("傍晚") || text.contains("晚上");
    }

    private static Integer toHour(String raw) {
        try {
            return Integer.parseInt(raw);
        } catch (NumberFormatException e) {
            return CN_DIGITS.get(raw);
        }
    }

    private static int parseWeekday(String ch) {
        return switch (ch) {
            case "一", "1" -> 1;
            case "二", "2" -> 2;
            case "三", "3" -> 3;
            case "四", "4" -> 4;
            case "五", "5" -> 5;
            case "六", "6" -> 6;
            case "日", "天", "7" -> 7;
            default -> -1;
        };
    }

    /** 把短语定位成原文码位区间；找不到返回 null */
    static EvidenceSpan spanOf(String text, String phrase) {
        if (phrase == null || phrase.isBlank()) {
            return null;
        }
        int index = text.indexOf(phrase);
        if (index < 0) {
            return null;
        }
        int start = text.codePointCount(0, index);
        int end = start + RuleExtractor.codePointLength(phrase);
        try {
            return EvidenceSpan.of(text, start, end);
        } catch (EvidenceOutOfRangeException e) {
            return null;
        }
    }
}
