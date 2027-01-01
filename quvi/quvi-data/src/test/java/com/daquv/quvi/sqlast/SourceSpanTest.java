package com.daquv.quvi.sqlast;

import com.daquv.quvi.sqlast.dialect.Dialect;
import com.daquv.quvi.sqlast.exp.Binary;
import com.daquv.quvi.sqlast.exp.Column;
import com.daquv.quvi.sqlast.exp.Func;
import com.daquv.quvi.sqlast.exp.If;
import com.daquv.quvi.sqlast.exp.Literal;
import com.daquv.quvi.sqlast.exp.Not;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: property — node 가 든 원문 구간이 <b>정말 그 node 의 원문</b>인가. 실전 분석 질의
 * 121 건에 대해 전수로 잰다.
 *
 * <p>이 성질이 재작성의 토대다. 구간이 한 글자라도 어긋나면 편집이 엉뚱한 자리를 자르는데,
 * 그 결과는 문법이 깨진 SQL 이거나 — 더 나쁘게 — <b>문법은 맞고 의미가 다른 SQL</b> 이다.
 * 그래서 "잘라 낸 원문을 다시 읽으면 같은 node 가 나온다" 로 확인한다.
 */
@DisplayName("원문 구간 — 잘라 내면 같은 node 가 나온다")
class SourceSpanTest {

    private static final Dialect POSTGRES = Dialect.of("postgres");

    @Test
    @DisplayName("모든 node 가 구간을 갖는다 — TPC 121 질의 전수")
    void everyNodeCarriesASpan() {
        List<String> without = new ArrayList<>();
        int nodes = 0;
        for (String sql : corpus()) {
            for (Expression node : SqlAst.parseOne(sql, POSTGRES).walk()) {
                nodes++;
                if (!node.hasSpan() && without.size() < 5) {
                    without.add(node.kind());
                }
            }
        }
        assertThat(nodes).isGreaterThan(10_000);
        assertThat(without).isEmpty();
    }

    @Test
    @DisplayName("잘라 낸 구간을 다시 읽으면 구조가 같다")
    void slicingASpanReproducesTheNode() {
        int checked = 0;
        List<String> mismatched = new ArrayList<>();

        for (String sql : corpus()) {
            for (Expression node : SqlAst.parseOne(sql, POSTGRES).walk()) {
                // 홀로 떼어 놓아도 식으로 읽히는 node 만 본다. 절(FROM·WHERE)이나 별칭 조각,
                // CASE 의 WHEN 가지({@code If})는 그 자체가 식이 아니라 이 방식으로 확인할 수 없다.
                if (node instanceof If
                        || !(node instanceof Column || node instanceof Literal
                        || node instanceof Func || node instanceof Binary)) {
                    continue;
                }
                checked++;
                Expression reparsed;
                try {
                    reparsed = SqlAst.parseOne(sql.substring(node.start(), node.end()), POSTGRES);
                } catch (RuntimeException e) {
                    if (mismatched.size() < 5) {
                        mismatched.add(node.kind() + " → " + e.getMessage());
                    }
                    continue;
                }
                // `a NOT LIKE b` 처럼 부정이 <b>중간에</b> 끼는 술어는 안쪽 node 와 감싸는
                // {@code Not} 이 같은 원문을 나눠 가질 수 없다 — 둘의 구간이 같다. 잘라 내면
                // 감싼 쪽이 나오는 것이 맞다.
                boolean negatedSameSpan = reparsed instanceof Not
                        && node.equals(reparsed.node("this"));
                if (!node.equals(reparsed) && !negatedSameSpan && mismatched.size() < 5) {
                    mismatched.add(node.kind() + " ≠ " + sql.substring(node.start(), node.end()));
                }
            }
        }

        assertThat(checked).as("검사한 node 수").isGreaterThan(3_000);
        assertThat(mismatched).isEmpty();
    }

    @Test
    @DisplayName("편집이 없으면 코퍼스 전체가 바이트 단위로 그대로다")
    void rewritingNothingChangesNothing() {
        for (String sql : corpus()) {
            assertThat(SqlRewrite.of(sql).apply()).isEqualTo(sql);
        }
    }

    private static List<String> corpus() {
        List<String> queries = new ArrayList<>();
        ObjectMapper mapper = new ObjectMapper();
        try (InputStream stream = SourceSpanTest.class.getClassLoader()
                .getResourceAsStream("sqlast/golden/tpc.postgres.jsonl")) {
            assertThat(stream).isNotNull();
            BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8));
            for (String line = reader.readLine(); line != null; line = reader.readLine()) {
                if (!line.isBlank()) {
                    JsonNode record = mapper.readTree(line);
                    queries.add(record.get("sql").asText());
                }
            }
        } catch (Exception e) {
            throw new IllegalStateException("코퍼스를 읽지 못했다", e);
        }
        return queries;
    }
}
