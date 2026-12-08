package com.soothingtech.glean.task.extract;

import com.soothingtech.glean.task.domain.TaskType;

import java.util.List;
import java.util.Map;

/**
 * 类型到代表性关键词的映射，仅用于在原文中定位类型证据区间。
 *
 * <p>关键词与 {@code lexicon_entry} 预置词典（V3__ingest.sql）保持同口径；
 * 这里只读不做判定——判定仍由 {@code RulePrefilter} 负责。
 */
final class LexiconKeywords {

    private static final Map<TaskType, List<String>> KEYWORDS = Map.of(
            TaskType.PICKUP, List.of("取件", "取快递", "拿快递", "快递", "菜鸟驿站", "驿站", "包裹", "领取"),
            TaskType.PAYMENT, List.of("缴费", "交费", "电费", "水费", "班费", "学费", "校园卡", "充值", "补缴"),
            TaskType.BOOKING, List.of("预约", "挂号", "体检", "面试", "报修", "疫苗"),
            TaskType.RETURN, List.of("归还", "还书", "图书馆", "借阅", "器材", "退还"),
            TaskType.APPOINTMENT, List.of("开会", "班会", "组会", "值日", "提交", "打印", "截止")
    );

    private LexiconKeywords() {
    }

    /** 返回该类型在文本中最先出现的关键词；都没有返回 null */
    static String firstMatch(String text, TaskType type) {
        String best = null;
        int bestIndex = Integer.MAX_VALUE;
        for (String keyword : KEYWORDS.getOrDefault(type, List.of())) {
            int index = text.indexOf(keyword);
            if (index >= 0 && index < bestIndex) {
                bestIndex = index;
                best = keyword;
            }
        }
        return best;
    }
}
