package com.daquv.quvi.service.queryguard.gate.similarity.fingerprint;

import com.daquv.quvi.sqlast.Expression;
import com.daquv.quvi.sqlast.SqlAst;
import com.daquv.quvi.sqlast.dialect.Dialect;
import com.daquv.quvi.sqlast.exp.Identifier;
import com.daquv.quvi.sqlast.exp.Literal;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 질의의 AST 그래프 위 Weisfeiler–Lehman 커널 — 판정이 실제로 보는 표현.
 *
 * <p>이 표현이 지키는 성질:
 * <ul>
 *   <li><b>라운드 0 라벨 규칙.</b> 리터럴의 <i>값</i>은 버리고 갈래만 남긴다({@code WHERE id = 7}
 *       ≡ {@code WHERE id = 42} — 값 축은 텍스트가 아니라 분포·건수 신호의 몫이고, 값을 남기면
 *       pool 이 쓸모없어진다). 식별자의 <i>이름</i>은 남긴다(어느 테이블·컬럼을 건드리는지가
 *       일차 비용 동인이다).</li>
 *   <li><b>학습이 없다.</b> 각 항목의 지문은 그 항목 하나에만 달렸다 — pool 을 집합으로 보고
 *       유도하는 것이 없으므로 pool 을 갈아도 점수 눈금이 움직이지 않는다.</li>
 *   <li><b>무향 WL.</b> 한 node 의 정련이 부모와 자식을 함께 접으므로, k 라운드 뒤의 라벨은
 *       그 node 의 부분트리가 아니라 <b>k-홉 이웃</b>을 담는다.</li>
 *   <li><b>라운드 태그 히스토그램.</b> 라벨이 자기 라운드를 달고 있어 라운드끼리 한 자루에
 *       섞이지 않는다.</li>
 * </ul>
 *
 * <p>⛔ <b>여기에 특징을 쌓지 말 것.</b> 분포 신호·학습·임베딩과 판정/임계 로직은 밖에 산다.
 */
public final class WlFingerprint {

    private WlFingerprint() {
    }

    /**
     * WL 반복 횟수. k 라운드 뒤 라벨은 k-홉 이웃을 담는다. 연구 모델의 k_hop = 3 을 따른다 —
     * 표현을 움직이는 주 초매개변수다.
     */
    public static final int NUM_ITERATIONS = 3;

    /** 라벨 해시 폭(바이트). */
    private static final int DIGEST_BYTES = 8;

