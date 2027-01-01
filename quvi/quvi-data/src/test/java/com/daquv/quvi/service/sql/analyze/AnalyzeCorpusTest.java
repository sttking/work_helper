package com.daquv.quvi.service.sql.analyze;

import com.daquv.quvi.sqlast.Expression;
import com.daquv.quvi.sqlast.SqlAst;
import com.daquv.quvi.sqlast.dialect.Dialect;
import com.daquv.quvi.sqlast.exp.And;
import com.daquv.quvi.sqlast.exp.Paren;
import com.daquv.quvi.sqlast.exp.Select;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: property — 실전 분석 질의 121건(TPC-H·TPC-DS) 전체에 걸린 정량 보증.
 *
 * <p>조각별 테스트는 우리가 <b>생각해 낸</b> 모양만 덮는다. 이식하며 실제로 어긋난 것들은
 * 하나같이 생각해 내지 못한 모양에서 나왔다 — 여러 줄에 걸쳐 쓴 조건, 밑줄 있는 집계 함수,
 * 한정자만 다른 쌍둥이 조건. 그래서 여기서는 개별 값을 단언하지 않고, <b>121건 전부에</b>
 * 성립해야 하는 성질만 건다.
 *
 * Rule: QB-C6, QB-C7, QB-I4, QB-I11
 */
@DisplayName("SQL 분석 — 코퍼스 전수 성질")
class AnalyzeCorpusTest {

    private static final List<String> CORPUS = corpus();

    private static List<String> corpus() {
        List<String> queries = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        try (InputStream stream =
                     AnalyzeCorpusTest.class.getResourceAsStream("/sqlast/tpc.sql");
             BufferedReader reader = new BufferedReader(
                     new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                int end = line.indexOf(';');
                if (end < 0) {
                    current.append(line).append('\n');
                    continue;
                }
                current.append(line, 0, end);
                if (!current.toString().isBlank()) {
                    queries.add(current.toString().strip());
                }
                current.setLength(0);
                current.append(line.substring(end + 1)).append('\n');
            }
        } catch (Exception e) {
            throw new IllegalStateException("코퍼스를 읽지 못했다", e);
        }
        if (!current.toString().isBlank()) {
            queries.add(current.toString().strip());
        }
        return List.copyOf(queries);
    }

    private static SqlAnalyzer.Analysis analyze(String sql) {
        return SqlAnalyzer.analyze(sql, "postgres", null, false);
    }

    @Test
    @DisplayName("코퍼스가 줄어들지 않았다 — 아래 성질들의 분모다")
    void corpusSize() {
        assertThat(CORPUS).hasSize(121);
    }

    @Test
    @DisplayName("121건 전부가 분석된다")
    void everyQueryAnalyzes() {
        List<String> failed = new ArrayList<>();
        for (String sql : CORPUS) {
            SqlAnalyzer.Analysis analysis = analyze(sql);
            if (!analysis.valid() || analysis.clauseBreakdown() == null) {
                failed.add(head(sql));
            }
        }

        assertThat(failed).isEmpty();
    }

    @Test
    @DisplayName("표시 문자열은 한 줄이다 — 표의 한 칸에 들어간다")
    void displayStringsAreSingleLine() {
        List<String> offenders = new ArrayList<>();
        for (String sql : CORPUS) {
            for (String text : displayStrings(analyze(sql))) {
                if (text.contains("\n") || text.contains("\r") || text.contains("\t")) {
                    offenders.add(head(sql) + " → " + text);
                }
            }
        }

        assertThat(offenders).isEmpty();
    }

    @Test
    @DisplayName("표시 문자열은 원문에서 잘라 온 것이다 — 되찍은 것이 하나도 없다")
    void displayStringsAreCutFromTheSource() {
        List<String> regenerated = new ArrayList<>();
        for (String sql : CORPUS) {
            String folded = fold(sql);
            for (String text : displayStrings(analyze(sql))) {
                // 리터럴은 따옴표를 벗겨 싣는다 — 그 껍질만 예외로 둔다.
                if (!folded.contains(text) && !folded.contains("'" + text + "'")) {
                    regenerated.add(head(sql) + " → " + text);
                }
            }
        }

        assertThat(regenerated).isEmpty();
    }

