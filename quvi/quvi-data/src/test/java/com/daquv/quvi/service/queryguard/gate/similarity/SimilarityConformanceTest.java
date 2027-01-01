package com.daquv.quvi.service.queryguard.gate.similarity;

import com.daquv.quvi.service.queryguard.gate.similarity.fingerprint.Cosine;
import com.daquv.quvi.service.queryguard.gate.similarity.fingerprint.Fingerprint;
import com.daquv.quvi.service.queryguard.gate.similarity.fingerprint.WlFingerprint;
import com.daquv.quvi.service.queryguard.gate.similarity.wlknn.WlKnnBackend;
import com.daquv.quvi.sqlast.dialect.Dialect;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: property — 판정을 옮기면서 <b>눈금이 움직였는지</b>를 통과율(%)로 재고, 한 번 오른
 * 수치가 내려가지 않게 잡는다.
 *
 * <p>정답지는 종전 구현이 같은 코퍼스에서 낸 값이고 골든 파일로 떨어져 있다({@link SimilarityGolden}).
 *
 * <p><b>라벨 글자를 대조하지 않는다.</b> 라운드 1 이상의 라벨은 다이제스트 문자열이라 해시가
 * 다르면 글자가 다르다 — 글자를 맞추려 들면 이식본이 상류의 해시 함수에 묶인다. 대신 해시가
 * 달라도 같아야 하는 것을 잰다:
 * <ul>
 *   <li><b>라운드 0 히스토그램</b> — node 이름·리터럴 갈래·식별자 소문자라 해시를 안 탄다.</li>
 *   <li><b>라운드별 서로 다른 라벨 수</b> — 라벨 집합이 1:1 대응이면 같다. 두 라벨이 한 값으로
 *       접히면 여기서 줄어든다.</li>
 *   <li><b>코사인</b> — <b>게이트가 실제로 보는 값</b>이고, 1:1 대응이면 비트까지 같아야 한다.</li>
 *   <li><b>이웃과 권고 판정</b> — 위가 다 같아도 정렬·계급 해석이 어긋나면 여기서 갈린다.</li>
 * </ul>
 *
 * <p><b>여기서 100 이 나와도 이관을 확정하지 않는다.</b> 이 코퍼스는 분석 질의 표본이고, 판정을
 * 가르는 것은 배포된 연결의 pool 이 어떻게 구성돼 있는가다. 확정은 그 배포에서 잰다.
 */
@DisplayName("유사도 이식 — 종전 구현과의 diff")
class SimilarityConformanceTest {

    private static final Dialect POSTGRES = Dialect.of("postgres");

    /**
     * 실전 분석 질의. 이쪽이 주 지표이고, <b>바닥값은 100 이다</b> — 고객 SQL 의 분포에 가장 가까운
     * 코퍼스에서 눈금이 한 비트라도 움직이면 그건 회귀다.
     */
    private static final int TPC_FLOOR_PERCENT = 100;

    /**
     * 상류가 <b>문법을 훑으려고 일부러 쓴</b> 코퍼스에서 <b>읽히는 비율</b>. 이 숫자를 100 으로
     * 올리는 것은 목표가 아니다 — 잔여 실패는 DDL·방언 확장·session 명령이 지배하고 그것은 이식
     * 범위에서 <b>뺀</b> 것이다. 여기 두는 이유는 읽히는 범위가 <b>줄면</b> 알아야 하기 때문이다:
     * pool 항목이 안 읽히면 조용히 색인에서 빠지고, 질의가 안 읽히면 fail-closed 로 막힌다.
     */
    private static final int IDENTITY_PARSE_FLOOR_PERCENT = 50;

    /**
     * <b>분모에 유의한다.</b> 눈금 지표는 "이 파서가 읽은 것" 만 센다. 읽지 못한 입력의 지문
     * 불일치는 지문의 문제가 아니고, 섞으면 두 축이 서로를 가린다.
     *
     * <p>그래서 identity 쪽은 <b>건수</b> 래칫이다({@link #assertCountRatchet}). 비율로 두면
     * 문법을 넓힐 때마다 깨진다 — 2026-08-25 이 실제로 그랬다: 읽힘 452 → 526, 맞은 건수는
     * round0 385 → 426 · rounds 429 → 483 · cosine 10,886 → 13,699 으로 <b>전부 올랐는데</b>
     * 새로 읽게 된 질의가 아직 상류와 같은 어휘로 서지 않아 <b>비율은 내려갔다</b>.
     * 그때 tpc 쪽은 모든 축이 100 으로 미동도 없었다 — 눈금은 안 움직였다는 뜻이다.
     *
     * <p>identity 코퍼스에서 100 이 아닌 잔여는 <b>라벨 규칙이 아니라 node 어휘</b>다:
     * <ul>
     *   <li>이 파서가 아예 모델링하지 않는 node — {@code Map} · {@code Array} · 타입 접두 리터럴.
     *       그 자리에 다른 node 가 서므로 라운드 0 라벨이 갈린다.</li>
     *   <li>승격 차이 — 상류가 클래스로 올린 함수를 우리는 이름만 든 함수로 남긴다. 판별력이
     *       주는 것은 맞고, <b>이번 이관에서는 고치지 않는다</b>: 고치면 이 하네스가 잴 것이
     *       없어진다.</li>
     *   <li>node 수가 다른 몇 건 — 같은 문장을 한 node 더/덜 세운 것이라 라벨이 아니라 트리
     *       모양의 차이다.</li>
     * </ul>
     */
    private static final int IDENTITY_ROUND0_FLOOR_COUNT = 426;

