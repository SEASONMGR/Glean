package com.soothingtech.glean.task.extract;

import com.soothingtech.glean.task.domain.Poi;
import com.soothingtech.glean.task.domain.PoiRepository;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 地点原文 → 本地 POI 词典对齐（#32）。
 *
 * <p><b>零外部调用</b>：只读 {@code poi} 表（用户自己的地点词典），不碰任何地图 API，
 * 也不从 ingest / external 取数。
 *
 * <p>匹配方式：把词典里每个点的正式名与别名，按长度降序在原文中做子串匹配
 * （长词优先，避免"驿站"抢占"菜鸟驿站"）。命中的不同 POI 数为 1 → 唯一；>1 → 多候选；0 → 未命中。
 *
 * <p>字典为空、该点被禁用、或查询异常时一律走"未命中"，<b>不抛异常</b>。
 */
@Component
public class PlaceAligner {

    /** 唯一命中 */
    public static final double C_PLACE_UNIQUE = 1.0;
    /** 多个候选：折半 */
    public static final double C_PLACE_AMBIGUOUS = 0.5;
    /** 未命中 */
    public static final double C_PLACE_MISS = 0.0;

    private final PoiRepository poiRepository;

    public PlaceAligner(PoiRepository poiRepository) {
        this.poiRepository = poiRepository;
    }

    /**
     * 从原文里抽取地点短语并对齐到词典。
     *
     * @param text   原文
     * @param userId 词典归属用户
     */
    public PlaceMatch align(String text, UUID userId) {
        if (text == null || text.isBlank() || userId == null) {
            return PlaceMatch.none();
        }

        List<Poi> dictionary;
        try {
            dictionary = poiRepository.findByUserIdAndEnabledTrueOrderByNameAsc(userId);
        } catch (RuntimeException e) {
            // 词典读不出来就当作没有词典，不让任务丢
            return PlaceMatch.none();
        }
        if (dictionary == null || dictionary.isEmpty()) {
            return PlaceMatch.none();
        }

        // 命中的 POI（按首次出现位置排序），以及每个 POI 命中的词
        Map<UUID, Hit> hits = new LinkedHashMap<>();
        for (Poi poi : dictionary) {
            for (String term : poi.matchTerms()) {
                int index = text.indexOf(term);
                if (index < 0) {
                    continue;
                }
                hits.computeIfAbsent(poi.getId(), k -> new Hit(poi, index, term));
                break; // 同一个 POI 只取它最长（最先匹配到）的那个写法
            }
        }

        if (hits.isEmpty()) {
            // 未命中：尽量把疑似地点短语原样留在证据里
            return miss(text, extractRawPhrase(text));
        }

        List<Hit> ordered = new ArrayList<>(hits.values());
        ordered.sort((a, b) -> Integer.compare(a.index(), b.index()));
        List<String> candidateNames = ordered.stream().map(h -> h.poi().getName()).toList();

        if (ordered.size() == 1) {
            Hit only = ordered.get(0);
            EvidenceSpan span = spanOf(text, only.term());
            Map<String, Object> evidence = new LinkedHashMap<>();
            evidence.put("text", only.term());
            evidence.put("matchedTerm", only.term());
            evidence.put("alignedName", only.poi().getName());
            evidence.put("ambiguous", false);
            evidence.put("candidates", candidateNames);
            if (only.poi().getArea() != null) {
                evidence.put("area", only.poi().getArea());
            }
            if (span != null) {
                evidence.put("span", List.of(span.start(), span.end()));
            }
            return new PlaceMatch(only.poi().getId(), only.poi().getName(), candidateNames,
                    C_PLACE_UNIQUE, evidence, PlaceMatch.MatchKind.UNIQUE);
        }

        // 多候选：不硬选，placeId 置 null
        Hit first = ordered.get(0);
        EvidenceSpan span = spanOf(text, first.term());
        Map<String, Object> evidence = new LinkedHashMap<>();
        evidence.put("text", first.term());
        evidence.put("ambiguous", true);
        evidence.put("candidates", candidateNames);
        if (span != null) {
            evidence.put("span", List.of(span.start(), span.end()));
        }
        return new PlaceMatch(null, null, candidateNames,
                C_PLACE_AMBIGUOUS, evidence, PlaceMatch.MatchKind.AMBIGUOUS);
    }

    private static PlaceMatch miss(String text, String rawPhrase) {
        if (rawPhrase == null) {
            return PlaceMatch.none();
        }
        EvidenceSpan span = spanOf(text, rawPhrase);
        Map<String, Object> evidence = new LinkedHashMap<>();
        evidence.put("text", rawPhrase);
        evidence.put("ambiguous", false);
        evidence.put("candidates", List.of());
        if (span != null) {
            evidence.put("span", List.of(span.start(), span.end()));
        }
        return new PlaceMatch(null, null, List.of(), C_PLACE_MISS, evidence, PlaceMatch.MatchKind.MISS);
    }

    /**
     * 词典没命中时，把地点短语按常见句式原样抠出来：
     * 「去/到/在/从 + 地点」或「地点 + 取/拿/还/交」。
     * 抠不出就返回 null（宁可不填，也不瞎猜）。
     */
    static String extractRawPhrase(String text) {
        java.util.regex.Matcher afterPrep = java.util.regex.Pattern
                .compile("(?:去|到|在|从)([\\u4e00-\\u9fa5A-Za-z0-9]{2,12}(?:驿站|楼|馆|中心|食堂|超市|门|室|厅|馆|站|苑|园))")
                .matcher(text);
        if (afterPrep.find()) {
            return afterPrep.group(1);
        }
        return null;
    }

    static EvidenceSpan spanOf(String text, String phrase) {
        if (phrase == null || phrase.isBlank()) {
            return null;
        }
        int index = text.indexOf(phrase);
        if (index < 0) {
            return null;
        }
        try {
            int start = text.codePointCount(0, index);
            return EvidenceSpan.of(text, start, start + RuleExtractor.codePointLength(phrase));
        } catch (EvidenceOutOfRangeException e) {
            return null;
        }
    }

    private record Hit(Poi poi, int index, String term) {
    }

    /** 供测试与排查：当前用户的词典规模 */
    public int dictionarySize(UUID userId) {
        return poiRepository.findByUserIdAndEnabledTrueOrderByNameAsc(userId).size();
    }

    /** 同义词归一化：去空白，用于比较别名与原文片段（保留给后续扩展） */
    static String normalize(String raw) {
        return raw == null ? "" : raw.strip().replaceAll("\\s+", "");
    }
}
