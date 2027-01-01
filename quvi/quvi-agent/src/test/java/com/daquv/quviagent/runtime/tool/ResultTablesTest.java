package com.daquv.quviagent.runtime.tool;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.mcp.McpToolSpec;

/**
 * boundary — 결과의 모양(답 하나의 {@code sqls[]}, page 하나)에서 표의 좌표와 머리를 읽고, 좌표가 없거나 읽을 수 없는 결과에는
 * 표를 만들지 않는다 — 어느 도구가 낸 결과든 같다. page 도구는 서버가 밝힌 입력·출력 schema 의 모양으로 찾는다.
 */
class ResultTablesTest {

    private static final String ANSWER = """
            {"workflowId":"wf-1","sessionId":"s-1","status":"COMPLETED","sqls":[
              {"index":0,"sql":"SELECT region, SUM(amount) AS sales FROM orders GROUP BY region",
               "queryBreakdown":{"group_by":[{"column":"region"}]},"accessRules":[{"table":"orders","type":"ROW"}],
               "columns":[{"name":"region","label":"Region"},{"name":"sales"}],"rowCount":2,"hasMore":false,
               "downloads":{"csv":"https://quvi.example/files/rows/t0","xlsx":"https://quvi.example/files/rows/t1"},
               "sample":[["North",120],["South",80]]},
              {"index":1,"error":{"code":"SQL_ERROR","message":"bad"}},
              {"index":2,"columns":[{"name":"month"}],"rowCount":1000,"hasMore":true,"sample":[["2026-01"]]}
            ]}""";

    @Test
    void anAnswerGivesOneTablePerItemFailuresIncludedAndNoRows() {
        List<Entry.ResultTable> tables = ResultTables.of(ANSWER);

        assertThat(tables).extracting(Entry.ResultTable::index).containsExactly(0, 1, 2);
        assertThat(tables.get(0).columns()).containsExactly("region", "sales");
        assertThat(tables.get(0).labels()).containsExactly("Region", null);
        assertThat(tables.get(0).sql()).isEqualTo("SELECT region, SUM(amount) AS sales FROM orders GROUP BY region");
        assertThat(tables.get(0).queryBreakdown()).containsKey("group_by");
        assertThat(tables.get(0).accessRules()).extracting(r -> r.get("table")).containsExactly("orders");
        assertThat(tables.get(0).downloads()).containsEntry("csv", "https://quvi.example/files/rows/t0")
                .containsEntry("xlsx", "https://quvi.example/files/rows/t1");
        assertThat(tables.get(2).downloads()).as("an item with more rows has no file links").isNull();
        assertThat(tables.get(1).failed()).isTrue();
        assertThat(tables.get(1).error()).isEqualTo("SQL_ERROR: bad");
        assertThat(tables.get(1).columns()).isEmpty();
        assertThat(tables.get(2).more()).isTrue();
        assertThat(tables.get(2).rowCount()).isEqualTo(1000);
        assertThat(tables.toString()).doesNotContain("North").doesNotContain("2026-01");
    }

    @Test
    void theCompactErrorLineOfQuviIsKeptAsWritten() {
        String answer = """
                {"workflowId":"wf-1","sqls":[{"index":0,"error":"guard_rule_refused: not allowed"}]}""";

        assertThat(ResultTables.of(answer)).singleElement()
                .satisfies(t -> assertThat(t.error()).isEqualTo("guard_rule_refused: not allowed"));
    }

    @Test
    void aPageReadIsTheSameCoordinate() {
        String page = """
                {"workflowId":"wf-1","index":2,"offset":100,"limit":100,"rowCount":1000,"hasMore":true,
                 "columns":[{"name":"month"}],"rows":[["2026-01"]]}""";

        assertThat(ResultTables.of(page))
                .singleElement().satisfies(t -> {
                    assertThat(t.index()).isEqualTo(2);
                    assertThat(t.columns()).containsExactly("month");
                    assertThat(t.more()).isTrue();
                });
    }

    @Test
    void thePageToolIsFoundByTheShapeItsServerDeclares_whateverItIsCalled() {
        Map<String, Object> takes = Map.of("properties", Map.of("workflowId", Map.of(), "index", Map.of(),
                "offset", Map.of()));
        Map<String, Object> returns = Map.of("properties", Map.of("workflowId", Map.of(), "index", Map.of(),
                "columns", Map.of(), "rows", Map.of(), "hasMore", Map.of()));
        McpToolSpec pages = new McpToolSpec("PeekRows", "", takes, null, true, returns, null);
        McpToolSpec answers = new McpToolSpec("LookUp", "", takes, null, true, Map.of(), null);

        assertThat(ResultTables.pageTool(List.of(answers, pages))).isEqualTo("PeekRows");
        assertThat(ResultTables.pageTool(List.of(answers))).isNull();
    }

    @Test
    void noCoordinateNoTable() {
        assertThat(ResultTables.of("{\"columns\":[{\"name\":\"a\"}],\"rows\":[[1]]}")).isEmpty();
        assertThat(ResultTables.of("{\"status\":\"WORKING\"}")).isEmpty();
        assertThat(ResultTables.of(ANSWER.substring(0, 120) + "\n[truncated: 9 of 99 characters omitted]"))
                .as("text the relay cut").isEmpty();
        assertThat(ResultTables.of(null)).isEmpty();
    }
}
