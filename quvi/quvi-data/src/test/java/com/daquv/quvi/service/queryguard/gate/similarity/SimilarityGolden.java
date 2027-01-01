package com.daquv.quvi.service.queryguard.gate.similarity;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * diff harness 의 정답지 — 종전 engine 구현이 같은 코퍼스에서 낸 값.
 *
 * <p><b>다시 만들 수 없다.</b> 이 값을 낸 것은 engine 의 파이썬 구현이고 engine 은 삭제됐다
 * (되살릴 version 이 없다 — sqlast 쪽 골든과 달리 상류가 PyPI 에 있지 않았다). 그래서 이 파일은
 * 오라클이 아니라 <b>동결된 기록</b>이다: 값이 어긋나면 골든을 고치는 것이 아니라
 * <b>이식본이 틀린 것</b>이고, 정말로 동작을 바꿀 작정이면 골든을 손으로 고치고 왜 그런지를
 * 남긴다.
 *
 * <p>행에 남아 있는 {@code wlgraph_*} 열은 아무도 읽지 않는다 — 그 백엔드는 은퇴했다. 지우지 않는
 * 것은 이 파일이 오라클이 아니라 동결된 기록이어서다(값을 손대면 기록이 아니게 된다).
 *
 * <p><b>판정용 pool 규약</b>(정답지를 만든 쪽과 같아야 한다): 코퍼스 인덱스가 곧 {@code sqlId} 이고,
 * 인덱스가 3 의 배수인 항목이 느린 계급이다. <b>짝수 인덱스는 홀수 pool 로, 홀수 인덱스는 짝수
 * pool 로</b> 판정한다 — 질의가 자기 pool 안에 있으면 코사인 1.0 인 자기 자신이 언제나 최근접이라
 * 판정이 계급 배정만 따라가고, 질의마다 자기만 빼서 pool 을 다시 세우면 색인을 n 번 세우게 된다.
 */
public final class SimilarityGolden {

    private SimilarityGolden() {
    }

    /** 실전 분석 질의(TPC-H·TPC-DS). 고객 SQL 의 분포에 가장 가까워 이쪽이 주 지표다. */
    public static final String TPC = "similarity/golden/tpc.jsonl";

    /** 상류가 문법을 훑으려고 일부러 쓴 코퍼스. 라벨 알파벳과 특징 추출의 표면을 넓게 밟는다. */
    public static final String IDENTITY = "similarity/golden/identity.jsonl";

    /** 질의 하나가 자기 pool 안에 있으면 안 되는 이유는 클래스doc 에. */
    public static int oppositeParity(int index) {
        return 1 - index % 2;
    }

    /** 이 인덱스가 느린 계급인가. */
    public static boolean isSlow(int index) {
        return index % 3 == 0;
    }

    public static List<JsonNode> load(String resource) {
        List<JsonNode> records = new ArrayList<>();
        ObjectMapper mapper = new ObjectMapper();
        try (InputStream stream = SimilarityGolden.class.getClassLoader().getResourceAsStream(resource)) {
            if (stream == null) {
                throw new IllegalStateException("골든 파일이 없다: " + resource);
            }
            BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8));
            for (String line = reader.readLine(); line != null; line = reader.readLine()) {
                if (!line.isBlank()) {
                    records.add(mapper.readTree(line));
                }
            }
        } catch (Exception e) {
            throw new IllegalStateException("골든 파일을 읽지 못했다: " + resource, e);
        }
        return records;
    }

    /** 종전 구현이 읽은 것만 대조 대상이다 — 저쪽이 못 읽은 입력에는 정답이 없다. */
    public static boolean isComparable(JsonNode record) {
        return !record.has("analyze_error");
    }

    /** 그 홀짝의 pool — 질의는 <b>반대쪽</b> pool 로 판정한다(클래스doc 의 규약). */
    public static List<SafePoolEntry> pool(List<JsonNode> records, int parity) {
        List<SafePoolEntry> pool = new ArrayList<>();
        for (JsonNode record : records) {
            int index = record.get("i").asInt();
            if (index % 2 != parity || !isComparable(record)) {
                continue;
            }
            pool.add(new SafePoolEntry(index, record.get("sql").asText(), null, isSlow(index)));
        }
        return pool;
    }

    /** 통과율 집계 — 무엇이 몇 건 중 몇 건 맞았고, 처음 몇 건이 어떻게 틀렸나. */
    public static final class Tally {

        private final String label;
        private int total;
        private int passed;
        private final List<String> failures = new ArrayList<>();

        public Tally(String label) {
            this.label = label;
        }

        public void record(boolean ok, String detail) {
            total++;
            if (ok) {
                passed++;
            } else if (failures.size() < 5) {
                failures.add(detail);
            }
        }

        public int percent() {
            return total == 0 ? 0 : passed * 100 / total;
        }

        /** 맞은 건수. 분모가 파서와 함께 자라는 지표는 이쪽으로 래칫한다. */
        public int passed() {
            return passed;
        }

        public String report() {
            StringBuilder text = new StringBuilder(
                    String.format("[similarity] %s: %d/%d (%d%%)", label, passed, total, percent()));
            for (String failure : failures) {
                text.append("\n  ").append(failure);
            }
            return text.toString();
        }

        public String label() {
            return label;
        }
    }
}