    /** 라벨 집합의 1:1 대응. 위 잔여 중 node 수가 갈린 것만 여기 남는다. */
    private static final int IDENTITY_ROUNDS_FLOOR_COUNT = 483;

    /** 지문이 갈린 한 건은 그 행의 열 전부를 어긋나게 하므로 지문 지표보다 조금 낮다. */
    private static final int IDENTITY_COSINE_FLOOR_COUNT = 13699;

    private static final int TOP_K = 5;

    // ── 지문 ──────────────────────────────────────────────────────────

    @Test
    @DisplayName("읽히는 범위 — 이 파서가 코퍼스의 몇 %를 읽나")
    void parseCoverageHolds() {
        assertRatchet(parseCoverage(SimilarityGolden.TPC, "tpc"), TPC_FLOOR_PERCENT);
        assertRatchet(parseCoverage(SimilarityGolden.IDENTITY, "identity"), IDENTITY_PARSE_FLOOR_PERCENT);
    }

    @Test
    @DisplayName("지문 — 라운드 0 라벨과 라운드별 라벨 수")
    void fingerprintMatches() {
        checkFingerprint(SimilarityGolden.TPC, "tpc", TPC_FLOOR_PERCENT, TPC_FLOOR_PERCENT, true);
        checkFingerprint(SimilarityGolden.IDENTITY, "identity",
                IDENTITY_ROUND0_FLOOR_COUNT, IDENTITY_ROUNDS_FLOOR_COUNT, false);
    }

    @Test
    @DisplayName("코사인 — 게이트가 보는 값이 비트까지 같은가")
    void cosineMatchesBitForBit() {
        checkCosine(SimilarityGolden.TPC, "tpc", TPC_FLOOR_PERCENT, true);
        checkCosine(SimilarityGolden.IDENTITY, "identity", IDENTITY_COSINE_FLOOR_COUNT, false);
    }

    /**
     * <b>tpc 만 잰다.</b> 판정은 pool 이 <b>같아야</b> 견줄 수 있는데, 읽히지 않는 항목이 하나라도
     * 있으면 이쪽 pool 에서만 빠져 이웃 목록이 통째로 어긋난다 — 그때 재는 것은 판정이 아니라
     * 문법 표면이다. tpc 는 전량이 읽히므로 pool 이 같고, 그래서 여기서만 성립한다.
     */
    @Test
    @DisplayName("이웃과 권고 판정 — pool 규약대로 돌려서")
    void neighborsAndVerdictMatch() {
        checkJudgement(SimilarityGolden.TPC, "tpc");
    }

    // ── 측정 ──────────────────────────────────────────────────────────

    private static SimilarityGolden.Tally parseCoverage(String resource, String corpus) {
        SimilarityGolden.Tally tally = new SimilarityGolden.Tally(corpus + "/읽힘");
        for (JsonNode record : SimilarityGolden.load(resource)) {
            if (!SimilarityGolden.isComparable(record)) {
                continue;
            }
            try {
                WlFingerprint.parse(record.get("sql").asText(), POSTGRES);
                tally.record(true, null);
            } catch (RuntimeException e) {
                tally.record(false, at(record) + " " + e.getMessage());
            }
        }
        return tally;
    }

