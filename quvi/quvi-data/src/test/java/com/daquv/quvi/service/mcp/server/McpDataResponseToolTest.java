package com.daquv.quvi.service.mcp.server;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.daquv.quvi.dto.dbbrowse.SqlQueryResultDto;
import com.daquv.quvi.dto.dbbrowse.TablePreviewDto;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.dbbrowse.AgentSqlService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — {@code MakeDataResponse} 의 숫자는 그 사람이 받은 결과의 <b>전 행</b>에서 quvi-data 가 채운 것이고, 못 채우면
 * 문장이 아니라 거절이다. SQL 표는 {@code ExecuteSql} 이 그 사람에게 서는 자리에서만 받는다.
 *
 * <p>표를 읽다 실패하면 거절(4xx·인자 오류)은 그 문장을, 그 밖은 원문 대신 일반 문장과 오류 ID 를 낸다.
 *
 * <p>모델이 읽는 {@code content} 와 card 가 읽는 {@code structuredContent} 는 다르다 — 모델에게 하는 말은 card 에 가지 않는다.
 *
 * <p>Every card it produces passes the output schema the surface lists for the tool.
 *
 * Rule: MSF-DC2, MSF-DC3, MSF-DC4, SS-I9
 */
class McpDataResponseToolTest {

    private static final String USER = "u1";
    private static final String WF = "wf-1";
    private static final int ROWS = 30;
    private static final int CEILING = 1000;

    private AgentSqlService agentSql;
    private DbSourceService dbConnections;
    private McpDataResponseTool tool;

    @BeforeEach
    void setUp() {
        agentSql = mock(AgentSqlService.class);
        dbConnections = mock(DbSourceService.class);
        tool = new McpDataResponseTool(agentSql, dbConnections, JsonMappers.DEFAULT, CEILING);
    }

    /** 1,000.50 … 30,000.50 — 표본(20행)만 더하면 210,010, 전 행이면 465,015 다. */
    private void itemOf(int count) {
        List<Object[]> data = new ArrayList<>();
        for (int i = 1; i <= count; i++) {
            data.add(new Object[]{"branch-" + i, new BigDecimal(i * 1000 + ".50")});
        }
        when(dbConnections.defaultDbSourceForTurn(USER)).thenReturn(Optional.of(DbSource.builder().id(1L).build()));
        when(agentSql.read(sqlIs(ITEM_SQL), eq(0), anyInt(), eq(true)))
                .thenReturn(new AgentSqlService.Result(new SqlQueryResultDto(
                        List.of(new TablePreviewDto.PreviewColumn("branch", "VARCHAR", false, null, null, null, null),
                                new TablePreviewDto.PreviewColumn("amount", "DECIMAL", true, null, null, null, null)),
                        data, false, false, null, null, null), null));
    }

    private JsonNode call(String template, Object... tables) {
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("template", template);
        args.put("tables", List.of(tables));
        return conforming(tool.call(USER, args, SQL_OK));
    }