    @Test
    @DisplayName("집계 함수 이름은 원문에 그 철자로 적혀 있다")
    void aggregateNamesAreSpelledAsWritten() {
        List<String> invented = new ArrayList<>();
        for (String sql : CORPUS) {
            String upper = sql.toUpperCase(Locale.ROOT);
            for (Map<String, Object> metric : allMetrics(analyze(sql))) {
                // 윈도 함수 이름도 같은 규칙이다 — 이동합계인지 판정하는 자리라 철자가 지어지면 안 된다.
                for (Object func : new Object[]{metric.get("func"), windowOf(metric).get("func")}) {
                    if (func != null && !upper.contains(String.valueOf(func))) {
                        // STDDEV_SAMP 를 STDDEVSAMP 로 되찍으면 집계 시그니처가 달라진다.
                        invented.add(head(sql) + " → " + func);
                    }
                }
            }
        }

        assertThat(invented).isEmpty();
    }

    @Test
    @DisplayName("deep 은 최외곽을 덮는다 — 게이트가 최외곽 신호를 잃지 않는다")
    void deepCoversTheOutermost() {
        List<String> lost = new ArrayList<>();
        for (String sql : CORPUS) {
            Map<String, Object> breakdown = analyze(sql).clauseBreakdown();
            Set<String> deep = new LinkedHashSet<>();
            for (Map<String, Object> metric : metricsOf(deepOf(breakdown))) {
                deep.add(String.valueOf(metric.get("name")).toLowerCase(Locale.ROOT));
            }
            for (Map<String, Object> metric : metricsOf(breakdown)) {
                if (!Boolean.TRUE.equals(metric.get("aggregated"))) {
                    continue;
                }
                String name = String.valueOf(metric.get("name")).toLowerCase(Locale.ROOT);
                if (!deep.contains(name)) {
                    lost.add(head(sql) + " → " + name);
                }
            }
        }

        assertThat(lost).isEmpty();
    }

    /**
     * 화면이 뜻을 왜곡하던 다섯 가지는 다섯 개의 버그가 아니라 <b>하나의 형태</b>였다 — 분해 어휘로 표현 못하는
     * 것을 만나면 출력에서 없앤다. 인스턴스를 고치는 것으로는 여섯 번째를 못 막으므로, 여기서
     * 형태 자체를 거부한다: <b>질의의 모든 술어 리프는 출력에서 정확히 하나의 자리를 갖는다</b>
     * (조건 목록 · 부분 조건 · 원문 조각). 양변이 같은 AST 에서 나오므로 정답 데이터가 필요 없다.
     */
    @Test
    @DisplayName("술어는 조용히 사라지지 않는다 — 121건의 모든 조건이 자리를 하나씩 갖는다")
    void everyPredicateKeepsAPlace() {
        List<String> lost = new ArrayList<>();
        for (String sql : CORPUS) {
            Map<String, Object> breakdown = analyze(sql).clauseBreakdown();
            Object counted = coverageOf(breakdown).get("predicates");
            int accounted = counted instanceof Integer number ? number : -1;
            int total = predicateLeaves(SqlAst.parseOne(sql, Dialect.of("postgres")));
            if (accounted != total) {
                lost.add(head(sql) + " → " + accounted + "/" + total);
            }
        }

        assertThat(lost).isEmpty();
    }

    /** 회계의 분모 — 분해와 <b>따로</b> 센다. 같은 코드를 부르면 서로를 확인하지 못한다. */
    private static int predicateLeaves(Expression parsed) {
        int leaves = 0;
        for (Select select : parsed.findAll(Select.class)) {
            for (String clause : List.of("where", "prewhere", "having", "qualify")) {
                Expression wrapper = select.node(clause);
                leaves += splitConjunction(wrapper == null ? null : wrapper.node("this"));
            }
        }
        return leaves;
    }

    private static int splitConjunction(Expression node) {
        if (node == null) {
            return 0;
        }
        if (node instanceof Paren) {
            return splitConjunction(node.node("this"));
        }
        if (node instanceof And) {
            return splitConjunction(node.node("this")) + splitConjunction(node.node("expression"));
        }
        return 1;
    }