    private static void checkFingerprint(String resource, String corpus, int roundZeroFloor,
                                         int roundsFloor, boolean asPercent) {
        SimilarityGolden.Tally roundZero = new SimilarityGolden.Tally(corpus + "/round0");
        SimilarityGolden.Tally perRound = new SimilarityGolden.Tally(corpus + "/rounds");

        for (JsonNode record : SimilarityGolden.load(resource)) {
            if (!SimilarityGolden.isComparable(record)) {
                continue;
            }
            Map<String, Integer> histogram;
            try {
                histogram = WlFingerprint.histogram(WlFingerprint.parse(record.get("sql").asText(), POSTGRES));
            } catch (RuntimeException e) {
                continue; // 읽지 못한 입력은 분모에서 빠진다 — IDENTITY_ROUND0_FLOOR_PERCENT 참고
            }

            Map<String, Integer> expectedRoundZero = intMap(record.get("round0"));
            Map<String, Integer> actualRoundZero = roundOf(histogram, 0);
            roundZero.record(expectedRoundZero.equals(actualRoundZero),
                    at(record) + " " + firstDifference(expectedRoundZero, actualRoundZero));

            List<String> expected = new ArrayList<>();
            for (JsonNode round : record.get("rounds")) {
                expected.add(round.get(0).asInt() + "/" + round.get(1).asInt());
            }
            List<String> actual = new ArrayList<>();
            for (int round = 0; round <= WlFingerprint.NUM_ITERATIONS; round++) {
                Map<String, Integer> labels = roundOf(histogram, round);
                actual.add(labels.size() + "/"
                        + labels.values().stream().mapToInt(Integer::intValue).sum());
            }
            perRound.record(expected.equals(actual), at(record) + " 기대 " + expected + " 실제 " + actual);
        }
        if (asPercent) {
            assertRatchet(roundZero, roundZeroFloor);
            assertRatchet(perRound, roundsFloor);
        } else {
            assertCountRatchet(roundZero, roundZeroFloor);
            assertCountRatchet(perRound, roundsFloor);
        }
    }

    private static void checkCosine(String resource, String corpus, int floor, boolean asPercent) {
        List<JsonNode> records = SimilarityGolden.load(resource);
        List<Fingerprint> fingerprints = fingerprints(records);

        SimilarityGolden.Tally tally = new SimilarityGolden.Tally(corpus + "/cosine");
        for (int left = 0; left < records.size(); left++) {
            JsonNode record = records.get(left);
            if (!record.has("cos")) {
                continue;
            }
            int stride = record.get("cos_stride").asInt();
            JsonNode row = record.get("cos");
            for (int column = 0; column < row.size(); column++) {
                if (row.get(column).isNull()) {
                    continue;
                }
                int right = column * stride;
                if (fingerprints.get(left) == null || fingerprints.get(right) == null) {
                    continue; // 한쪽이라도 못 읽으면 분모에서 빠진다
                }
                double expected = Double.parseDouble(row.get(column).asText());
                double actual = Cosine.of(fingerprints.get(left), fingerprints.get(right));
                tally.record(expected == actual,
                        "cos[" + left + "][" + right + "] 기대 " + expected + " 실제 " + actual);
            }
        }
        if (asPercent) {
            assertRatchet(tally, floor);
        } else {
            assertCountRatchet(tally, floor);
        }
    }

    private static void checkJudgement(String resource, String corpus) {
        List<JsonNode> records = SimilarityGolden.load(resource);
        SimilarityBackend wlknn = new WlKnnBackend();

        // pool 두 개(짝수·홀수)를 각각 한 번만 세운다 — 규약이 그렇게 생긴 이유는 정답지 쪽 클래스doc 에.
        List<SimilarityIndex> knnPools = List.of(
                wlknn.build(SimilarityGolden.pool(records, 0), POSTGRES),
                wlknn.build(SimilarityGolden.pool(records, 1), POSTGRES));

        SimilarityGolden.Tally knnNeighbors = new SimilarityGolden.Tally(corpus + "/wlknn 이웃");
        SimilarityGolden.Tally verdicts = new SimilarityGolden.Tally(corpus + "/wlknn 권고 판정");

        for (JsonNode record : records) {
            if (!SimilarityGolden.isComparable(record)) {
                continue;
            }
            int parity = SimilarityGolden.oppositeParity(record.get("i").asInt());
            String sql = record.get("sql").asText();
            try {
                SimilarityResult knn = wlknn.judge(knnPools.get(parity), sql, TOP_K);
                knnNeighbors.record(ids(record.get("wlknn_neighbors")).equals(idsOf(knn)),
                        at(record) + " 기대 " + ids(record.get("wlknn_neighbors")) + " 실제 " + idsOf(knn));

                JsonNode expected = record.get("wlknn_verdict");
                String want = text(expected, "verdict3") + "/" + text(expected, "verdict")
                        + "/" + text(expected, "v1") + "/" + text(expected, "rule");
                String got = knn.verdict3() + "/" + knn.verdict() + "/"
                        + (knn.evidence() == null ? null : knn.evidence().v1()) + "/"
                        + (knn.evidence() == null ? null : knn.evidence().rule());
                verdicts.record(want.equals(got), at(record) + " 기대 " + want + " 실제 " + got);
            } catch (RuntimeException e) {
                String detail = at(record) + " " + e.getClass().getSimpleName() + ": " + e.getMessage();
                knnNeighbors.record(false, detail);
                verdicts.record(false, detail);
            }
        }
        // pool 이 통째로 색인되지 않았으면 위 둘은 판정이 아니라 문법 표면을 잰 것이다.
        assertThat(knnPools.get(0).size() + knnPools.get(1).size())
                .as("%s — pool 전량이 색인돼야 판정을 견줄 수 있다", corpus)
                .isEqualTo(SimilarityGolden.pool(records, 0).size() + SimilarityGolden.pool(records, 1).size());
        assertRatchet(knnNeighbors, TPC_FLOOR_PERCENT);
        assertRatchet(verdicts, TPC_FLOOR_PERCENT);
    }

