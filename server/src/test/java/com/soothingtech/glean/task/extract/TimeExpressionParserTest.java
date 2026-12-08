package com.soothingtech.glean.task.extract;

import com.soothingtech.glean.common.Times;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.time.OffsetDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * #31 时间表达式归一化单测。
 *
 * <p>所有用例都以固定的 {@code capturedAt} 为基准（不依赖 now()），覆盖任务卡列出的
 * 绝对日 / 相对日 / 时刻 / 期限词 / 模糊词五类，外加"基准驱动"与"本周内"边界。
 */
@SpringBootTest
@ActiveProfiles("test")
class TimeExpressionParserTest {

    /** 2026-12-07 是周一，便于推算"本周日" */
    private static final OffsetDateTime MONDAY = OffsetDateTime.parse("2026-12-07T09:00:00+08:00");

    @Autowired
    private TimeExpressionParser parser;

    // ---------------- 核心验收断言 ----------------

    @Test
    void tomorrowThreePmDeadline() {
        TimeRange range = parser.parse("明天下午三点前交班费", MONDAY);

        assertThat(range.deadline()).isNotNull();
        assertThat(range.deadline()).isEqualTo(OffsetDateTime.parse("2026-12-08T15:00:00+08:00"));
        assertThat(range.precision()).isIn(TimePrecision.MINUTE, TimePrecision.HOUR);
        assertThat(range.evidence()).isNotNull();
        assertThat(range.evidence().text()).contains("明天");
    }

    @Test
    void thisWeekDeadlineIsSundayEndOfDay() {
        TimeRange range = parser.parse("本周内把材料交上去", MONDAY);

        OffsetDateTime expected = OffsetDateTime.parse("2026-12-13T23:59:59+08:00");
        assertThat(range.deadline()).isEqualTo(expected);
        assertThat(range.windowEnd()).isEqualTo(expected);
        assertThat(range.precision()).isEqualTo(TimePrecision.RANGE);
        assertThat(range.cTime()).isLessThan(1.0);
    }

    @Test
    void vagueWordsProduceUnknown() {
        for (String text : new String[]{"尽快处理一下", "有空再说", "看情况吧", "回头弄"}) {
            TimeRange range = parser.parse(text, MONDAY);
            assertThat(range.windowStart()).as(text).isNull();
            assertThat(range.windowEnd()).as(text).isNull();
            assertThat(range.deadline()).as(text).isNull();
            assertThat(range.precision()).as(text).isEqualTo(TimePrecision.UNKNOWN);
            assertThat(range.cTime()).as(text).isLessThanOrEqualTo(0.3);
        }
    }

    @Test
    void relativeTimeIsDrivenByCapturedAtNotNow() {
        String text = "明天下午三点前交班费";
        OffsetDateTime a = parser.parse(text, MONDAY).deadline();
        OffsetDateTime b = parser.parse(text, MONDAY.plusDays(3)).deadline();

        assertThat(a).isNotNull();
        assertThat(b).isNotNull();
        assertThat(java.time.Duration.between(a, b).toDays()).isEqualTo(3);
    }

    // ---------------- 绝对日 ----------------

    @Test
    void absoluteDates() {
        // 无期限词：落在窗口里（当天 23:59:59）
        assertThat(parser.parse("周三开会", MONDAY).windowEnd())
                .isEqualTo(OffsetDateTime.parse("2026-12-09T23:59:59+08:00"));
        // 有期限词：归到 deadline
        assertThat(parser.parse("12月5日前交材料", MONDAY).deadline().toLocalDate())
                .isEqualTo(java.time.LocalDate.of(2027, 12, 5)); // 已过则顺延次年
        assertThat(parser.parse("2026-12-25 前交材料", MONDAY).deadline().toLocalDate())
                .isEqualTo(java.time.LocalDate.of(2026, 12, 25));
    }

    @Test
    void nextWeekScope() {
        // 基准是周一 2026-12-07；"下周"区间为下周一 00:00 到 下周日 23:59:59
        TimeRange next = parser.parse("下周把材料交上去", MONDAY);
        assertThat(next.windowStart()).isEqualTo(OffsetDateTime.parse("2026-12-14T00:00:00+08:00"));
        assertThat(next.windowEnd()).isEqualTo(OffsetDateTime.parse("2026-12-20T23:59:59+08:00"));
        assertThat(next.precision()).isEqualTo(TimePrecision.RANGE);
    }

    // ---------------- 相对日 ----------------