    @Test
    @DisplayName("두 번 분석하면 같은 것이 나온다 — 게이트 판정이 실행마다 흔들리지 않는다")
    void analysisIsDeterministic() {
        for (String sql : CORPUS) {
            assertThat(SqlAnalyzer.toWire(analyze(sql)))
                    .as(head(sql))
                    .isEqualTo(SqlAnalyzer.toWire(analyze(sql)));
        }
    }

    // -- 재료 꺼내기 ------------------------------------------------------

    @SuppressWarnings("unchecked")
    private static Map<String, Object> deepOf(Map<String, Object> breakdown) {
        Object deep = breakdown == null ? null : breakdown.get("deep");
        return deep instanceof Map ? (Map<String, Object>) deep : Map.of();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> coverageOf(Map<String, Object> breakdown) {
        Object coverage = breakdown == null ? null : breakdown.get("coverage");
        return coverage instanceof Map ? (Map<String, Object>) coverage : Map.of();
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> bucket(Map<String, Object> breakdown, String name) {
        Object value = breakdown == null ? null : breakdown.get(name);
        return value instanceof List ? (List<Map<String, Object>>) value : List.of();
    }

    private static List<Map<String, Object>> metricsOf(Map<String, Object> breakdown) {
        return bucket(breakdown, "metrics");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> windowOf(Map<String, Object> metric) {
        Object window = metric.get("window");
        return window instanceof Map ? (Map<String, Object>) window : Map.of();
    }

    private static List<Map<String, Object>> allMetrics(SqlAnalyzer.Analysis analysis) {
        List<Map<String, Object>> metrics = new ArrayList<>(metricsOf(analysis.clauseBreakdown()));
        metrics.addAll(metricsOf(deepOf(analysis.clauseBreakdown())));
        return metrics;
    }

    /**
     * 표시 문자열을 담는 스코프 전부 — 최외곽 · deep · 집합 연산 갈래. 갈래와 부분 조건도 사용자가
     * 읽는 자리라 같은 성질이 걸린다.
     */
    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> displayScopes(Map<String, Object> breakdown) {
        List<Map<String, Object>> scopes = new ArrayList<>();
        scopes.add(breakdown == null ? Map.of() : breakdown);
        scopes.add(deepOf(breakdown));
        Object setOperation = breakdown == null ? null : breakdown.get("set_operation");
        if (setOperation instanceof Map<?, ?> node && node.get("branches") instanceof List<?> branches) {
            for (Object branch : branches) {
                if (branch instanceof Map) {
                    scopes.add((Map<String, Object>) branch);
                }
            }
        }
        return scopes;
    }

    /** 원문에서 잘라 오기로 한 자리 전부 — 조건 조각 · 값 · 별칭 없는 지표 이름 · 정렬 조각. */
    private static List<String> displayStrings(SqlAnalyzer.Analysis analysis) {
        Map<String, Object> breakdown = analysis.clauseBreakdown();
        List<String> texts = new ArrayList<>();
        for (Map<String, Object> scope : displayScopes(breakdown)) {
            for (String name : List.of("metrics", "filters", "scoped_filters", "group_by", "order_by")) {
                for (Map<String, Object> entry : bucket(scope, name)) {
                    add(texts, entry.get("raw_sql"));
                    if ("metrics".equals(name)) {
                        add(texts, entry.get("name"));
                        // 프레임도 원문에서 잘라 온 표시 문자열이다 — 안 걸면 보장이 비어 있다.
                        add(texts, windowOf(entry).get("frame"));
                    }
                    Object literals = entry.get("literals");
                    if (literals instanceof List<?> values) {
                        values.forEach(value -> add(texts, value));
                    }
                }
            }
        }
        return texts;
    }

    private static void add(List<String> texts, Object value) {
        // `*` 는 우리가 붙인 표시이지 잘라 온 조각이 아니다.
        if (value instanceof String text && !text.isBlank() && !"*".equals(text)) {
            texts.add(text);
        }
    }

    private static String fold(String sql) {
        return sql.replaceAll("\\s+", " ");
    }

    private static String head(String sql) {
        String folded = fold(sql);
        return folded.length() <= 60 ? folded : folded.substring(0, 60);
    }
}
