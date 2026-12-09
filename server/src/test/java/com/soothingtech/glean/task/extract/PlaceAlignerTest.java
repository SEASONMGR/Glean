package com.soothingtech.glean.task.extract;

import com.soothingtech.glean.task.domain.Poi;
import com.soothingtech.glean.task.domain.PoiRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * #32 地点对齐三档单测：唯一命中 / 多候选 / 未命中。
 *
 * <p>用本测试自己插入的固定假字典（每个方法一个独立 userId），不依赖任何真实 POI 数据，
 * 也不做任何外部地图调用。
 */
@SpringBootTest
@ActiveProfiles("test")
class PlaceAlignerTest {

    @Autowired
    private PlaceAligner placeAligner;

    @Autowired
    private PoiRepository poiRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private UUID userId;

    @BeforeEach
    void setUpUser() {
        assumeTrue(com.soothingtech.glean.task.TestDataSourceConfig.isAvailable(), "PostgreSQL 不可用，跳过");
        userId = UUID.randomUUID();
        // poi.user_id 有外键，先造一个最小 app_user
        jdbcTemplate.update("INSERT INTO app_user (id, phone, created_at, updated_at) VALUES (?, ?, now(), now())",
                userId, "199" + String.format("%08d", Math.abs(userId.hashCode()) % 100_000_000));
    }

    private Poi poi(String name, List<String> aliases, boolean enabled) {
        return poiRepository.save(new Poi(userId, name, aliases, "南校区", enabled));
    }

    // ---------------- 唯一命中 ----------------

    @Test
    void uniqueHitByAliasIsHighConfidence() {
        Poi st = poi("菜鸟驿站（南门）", List.of("菜鸟驿站", "门口驿站"), true);

        PlaceMatch match = placeAligner.align("周六下午去菜鸟驿站取快递", userId);

        assertThat(match.kind()).isEqualTo(PlaceMatch.MatchKind.UNIQUE);
        assertThat(match.placeId()).isEqualTo(st.getId());
        assertThat(match.name()).isEqualTo("菜鸟驿站（南门）");
        assertThat(match.confidence()).isGreaterThanOrEqualTo(0.85);
        assertThat(match.evidence()).containsEntry("ambiguous", false);
        assertThat(match.evidence().get("span")).isNotNull();
    }

    @Test
    void longTermWinsOverShortAliasOfSamePoi() {
        Poi st = poi("菜鸟驿站（南门）", List.of("驿站", "菜鸟驿站"), true);

        PlaceMatch match = placeAligner.align("去菜鸟驿站拿包裹", userId);

        assertThat(match.kind()).isEqualTo(PlaceMatch.MatchKind.UNIQUE);
        assertThat(match.evidence()).containsEntry("matchedTerm", "菜鸟驿站");
    }

    // ---------------- 多候选 ----------------

    @Test
    void multipleCandidatesAreNotGuessed() {
        poi("一号快递柜", List.of("快递柜"), true);
        poi("二号快递柜", List.of("快递柜"), true);

        PlaceMatch match = placeAligner.align("明天去快递柜取件", userId);

        assertThat(match.kind()).isEqualTo(PlaceMatch.MatchKind.AMBIGUOUS);
        assertThat(match.placeId()).as("多候选绝不硬选").isNull();
        assertThat(match.name()).isNull();
        assertThat(match.confidence()).isLessThanOrEqualTo(0.5);
        assertThat(match.candidates()).containsExactlyInAnyOrder("一号快递柜", "二号快递柜");
        assertThat(match.evidence()).containsEntry("ambiguous", true);
        assertThat(match.evidence().get("candidates")).isInstanceOf(List.class);
    }

    // ---------------- 未命中 ----------------

    @Test
    void missKeepsRawPlaceText() {
        poi("菜鸟驿站（南门）", List.of("菜鸟驿站"), true);

        PlaceMatch match = placeAligner.align("明天去图书馆取快递", userId);

        assertThat(match.kind()).isEqualTo(PlaceMatch.MatchKind.MISS);
        assertThat(match.placeId()).isNull();
        assertThat(match.confidence()).isLessThanOrEqualTo(0.4);
        assertThat(match.evidence().get("text")).isEqualTo("图书馆");
    }

    @Test
    void emptyDictionaryIsMissNotError() {
        PlaceMatch match = placeAligner.align("明天去图书馆取快递", userId);

        assertThat(match.kind()).isEqualTo(PlaceMatch.MatchKind.MISS);
        assertThat(match.placeId()).isNull();
    }

    @Test
    void disabledPoiIsNotMatched() {
        poi("菜鸟驿站（南门）", List.of("菜鸟驿站"), false);

        PlaceMatch match = placeAligner.align("去菜鸟驿站取件", userId);

        assertThat(match.kind()).isEqualTo(PlaceMatch.MatchKind.MISS);
        assertThat(match.placeId()).isNull();
    }

    @Test
    void nullAndBlankInputsDoNotThrow() {
        assertThat(placeAligner.align(null, userId).kind()).isEqualTo(PlaceMatch.MatchKind.MISS);
        assertThat(placeAligner.align("   ", userId).kind()).isEqualTo(PlaceMatch.MatchKind.MISS);
        assertThat(placeAligner.align("去菜鸟驿站", null).kind()).isEqualTo(PlaceMatch.MatchKind.MISS);
    }

    @Test
    void noPlacePhraseAtAllIsMiss() {
        poi("菜鸟驿站（南门）", List.of("菜鸟驿站"), true);

        PlaceMatch match = placeAligner.align("明天交班费 20 元", userId);

        assertThat(match.kind()).isEqualTo(PlaceMatch.MatchKind.MISS);
        assertThat(match.placeId()).isNull();
    }

    @Test
    void evidenceSpanMatchesOriginalText() {
        poi("菜鸟驿站（南门）", List.of("菜鸟驿站"), true);
        String text = "周六下午去菜鸟驿站取快递";

        PlaceMatch match = placeAligner.align(text, userId);
        @SuppressWarnings("unchecked")
        List<Integer> span = (List<Integer>) match.evidence().get("span");

        assertThat(EvidenceSpan.substringByCodePoint(text, span.get(0), span.get(1)))
                .isEqualTo(match.evidence().get("matchedTerm"));
    }

    @Test
    void dictionaryIsPerUser() {
        poi("菜鸟驿站（南门）", List.of("菜鸟驿站"), true);
        UUID other = UUID.randomUUID();
        jdbcTemplate.update("INSERT INTO app_user (id, phone, created_at, updated_at) VALUES (?, ?, now(), now())",
                other, "198" + String.format("%08d", Math.abs(other.hashCode()) % 100_000_000));

        assertThat(placeAligner.align("去菜鸟驿站取件", other).kind()).isEqualTo(PlaceMatch.MatchKind.MISS);
    }

    @Test
    void poiAliasesRoundTripThroughJsonb() {
        Poi saved = poi("三食堂", List.of("三食", "第三食堂"), true);
        Poi reloaded = poiRepository.findById(saved.getId()).orElseThrow();

        assertThat(reloaded.getAliases()).containsExactly("三食", "第三食堂");
        assertThat(reloaded.matchTerms()).first().isEqualTo("第三食堂"); // 最长优先
        assertThat(Map.of("name", reloaded.getName())).containsEntry("name", "三食堂");
    }
}