    @Test
    void relativeDays() {
        // 无期限词 → 窗口
        assertThat(parser.parse("今天开会", MONDAY).windowStart().toLocalDate())
                .isEqualTo(MONDAY.toLocalDate());
        assertThat(parser.parse("明天开会", MONDAY).windowStart().toLocalDate())
                .isEqualTo(MONDAY.toLocalDate().plusDays(1));
        assertThat(parser.parse("后天开会", MONDAY).windowStart().toLocalDate())
                .isEqualTo(MONDAY.toLocalDate().plusDays(2));
        assertThat(parser.parse("大后天开会", MONDAY).windowStart().toLocalDate())
                .isEqualTo(MONDAY.toLocalDate().plusDays(3));
        // 有期限词 → 截止
        assertThat(parser.parse("明天前交", MONDAY).deadline().toLocalDate())
                .isEqualTo(MONDAY.toLocalDate().plusDays(1));
    }

    @Test
    void monthEndIsLastDayOfMonth() {
        TimeRange range = parser.parse("月底前交班费", MONDAY);
        assertThat(range.deadline().toLocalDate()).isEqualTo(java.time.LocalDate.of(2026, 12, 31));
        assertThat(range.precision()).isIn(TimePrecision.RANGE, TimePrecision.DAY);
    }

    // ---------------- 时刻 ----------------

    @Test
    void colonTime() {
        TimeRange range = parser.parse("明天15:30面谈", MONDAY);
        assertThat(range.windowStart()).isEqualTo(OffsetDateTime.parse("2026-12-08T15:30:00+08:00"));
        assertThat(range.precision()).isEqualTo(TimePrecision.MINUTE);

        TimeRange before = parser.parse("明天15:30前到", MONDAY);
        assertThat(before.deadline()).isEqualTo(OffsetDateTime.parse("2026-12-08T15:30:00+08:00"));
    }

    @Test
    void morningTen() {
        TimeRange range = parser.parse("明天上午十点前签到", MONDAY);
        assertThat(range.deadline()).isEqualTo(OffsetDateTime.parse("2026-12-08T10:00:00+08:00"));
    }

    @Test
    void halfPast() {
        TimeRange range = parser.parse("下午三点半开会", MONDAY);
        assertThat(range.windowStart()).isEqualTo(OffsetDateTime.parse("2026-12-07T15:30:00+08:00"));
        assertThat(range.precision()).isEqualTo(TimePrecision.MINUTE);
    }

    // ---------------- 期限词 vs 窗口 ----------------

    @Test
    void deadlineWordRoutesToDeadlineColumn() {
        TimeRange withWord = parser.parse("明天下午三点前交", MONDAY);
        assertThat(withWord.deadline()).isNotNull();
        assertThat(withWord.windowStart()).isNull();

        TimeRange withoutWord = parser.parse("明天下午三点交", MONDAY);
        assertThat(withoutWord.windowStart()).isNotNull();
        assertThat(withoutWord.deadline()).isNull();
    }

    // ---------------- 边界 ----------------

    @Test
    void noTimeInfoIsUnknownWithoutThrowing() {
        TimeRange range = parser.parse("把材料整理一下", MONDAY);
        assertThat(range.isEmpty()).isTrue();
        assertThat(range.precision()).isEqualTo(TimePrecision.UNKNOWN);
    }

    @Test
    void nullInputsDoNotThrow() {
        assertThat(parser.parse(null, MONDAY).precision()).isEqualTo(TimePrecision.UNKNOWN);
        assertThat(parser.parse("明天下午三点前", null).precision()).isEqualTo(TimePrecision.UNKNOWN);
    }

    @Test
    void outputUsesShanghaiZone() {
        TimeRange range = parser.parse("明天下午三点前", OffsetDateTime.parse("2026-12-07T09:00:00Z"));
        assertThat(range.deadline().getOffset()).isEqualTo(Times.ZONE.getRules().getOffset(range.deadline().toInstant()));
    }

    @Test
    void evidenceSpanWithinText() {
        String text = "明天下午三点前交班费";
        TimeRange range = parser.parse(text, MONDAY);
        assertThat(range.evidence()).isNotNull();
        assertThat(range.evidence().end()).isLessThanOrEqualTo(RuleExtractor.codePointLength(text));
        assertThat(EvidenceSpan.substringByCodePoint(text, range.evidence().start(), range.evidence().end()))
                .isEqualTo(range.evidence().text());
    }
}
