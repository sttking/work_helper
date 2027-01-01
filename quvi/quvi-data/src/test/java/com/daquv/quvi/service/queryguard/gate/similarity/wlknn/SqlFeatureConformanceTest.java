package com.daquv.quvi.service.queryguard.gate.similarity.wlknn;

import com.daquv.quvi.service.queryguard.gate.similarity.SimilarityGolden;
import com.daquv.quvi.service.queryguard.gate.similarity.fingerprint.WlFingerprint;
import com.daquv.quvi.sqlast.Expression;
import com.daquv.quvi.sqlast.dialect.Dialect;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: property — 판정이 <b>어느 이력에게 증언을 시킬지</b> 가르는 어휘가 종전과 같은가.
 *
 * <p>권고 판정 자체는 {@code SimilarityConformanceTest} 가 잰다. 여기서 특징과 위험 등급을 따로
 * 재는 이유는 <b>진단</b>이다: 판정이 갈렸을 때 원인이 지문인지 이 어휘인지 가려 주지 않으면,
 * 두 축이 얽힌 채로 한 숫자만 남는다.
 *
 * <p>분모 규칙은 지문 쪽과 같다 — 이 파서가 읽은 것만 센다.
 */
@DisplayName("유사도 이식 — 특징과 위험 등급의 diff")
class SqlFeatureConformanceTest {

    private static final Dialect POSTGRES = Dialect.of("postgres");

    private static final int TPC_FLOOR_PERCENT = 100;

    /**
     * <b>이름난 편차 하나는 대조에서 뺀다.</b> 상류 파서는 {@code EXISTS} 를 함수로 분류하고
     * 우리 파서는 아니다 — "컬럼을 함수로 감쌌나" 개수가 그만큼 갈린다. 맞추지 않는 이유는 둘이다:
     * 이 값을 <b>읽는 판정 규칙이 없고</b>(위험 등급은 산술·연결·상관 참조 쪽만 본다),
     * 맞추려면 상류 분류의 특이점을 우리 트리에 심어야 한다. 대신 여기서 빼고 <b>나머지 전부에
     * 100 을 요구</b>한다 — 뭉뚱그려 낮은 바닥값을 두면 다른 키가 흔들려도 안 보인다.
     */
    private static final String KNOWN_TAXONOMY_GAP = "func_on_col";

    /**
     * identity 코퍼스의 잔여는 지문 쪽과 같은 원인이다 — 이 파서가 모델링하지 않는 node 와 승격
     * 차이. 특징 추출은 node <b>타입</b>으로 갈래를 세므로 그 차이가 여기 그대로 비친다.
     *
     * <p><b>건수</b> 래칫인 이유도 지문 쪽과 같다: 분모("이 파서가 읽은 것")가 파서와 함께 자라서
     * 문법을 넓히면 맞은 건수가 늘어도 비율이 내려간다. {@code SimilarityConformanceTest} 의
     * 같은 이름 상수에 그 실측이 적혀 있다.
     */
    private static final int IDENTITY_FEATURE_FLOOR_COUNT = 479;

    /** 위험 등급은 특징의 일부만 읽으므로 특징보다 덜 갈린다. */
    private static final int IDENTITY_RISK_FLOOR_COUNT = 523;

    @Test
    @DisplayName("특징 — 개수·분류·테이블·컬럼·조인 토큰")
    void featuresMatch() {
        check(SimilarityGolden.TPC, "tpc", TPC_FLOOR_PERCENT, TPC_FLOOR_PERCENT, true);
        check(SimilarityGolden.IDENTITY, "identity",
                IDENTITY_FEATURE_FLOOR_COUNT, IDENTITY_RISK_FLOOR_COUNT, false);
    }