    // ── 하네스 ────────────────────────────────────────────────────────

    private static List<Fingerprint> fingerprints(List<JsonNode> records) {
        List<Fingerprint> fingerprints = new ArrayList<>(records.size());
        for (JsonNode record : records) {
            Fingerprint fingerprint = null;
            if (SimilarityGolden.isComparable(record)) {
                try {
                    fingerprint = WlFingerprint.of(record.get("sql").asText(), POSTGRES);
                } catch (RuntimeException e) {
                    fingerprint = null;
                }
            }
            fingerprints.add(fingerprint);
        }
        return fingerprints;
    }

    private static void assertRatchet(SimilarityGolden.Tally tally, int floor) {
        System.out.println(tally.report());
        assertThat(tally.percent())
                .as("%s — 바닥값이 내려갔다. 회귀이거나, 바닥값을 올려야 한다", tally.label())
                .isGreaterThanOrEqualTo(floor);
    }

    /**
     * 눈금 지표를 <b>건수</b>로 잡는다.
     *
     * <p>이 지표들의 분모는 "이 파서가 읽은 것" 이라 <b>파서와 함께 자란다</b>. 비율로 잡으면
     * 문법을 넓힐 때마다 바닥값이 깨진다 — 새로 읽게 된 질의가 아직 상류와 같은 어휘로 서지
     * 않으면 맞은 건수는 늘고 비율은 내려간다. 그러면 래칫이 진전을 회귀로 신고한다.
     *
     * <p>건수는 그 일이 없고, 잡아야 하는 것("새로 열 개를 읽으면서 기존 다섯을 깨뜨렸다")은
     * 그대로 잡힌다.
     */
    private static void assertCountRatchet(SimilarityGolden.Tally tally, int floor) {
        System.out.println(tally.report());
        assertThat(tally.passed())
                .as("%s — 맞은 건수가 줄었다. 회귀이거나, 바닥값을 올려야 한다", tally.label())
                .isGreaterThanOrEqualTo(floor);
    }

    private static Map<String, Integer> roundOf(Map<String, Integer> histogram, int round) {
        String prefix = round + ":";
        Map<String, Integer> perRound = new LinkedHashMap<>();
        histogram.forEach((label, count) -> {
            if (label.startsWith(prefix)) {
                perRound.put(label, count);
            }
        });
        return perRound;
    }

    private static Map<String, Integer> intMap(JsonNode node) {
        Map<String, Integer> map = new LinkedHashMap<>();
        for (Iterator<String> names = node.fieldNames(); names.hasNext(); ) {
            String name = names.next();
            map.put(name, node.get(name).asInt());
        }
        return map;
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value == null || value.isNull() ? "null" : value.asText();
    }

    private static List<Long> ids(JsonNode neighbors) {
        List<Long> out = new ArrayList<>();
        neighbors.forEach(neighbor -> out.add(neighbor.get(0).asLong()));
        return out;
    }

    private static List<Long> idsOf(SimilarityResult result) {
        List<Long> out = new ArrayList<>();
        result.neighbors().forEach(neighbor -> out.add(neighbor.sqlId()));
        return out;
    }

    private static String at(JsonNode record) {
        return "#" + record.get("i").asInt();
    }

    /** 히스토그램 두 개의 첫 차이 — 전체를 찍으면 읽을 수 없다. */
    private static String firstDifference(Map<String, Integer> expected, Map<String, Integer> actual) {
        for (Map.Entry<String, Integer> entry : expected.entrySet()) {
            Integer mine = actual.get(entry.getKey());
            if (!entry.getValue().equals(mine)) {
                return "기대 " + entry.getKey() + "=" + entry.getValue() + " 실제 " + mine;
            }
        }
        for (Map.Entry<String, Integer> entry : actual.entrySet()) {
            if (!expected.containsKey(entry.getKey())) {
                return "정답지에 없는 라벨 " + entry.getKey() + "=" + entry.getValue();
            }
        }
        return "차이 없음(개수만 다름)";
    }
}
