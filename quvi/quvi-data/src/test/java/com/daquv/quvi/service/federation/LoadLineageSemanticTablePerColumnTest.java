package com.daquv.quvi.service.federation;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.daquv.quvi.service.sl.SqlSourceRouter.Route;
import com.daquv.quvi.service.sql.analyze.SelectAliasTrace;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService.AppliedRewrite;
import com.daquv.quvi.service.sql.analyze.SqlAnalyzer;

/**
 * Rule: FED-I7.1 — an extraction that touches several semantic tables records, per column, the semantic table that
 * column came from, and leaves a column whose table is not certain without lineage.
 */
class LoadLineageSemanticTablePerColumnTest {

    private static final String WF = "wf-1";
    private static final String LOAD = "acct_1";
    private static final String SQL = "SELECT a.BAL AS bal, p.NM AS nm FROM ACCT a JOIN PRD p ON a.PRD_ID = p.PRD_ID";

    private final LoadLineageRegistry registry = new LoadLineageRegistry();

    private void extract(String semanticTableName, Map<String, String> semanticTableByTable) {
        SqlAnalyzer.Analysis a = SqlAnalyzer.analyze(SQL, "postgres", null, false);
        registry.recordExtraction(WF, LOAD, semanticTableName, semanticTableByTable, a.selectAliasTrace(), a.selectSourceTables(),
                new SelectAliasTrace.Concatenations(a.selectConcatenations(), a.columnEqualities()));
    }

    @Test
    void eachColumnKeepsTheSemanticTableOfItsOwnPhysicalTable() {
        Map<String, String> byTable = LoadLineageRegistry.semanticTableByTable(
                List.of(new AppliedRewrite("TABLE", "계좌", "public.ACCT", null),
                        new AppliedRewrite("TABLE", "상품", "\"PRD\"", null)),
                new Route(1L, List.of("계좌", "상품"), null));

        extract("계좌", byTable);

        assertThat(registry.originOf(WF, LOAD, "bal")).get().extracting(LoadLineageRegistry.ColumnOrigin::semanticTableName)
                .isEqualTo("계좌");
        assertThat(registry.originOf(WF, LOAD, "nm")).get().extracting(LoadLineageRegistry.ColumnOrigin::semanticTableName)
                .isEqualTo("상품");
    }

    @Test
    void aSemanticTableReadUnderItsOwnPhysicalNameKeepsItsColumns() {
        // 이름이 이미 실테이블 이름이라 이름 해소가 아무것도 바꾸지 않은 semantic table 도 소속이 선다.
        Map<String, String> byTable = LoadLineageRegistry.semanticTableByTable(List.of(),
                new Route(1L, List.of("ACCT", "PRD"), null, Map.of("ACCT", "ACCT", "PRD", "PRD")));

        extract("ACCT", byTable);

        assertThat(registry.originOf(WF, LOAD, "bal")).get().extracting(LoadLineageRegistry.ColumnOrigin::semanticTableName)
                .isEqualTo("ACCT");
        assertThat(registry.originOf(WF, LOAD, "nm")).get().extracting(LoadLineageRegistry.ColumnOrigin::semanticTableName)
                .isEqualTo("PRD");
    }

    @Test
    void aColumnWhoseSemanticTableIsNotCertainHasNoLineage() {
        // 소스 판정이 실테이블을 싣지 않고 치환 기록도 없는 semantic table 은 어느 쪽인지 단정하지 못한다.
        Map<String, String> byTable = LoadLineageRegistry.semanticTableByTable(
                List.of(new AppliedRewrite("TABLE", "계좌", "ACCT", null)), new Route(1L, List.of("계좌", "상품"), null));

        extract("계좌", byTable);

        assertThat(registry.originOf(WF, LOAD, "bal")).isPresent();
        assertThat(registry.originOf(WF, LOAD, "nm")).isEmpty();
    }

    @Test
    void twoSemanticTablesOnOnePhysicalTableAreNotTold() {
        Map<String, String> byTable = LoadLineageRegistry.semanticTableByTable(
                List.of(new AppliedRewrite("TABLE", "계좌", "ACCT", null),
                        new AppliedRewrite("TABLE", "예금계좌", "ACCT", null)),
                new Route(1L, List.of("계좌", "예금계좌"), null));

        assertThat(byTable).isEmpty();
        assertThat(LoadLineageRegistry.semanticTableByTable(List.of(),
                new Route(1L, List.of("계좌", "예금계좌"), null, Map.of("계좌", "ACCT", "예금계좌", "ACCT")))).isEmpty();
    }

    @Test
    void oneSemanticTableKeepsEveryColumnOnIt() {
        assertThat(LoadLineageRegistry.semanticTableByTable(
                List.of(new AppliedRewrite("TABLE", "계좌", "ACCT", null)), new Route(1L, List.of("계좌"), null))).isNull();

        extract("계좌", null);

        assertThat(registry.originOf(WF, LOAD, "bal")).get().extracting(LoadLineageRegistry.ColumnOrigin::semanticTableName)
                .isEqualTo("계좌");
        assertThat(registry.originOf(WF, LOAD, "nm")).get().extracting(LoadLineageRegistry.ColumnOrigin::semanticTableName)
                .isEqualTo("계좌");
    }
}