    // The card's structured content passes the outputSchema the surface lists — a client validating it accepts every card.
    private static JsonNode conforming(JsonNode result) {
        if (result.has("structuredContent")) {
            JsonNode schema = McpDataToolMetadata.outputSchema(McpDataResponseTool.TOOL);
            assertThat(JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012).getSchema(schema)
                    .validate(result.get("structuredContent"))).as(result.get("structuredContent").toString()).isEmpty();
        }
        return result;
    }

    private static final String ITEM_SQL = "SELECT branch, amount FROM branches";

    private static Map<String, Object> item() {
        return Map.of("sql", ITEM_SQL);
    }

    @Test
    void numbersComeFromEveryRowOfTheItem() {
        itemOf(ROWS);

        JsonNode result = call("합계는 {table1['amount'].sum():,.2f}원, {len(table1)}개 지점입니다.", item());

        assertThat(result.path("isError").asBoolean()).isFalse();
        assertThat(result.path("structuredContent").path("text").asText())
                .isEqualTo("합계는 465,015.00원, 30개 지점입니다.");
        assertThat(result.path("structuredContent").path("tables").get(0).path("rowCount").asInt()).isEqualTo(ROWS);
    }

    @Test
    void eachFilledValueCarriesTheExpressionThatMadeIt() {
        itemOf(3);

        JsonNode parts = call("{table1['amount'].sum():,.0f}원", item()).path("structuredContent").path("parts");

        assertThat(parts.get(0).path("text").asText()).isEqualTo("6,002");
        assertThat(parts.get(0).path("expression").asText()).isEqualTo("table1['amount'].sum()");
        assertThat(parts.get(1).has("expression")).isFalse();
    }

    @Test
    void theModelsNoticeStaysInTheContentAndTheCardGetsOnlyItsOwnFields() throws Exception {
        itemOf(3);

        JsonNode result = call("{table1['amount'].sum():,.0f}원", item());
        JsonNode content = JsonMappers.DEFAULT.readTree(result.path("content").get(0).path("text").asText());

        assertThat(content.has("notice")).isTrue();
        assertThat(result.path("structuredContent").fieldNames()).toIterable()
                .containsExactly("text", "parts", "tables");
    }

    private JsonNode errorBody(JsonNode result) throws Exception {
        return JsonMappers.DEFAULT.readTree(result.path("content").get(0).path("text").asText());
    }

    @Test
    void aHoleThatCannotBeFilledRefusesTheWholeSentenceAndReportsItLikeALinter() throws Exception {
        itemOf(3);

        JsonNode result = call("{len(table1)}건, 합계 {table1['amout'].sum()}", item());
        JsonNode body = errorBody(result);

        assertThat(result.path("isError").asBoolean()).isTrue();
        assertThat(result.has("structuredContent")).isFalse();
        assertThat(body.path("error").asText()).isEqualTo("TEMPLATE_NOT_FILLED");
        assertThat(body.path("holes").asInt()).isEqualTo(2);
        JsonNode problem = body.path("problems").get(0);
        assertThat(problem.path("hole").asInt()).isEqualTo(2);
        assertThat(problem.path("expression").asText()).isEqualTo("table1['amout'].sum()");
        assertThat(problem.path("rule").asText()).isEqualTo("UNKNOWN_COLUMN");
        assertThat(problem.path("example").asText()).isEqualTo("{table1['amount'].sum()}");
        assertThat(body.path("tables").get(0).path("columns")).extracting(JsonNode::asText)
                .containsExactly("branch", "amount");
    }

    @Test
    void everyFailingHoleIsListedNotOnlyTheFirst() throws Exception {
        itemOf(3);

        JsonNode body = errorBody(call("{table1['nope'].sum()} {table1[table1['amount'] > 1]['amount'].sum()}",
                item()));

        assertThat(body.path("problems")).extracting(p -> p.path("rule").asText())
                .containsExactly("UNKNOWN_COLUMN", "FRAME_OPERATION");
    }

    /** Purpose: incident — 2026-11-02, 지원하지 않는 식을 인자만 바꿔 가며 3번 넘게 되풀이했다. */
    @Test
    void afterThreeFailuresOnTheSameTableTheErrorTellsTheModelToStop() throws Exception {
        itemOf(3);

        assertThat(errorBody(call("{table1['a1'].sum()}", item())).has("giveUp")).isFalse();
        assertThat(errorBody(call("{table1['a2'].sum()}", item())).has("giveUp")).isFalse();
        JsonNode third = errorBody(call("{table1['a3'].sum()}", item()));

        assertThat(third.path("giveUp").asText()).contains("Stop calling MakeDataResponse")
                .contains("not state figures").doesNotContain("copy every figure");
    }

    @Test
    void theAnswerFirstChoiceLetsTheModelAnswerFromItsRowsAndSaysSo() throws Exception {
        itemOf(3);
        JsonNode third = null;
        for (int i = 0; i < 3; i++) {
            third = errorBody(tool.call(USER, Map.of("template", "{table1['x" + i + "'].sum()}",
                    "tables", List.of(item())), SQL_OK, true));
        }

        assertThat(third.path("giveUp").asText()).contains("copy every figure exactly")
                .contains("not computed by this server");
    }

    @Test
    void aSuccessClearsTheCount() throws Exception {
        itemOf(3);
        call("{table1['x'].sum()}", item());
        call("{table1['x'].sum()}", item());
        call("{len(table1)}", item());

        assertThat(errorBody(call("{table1['x'].sum()}", item())).has("giveUp")).isFalse();
    }

    @Test
    void theExitDoesNotBlockALaterSuccessAndTheCountStartsOver() throws Exception {
        itemOf(3);
        for (int i = 0; i < 3; i++) {
            call("{table1['x" + i + "'].sum()}", item());
        }

        JsonNode filled = call("{len(table1)}건", item());
        JsonNode next = errorBody(call("{table1['again'].sum()}", item()));

        assertThat(filled.path("isError").asBoolean()).isFalse();
        assertThat(next.has("giveUp")).isFalse();
    }

    // ── SQL 표: 허용된 자리에서만 읽고, 실패는 문장이 아니라 SQL 별로 센다 ───────────────────────────────

    private static final McpDataResponseTool.SqlAccess SQL_OK = new McpDataResponseTool.SqlAccess(true, null);

    private void sqlReturns(String sql) {
        when(dbConnections.defaultDbSourceForTurn(USER)).thenReturn(Optional.of(DbSource.builder().id(1L).build()));
        when(agentSql.read(sqlIs(sql), eq(0), anyInt(), eq(true)))
                .thenReturn(new AgentSqlService.Result(new SqlQueryResultDto(
                        List.of(new TablePreviewDto.PreviewColumn("amount", "DECIMAL", true, null, null, null, null)),
                        List.of(new Object[]{new BigDecimal("1.50")}, new Object[]{new BigDecimal("2.50")}),
                        false, false, null, null, null), null));
    }

    private static AgentSqlService.Statement sqlIs(String sql) {
        return argThat(s -> s != null && USER.equals(s.userId()) && sql.equals(s.sql()));
    }

    private JsonNode callSql(String template, String sql) {
        return tool.call(USER, Map.of("template", template, "tables", List.of(Map.of("sql", sql))), SQL_OK);
    }

    @Test
    void aSelectIsFilledFromAllItsRowsWhereExecuteSqlStands() {
        sqlReturns("SELECT amount FROM t");

        JsonNode result = callSql("합계 {table1['amount'].sum():.2f}", "SELECT amount FROM t");

        assertThat(result.path("isError").asBoolean()).isFalse();
        assertThat(result.path("structuredContent").path("text").asText()).isEqualTo("합계 4.00");
    }

    @Test
    void aSelectThatAccessRulesNarrowedCarriesTheNoticeBesideTheSentence() {
        when(dbConnections.defaultDbSourceForTurn(USER)).thenReturn(Optional.of(DbSource.builder().id(1L).build()));
        when(agentSql.read(sqlIs("SELECT amount FROM t"), eq(0), anyInt(), eq(true)))
                .thenReturn(new AgentSqlService.Result(new SqlQueryResultDto(
                        List.of(new TablePreviewDto.PreviewColumn("amount", "DECIMAL", true, null, null, null, null)),
                        Collections.singletonList(new Object[]{new BigDecimal("1.50")}), false, true,
                        List.of("※ 이 결과는 조회 권한 범위 안에서 계산됐습니다."), null, null), null));

        JsonNode result = callSql("합계 {table1['amount'].sum():.2f}", "SELECT amount FROM t");

        assertThat(result.path("structuredContent").path("notices").path("access"))
                .extracting(JsonNode::asText).containsExactly("※ 이 결과는 조회 권한 범위 안에서 계산됐습니다.");
        assertThat(result.path("structuredContent").path("text").asText()).doesNotContain("※");
        assertThat(result.path("structuredContent").has("notice")).isFalse();
    }

    @Test
    void aSelectNoRuleTouchedHasNoNoticeSlot() {
        sqlReturns("SELECT amount FROM t");

        JsonNode result = callSql("합계 {table1['amount'].sum():.2f}", "SELECT amount FROM t");

        assertThat(result.path("structuredContent").has("notices")).isFalse();
    }

    @Test
    void failuresOnASelectAreCountedPerStatement() throws Exception {
        sqlReturns("SELECT amount FROM a");
        sqlReturns("SELECT amount FROM b");
        callSql("{table1['x'].sum()}", "SELECT amount FROM a");
        callSql("{table1['x'].sum()}", "SELECT amount FROM a");
        callSql("{table1['x'].sum()}", "SELECT amount FROM b");

        JsonNode other = errorBody(callSql("{table1['y'].sum()}", "SELECT amount FROM b"));
        JsonNode third = errorBody(callSql("{table1['y'].sum()}", "SELECT amount FROM a"));

        assertThat(other.has("giveUp")).isFalse();
        assertThat(third.has("giveUp")).isTrue();
    }

    // ── SQL 표: 그 session 에서 행을 읽은 문장만 — 숫자를 손으로 적은 SELECT 가 확인된 값으로 보이지 않는다 ─────────

    private JsonNode callSqlAfter(String sql, String... ran) {
        return tool.call(USER, Map.of("template", "합계 {table1['amount'].sum():.2f}", "tables", List.of(Map.of("sql", sql))),
                SQL_OK.withRanSql(Set.of(ran)));
    }

    // 2026-11 incident: a SELECT of rows the model copied into literals ran through ExecuteSql, so it was in the ran set
    // and its typed numbers came back as values QUVI filled.
    @Test
    void aSelectOverATableIsNotMistakenForOneThatReadsNone() {
        for (String sql : List.of(
                "SELECT amount FROM t",
                "SELECT amount FROM t WHERE y = 2025",
                "SELECT a.amount FROM t a JOIN u b ON a.k = b.k",
                "SELECT SUM(amount) FROM (SELECT amount FROM t) s",
                "SELECT amount FROM t UNION ALL SELECT amount FROM u")) {
            sqlReturns(sql);

            JsonNode result = callSqlAfter(sql, sql);

            assertThat(result.path("isError").asBoolean()).as(sql).isFalse();
        }
    }

    @Test
    void aStatementNoDialectReadsIsLeftToTheGateInsteadOfBeingRefusedHere() {
        String sql = "SELECT ((( FROM";
        sqlReturns(sql);

        JsonNode result = callSqlAfter(sql, sql);

        assertThat(result.path("content").get(0).path("text").asText()).doesNotContain("reads no table");
    }

    @Test
    void theSqlThatRanIsFilledEvenWithOtherSpacingOrATrailingSemicolon() {
        sqlReturns("SELECT amount\n  FROM t;");

        JsonNode result = callSqlAfter("SELECT amount\n  FROM t;", "SELECT amount FROM t");

        assertThat(result.path("isError").asBoolean()).isFalse();
        assertThat(result.path("structuredContent").path("text").asText()).isEqualTo("합계 4.00");
    }

    @Test
    void oneCharacterChangedFromTheSqlThatRanIsAnotherStatement() {
        sqlReturns("SELECT amount FROM t WHERE y = 2025");

        JsonNode result = callSqlAfter("SELECT amount FROM t WHERE y = 2025", "SELECT amount FROM t WHERE y = 2024");

        assertThat(result.path("isError").asBoolean()).isTrue();
    }

    @Test
    void aTableAboveTheCeilingIsRefusedRatherThanCountedFromItsPrefix() {
        itemOf(CEILING + 1);

        JsonNode result = call("{len(table1)}", item());

        assertThat(result.path("isError").asBoolean()).isTrue();
        assertThat(result.path("content").get(0).path("text").asText()).contains("more than " + CEILING + " rows");
    }

    @Test
    void theCeilingBoundsTheRowsOfAllTablesTogetherNotEachTable() {
        itemOf(CEILING / 2 + 1);

        JsonNode result = call("{len(table1)}", item(), item());

        assertThat(result.path("isError").asBoolean()).isTrue();
        assertThat(result.path("content").get(0).path("text").asText())
                .startsWith("table2:").contains("exceed " + CEILING);
    }

    @Test
    void aSelectIsReadOnlyUpToWhatTheTablesBeforeItLeft() {
        itemOf(CEILING - 2);
        sqlReturns("SELECT amount FROM t");

        JsonNode filled = tool.call(USER, Map.of("template", "{len(table1) + len(table2)}",
                "tables", List.of(item(), Map.of("sql", "SELECT amount FROM t"))), SQL_OK);

        assertThat(filled.path("isError").asBoolean()).isFalse();
        assertThat(filled.path("structuredContent").path("text").asText()).isEqualTo(String.valueOf(CEILING));

        itemOf(CEILING - 1);
        JsonNode refused = tool.call(USER, Map.of("template", "{len(table1)}",
                "tables", List.of(item(), Map.of("sql", "SELECT amount FROM t"))), SQL_OK);

        assertThat(refused.path("isError").asBoolean()).isTrue();
        assertThat(refused.path("content").get(0).path("text").asText()).startsWith("table2:");
    }

    @Test
    void moreTablesThanTheSchemaAllowsAreRefusedBeforeAnyIsRead() {
        Object[] tables = new Object[McpDataResponseTool.MAX_TABLES + 1];
        Arrays.fill(tables, item());

        JsonNode result = call("{len(table1)}", tables);

        assertThat(result.path("isError").asBoolean()).isTrue();
        assertThat(result.path("content").get(0).path("text").asText())
                .contains("at most " + McpDataResponseTool.MAX_TABLES);
        assertThat(tool.definition().path("inputSchema").path("properties").path("tables").path("maxItems").asInt())
                .isEqualTo(McpDataResponseTool.MAX_TABLES);
    }

    @Test
    void aSelectIsRefusedWhereExecuteSqlDoesNotStandForThePerson() {
        JsonNode result = tool.call(USER, Map.of("template", "{len(table1)}",
                "tables", List.of(Map.of("sql", "SELECT 1"))), McpDataResponseTool.SqlAccess.denied());

        assertThat(result.path("isError").asBoolean()).isTrue();
        assertThat(result.path("content").get(0).path("text").asText()).contains("ExecuteSql");
    }

    private static final String RAW = "Connection refused: jdbc:postgresql://10.0.0.5:5432/sales";

    @Test
    void aStatementTheDatabaseRefusesKeepsItsSentenceButAServerBusinessFailureDoesNot() {
        when(dbConnections.defaultDbSourceForTurn(USER)).thenReturn(Optional.of(DbSource.builder().id(1L).build()));
        when(agentSql.read(sqlIs("SELECT amout FROM t"), eq(0), anyInt(), eq(true)))
                .thenThrow(new BusinessException(ExceptionMessage.SQL_EXECUTION_FAILED,
                        "column \"amout\" does not exist"));
        when(agentSql.read(sqlIs("SELECT 1 FROM t"), eq(0), anyInt(), eq(true)))
                .thenThrow(new BusinessException(ExceptionMessage.DB_CONNECTION_FAILED, RAW));
        MDC.put("requestId", "req-43");
        try {
            assertThat(callSql("{len(table1)}", "SELECT amout FROM t").path("content").get(0).path("text").asText())
                    .contains("column \"amout\" does not exist");
            assertThat(callSql("{len(table1)}", "SELECT 1 FROM t").path("content").get(0).path("text").asText())
                    .contains("req-43").doesNotContain("10.0.0.5");
        } finally {
            MDC.remove("requestId");
        }
    }

    @Test
    void theDefinitionPointsAtTheCard() {
        assertThat(tool.definition().path("_meta").path("ui").path("resourceUri").asText())
                .isEqualTo(McpDataResponseTool.UI_URI);
        assertThat(McpDataResponseTool.card()).contains("ui/initialize").contains("ui/notifications/tool-result")
                .doesNotContain("src=\"http").doesNotContain("href=\"http");
    }
}