    private static void check(String resource, String corpus, int featureFloor, int riskFloor,
                              boolean asPercent) {
        SimilarityGolden.Tally features = new SimilarityGolden.Tally(corpus + "/특징");
        SimilarityGolden.Tally risks = new SimilarityGolden.Tally(corpus + "/위험 등급");

        for (JsonNode record : SimilarityGolden.load(resource)) {
            if (!SimilarityGolden.isComparable(record) || !record.has("feats")) {
                continue;
            }
            String sql = record.get("sql").asText();
            Expression tree;
            try {
                tree = WlFingerprint.parse(sql, POSTGRES);
            } catch (RuntimeException e) {
                continue; // 읽지 못한 입력은 분모에서 빠진다
            }
            SqlFeatures.Features extracted = SqlFeatures.extract(tree);
            Breakers.Risk risk = Breakers.of(tree, extracted);

            JsonNode expectedFeatures = record.get("feats");
            String want = render(without(intMap(expectedFeatures.get("counts"))), intMap(expectedFeatures.get("cat")),
                    strings(expectedFeatures.get("tables")), strings(expectedFeatures.get("columns")),
                    strings(expectedFeatures.get("join_tokens")));
            String got = render(without(nonZero(extracted.counts())), nonZero(extracted.cat()),
                    sorted(extracted.tables()), sorted(extracted.columns()), sorted(extracted.joinTokens()));
            features.record(want.equals(got), at(record) + "\n      기대 " + want + "\n      실제 " + got);

            String wantRisk = intMap(record.get("breakers")) + " sig=" + strings(record.get("sig"))
                    + " shape=" + shape(record.get("shape"));
            String gotRisk = nonZero(risk.counts()) + " sig=" + sorted(Breakers.signature(risk))
                    + " shape=" + shape(risk.shape());
            risks.record(wantRisk.equals(gotRisk), at(record) + "\n      기대 " + wantRisk + "\n      실제 " + gotRisk);
        }
        if (asPercent) {
            assertRatchet(features, featureFloor);
            assertRatchet(risks, riskFloor);
        } else {
            assertCountRatchet(features, featureFloor);
            assertCountRatchet(risks, riskFloor);
        }
    }

    // ── 하네스 ────────────────────────────────────────────────────────

    private static void assertRatchet(SimilarityGolden.Tally tally, int floor) {
        System.out.println(tally.report());
        assertThat(tally.percent())
                .as("%s — 바닥값이 내려갔다. 회귀이거나, 바닥값을 올려야 한다", tally.label())
                .isGreaterThanOrEqualTo(floor);
    }

    /** 분모가 파서와 함께 자라는 지표 — 비율이 아니라 맞은 건수로 잠근다. */
    private static void assertCountRatchet(SimilarityGolden.Tally tally, int floor) {
        System.out.println(tally.report());
        assertThat(tally.passed())
                .as("%s — 맞은 건수가 줄었다. 회귀이거나, 바닥값을 올려야 한다", tally.label())
                .isGreaterThanOrEqualTo(floor);
    }

    private static String render(Map<String, Integer> counts, Map<String, Integer> categories,
                                 List<String> tables, List<String> columns, List<String> joinTokens) {
        return "counts=" + counts + " cat=" + categories + " tables=" + tables
                + " columns=" + columns + " joins=" + joinTokens;
    }

    private static Map<String, Integer> without(Map<String, Integer> counts) {
        counts.remove(KNOWN_TAXONOMY_GAP);
        return counts;
    }

    private static Map<String, Integer> nonZero(Map<String, Integer> counter) {
        Map<String, Integer> out = new TreeMap<>();
        counter.forEach((key, value) -> {
            if (value != null && value != 0) {
                out.put(key, value);
            }
        });
        return out;
    }

    private static Map<String, Integer> intMap(JsonNode node) {
        Map<String, Integer> map = new TreeMap<>();
        for (Iterator<String> names = node.fieldNames(); names.hasNext(); ) {
            String name = names.next();
            map.put(name, node.get(name).asInt());
        }
        return map;
    }

    private static List<String> strings(JsonNode node) {
        List<String> out = new ArrayList<>();
        node.forEach(item -> out.add(item.asText()));
        return out;
    }

    private static List<String> sorted(Set<String> values) {
        List<String> out = new ArrayList<>(values);
        out.sort(null);
        return out;
    }

    private static String shape(JsonNode node) {
        return node == null || node.isNull()
                ? "null"
                : node.get(0).asText() + "/" + node.get(1).asBoolean() + "/" + node.get(2).asBoolean();
    }

    private static String shape(Breakers.Shape shape) {
        return shape == null ? "null" : shape.table() + "/" + shape.strong() + "/" + shape.filtered();
    }

    private static String at(JsonNode record) {
        return "#" + record.get("i").asInt();
    }
}