    private static final ThreadLocal<MessageDigest> SHA256 = ThreadLocal.withInitial(() -> {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 이 없는 JRE", e);
        }
    });

    private static final char[] HEX = "0123456789abcdef".toCharArray();

    /**
     * ⚠️ <b>고른 방언이 눈금이다.</b> 같은 SQL 도 방언이 다르면 파스 트리가 달라져 지문이 달라지므로,
     * 서로 비교할 두 SQL 은 <b>같은 방언으로</b> 읽어야 한다 — 그 SQL 이 도는 DB Source 의 방언이다.
     * 고정 방언 하나로 읽으면 백틱·대괄호 인용·방언 이스케이프를 못 읽어 그 DB Source 의 질의가 전부
     * fail-closed 로 막히거나, MySQL 의 {@code "..."} 문자열처럼 조용히 다른 트리가 된다.
     *
     * @throws SqlNotFingerprintableException 읽을 수 없는 SQL — 판정 입력이 만들어지지 않는다
     */
    public static Expression parse(String sql, Dialect dialect) {
        try {
            return SqlAst.parseOne(sql, dialect);
        } catch (RuntimeException e) {
            throw new SqlNotFingerprintableException("지문을 뜰 수 없다: " + e.getMessage(), e);
        }
    }

    public static Fingerprint of(String sql, Dialect dialect) {
        return of(parse(sql, dialect));
    }

    public static Fingerprint of(Expression tree) {
        return Fingerprint.of(histogram(tree));
    }

    /**
     * 라벨을 <b>글자 그대로</b> 든 히스토그램. 진단과 대조용이고, 판정 경로는 {@link #of} 가 키로 줄여
     * 든 {@link Fingerprint} 를 쓴다.
     */
    public static Map<String, Integer> histogram(Expression tree) {
        Graph graph = graph(tree);
        Map<String, Integer> histogram = new LinkedHashMap<>();
        for (String label : graph.labels) {
            histogram.merge("0:" + label, 1, Integer::sum);
        }
        String[] current = graph.labels.toArray(new String[0]);
        for (int round = 1; round <= NUM_ITERATIONS; round++) {
            String[] rolled = new String[current.length];
            for (int at = 0; at < current.length; at++) {
                rolled[at] = note(current[at] + "|" + neighborhood(current, graph.adjacency.get(at)));
            }
            for (String label : rolled) {
                histogram.merge(round + ":" + label, 1, Integer::sum);
            }
            current = rolled;
        }
        return histogram;
    }

    /** 라벨 하나 → 64비트 키. {@link Fingerprint} 가 히스토그램을 키 배열로 줄일 때 쓴다. */
    static long key(String label) {
        byte[] hash = SHA256.get().digest(label.getBytes(StandardCharsets.UTF_8));
        long key = 0;
        for (int at = 0; at < Long.BYTES; at++) {
            key = (key << 8) | (hash[at] & 0xffL);
        }
        return key;
    }

    private static String neighborhood(String[] current, int[] neighbors) {
        String[] labels = new String[neighbors.length];
        for (int at = 0; at < neighbors.length; at++) {
            labels[at] = current[neighbors[at]];
        }
        Arrays.sort(labels, WlFingerprint::byCodePoint);
        return String.join(",", labels);
    }

    /**
     * <b>SHA-256 결과의 앞 8바이트만 쓴다.</b> 코사인은 라벨의 이름을 보지 않고 두 지문의 키가 맞는지만
     * 보므로, 어떤 결정적 해시를 써도 "같은 입력끼리만 같은 라벨" 이라는 성질이 보존된다 — 즉
     * 라벨 집합이 1:1 대응이면 점수는 그대로다.
     *
     * <p>⛔ 상류가 쓰는 값을 <b>흉내 내려 하지 말 것</b>. BLAKE2 는 출력 길이가 파라미터 블록에
     * 들어가 초기 벡터를 바꾸므로, {@code note_size=8} 은 512비트 출력의 앞 8바이트가
     * <b>아니다</b>. 잘라 쓰면 값이 다른데 다른 줄 모른 채 넘어간다.
     */
    private static String note(String text) {
        byte[] hash = SHA256.get().digest(text.getBytes(StandardCharsets.UTF_8));
        char[] hex = new char[DIGEST_BYTES * 2];
        for (int at = 0; at < DIGEST_BYTES; at++) {
            hex[at * 2] = HEX[(hash[at] >> 4) & 0xf];
            hex[at * 2 + 1] = HEX[hash[at] & 0xf];
        }
        return new String(hex);
    }

    /**
     * 코드 포인트 순 비교. 자바의 자연 순서는 UTF-16 코드 단위 순이라 보조 평면 문자를 담은 인용
     * 식별자에서 갈리는데, 갈리면 이웃 목록의 순서가 달라져 <b>라벨이 조용히 달라진다</b>.
     */
    private static int byCodePoint(String left, String right) {
        int at = 0;
        int other = 0;
        while (at < left.length() && other < right.length()) {
            int a = left.codePointAt(at);
            int b = right.codePointAt(other);
            if (a != b) {
                return Integer.compare(a, b);
            }
            at += Character.charCount(a);
            other += Character.charCount(b);
        }
        return Integer.compare(left.length() - at, right.length() - other);
    }

    // ── 그래프 ────────────────────────────────────────────────────────

    /** {@code labels[i]} 가 node i 의 이름, {@code adjacency.get(i)} 가 그 이웃(무향). */
    private record Graph(List<String> labels, List<int[]> adjacency) {
    }

    private static Graph graph(Expression tree) {
        List<String> labels = new ArrayList<>();
        List<List<Integer>> adjacency = new ArrayList<>();
        walk(tree, -1, labels, adjacency);
        List<int[]> packed = new ArrayList<>(adjacency.size());
        for (List<Integer> neighbors : adjacency) {
            int[] row = new int[neighbors.size()];
            for (int at = 0; at < row.length; at++) {
                row[at] = neighbors.get(at);
            }
            packed.add(row);
        }
        return new Graph(labels, packed);
    }

    private static void walk(Expression node, int parent, List<String> labels, List<List<Integer>> adjacency) {
        int at = labels.size();
        labels.add(label(node));
        adjacency.add(new ArrayList<>());
        if (parent >= 0) {
            adjacency.get(parent).add(at);
            adjacency.get(at).add(parent);
        }
        for (Expression child : node.children()) {
            walk(child, at, labels, adjacency);
        }
    }

    /** 라운드 0 라벨 — "이 node 가 무엇인가". 규칙은 클래스doc 에. */
    private static String label(Expression node) {
        if (node instanceof Literal literal) {
            return LabelAlphabet.labelFor("Literal") + (literal.isString() ? ":str" : ":num");
        }
        if (node instanceof Identifier identifier) {
            String name = identifier.name();
            return LabelAlphabet.labelFor("Identifier") + ":"
                    + (name == null ? "" : name.toLowerCase(Locale.ROOT));
        }
        return LabelAlphabet.labelFor(node.kind());
    }
}
