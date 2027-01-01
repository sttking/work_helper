package com.daquv.quvi.service.sl.drift;

import com.daquv.quvi.dto.introspection.DbColumnMetadataDto;
import com.daquv.quvi.dto.introspection.DbTableMetadataDto;
import com.daquv.quvi.dto.universe.UniverseSourceDto;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.introspection.InformationSchemaService;
import com.daquv.quvi.service.sl.TableSourceCommentHelper.SourceComments;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — Drift Watch 는 읽지 못한 것을 판정하지 않고, 읽은 것에서만 사라진 table·column 과 바뀐 comment 를 본다.
 * 실패한 읽기·빈 목록·다른 catalog 를 "사라짐" 으로 읽으면 밤마다 멀쩡한 정의가 Drift 로 쌓인다.
 *
 * Rule: SL-I67
 */
class DriftDetectorTest {

    private static final long CONN = 11L;
    private static final long USID = 51L;
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 6, 3, 0);

    private final InformationSchemaService introspection = mock(InformationSchemaService.class);
    private final DriftDetector detector = new DriftDetector(introspection);

    @Test
    void failedTableRead_judgesNothing() {
        when(introspection.getTables(eq(CONN), any())).thenThrow(new BusinessException(ExceptionMessage.INTERNAL_ERROR, "denied"));

        DriftDetector.Observation obs = observe(List.of(model(1L, "orders", null)), Map.of());

        assertThat(obs.judged()).isFalse();
        assertThat(obs.read().getResult()).isEqualTo(DriftReadResult.FAILED);
        assertThat(obs.observed()).isEmpty();
    }

    @Test
    void emptyTableList_isNotEverythingGone() {
        when(introspection.getTables(eq(CONN), any())).thenReturn(List.of());

        DriftDetector.Observation obs = observe(List.of(model(1L, "orders", null)), Map.of());

        assertThat(obs.judged()).isFalse();
        assertThat(obs.read().getResult()).isEqualTo(DriftReadResult.EMPTY);
    }

    // 위임 transport 도 table·column 목록을 준다 — transport 값만 보고 거르면 "목록을 주지 않는 연결" 이라는 틀린 이유가 보인다.
    @Test
    void proxySource_isReadLikeAnyOther() {
        when(introspection.getTables(eq(CONN), any())).thenReturn(List.of(table("customers", null)));
        UniverseSourceDto proxy = UniverseSourceDto.builder().universeSourceId(USID).dbConnectionId(CONN).connectionType("PROXY").build();

        DriftDetector.Observation obs = detector.observe(proxy, List.of(model(1L, "orders", null)), Map.of(), m -> Optional.empty(), NOW);

        assertThat(obs.judged()).isTrue();
        assertThat(obs.read().getResult()).isEqualTo(DriftReadResult.READ);
        assertThat(obs.observed()).extracting(DriftFlag::getKind).containsExactly(DriftKind.TABLE_GONE);
    }

    @Test
    void vanishedTable_flagsTheTableAndHoldsItsColumns() {
        when(introspection.getTables(eq(CONN), any())).thenReturn(List.of(table("customers", null)));
        SemanticTable orders = model(1L, "orders", null);
        SemanticTable customers = model(2L, "customers", null);
        when(introspection.getColumns(eq(CONN), eq("customers"), any())).thenReturn(List.of(column("id", null)));

        DriftDetector.Observation obs = observe(List.of(orders, customers),
                Map.of(1L, List.of(element(1L, "amount", ColumnVisibility.INCLUDED))));

        assertThat(obs.judged()).isTrue();
        assertThat(obs.observed()).extracting(DriftFlag::getKind, DriftFlag::getSemanticTableName)
                .containsExactly(tuple(DriftKind.TABLE_GONE, "orders"));
        assertThat(obs.held().get(DriftDetector.scopeOf(USID, null, "orders")))
                .containsExactlyInAnyOrder(DriftKind.COLUMN_GONE, DriftKind.COMMENT_CHANGED);
    }

    @Test
    void tableInAnotherCatalog_isNotJudged() {
        when(introspection.getTables(eq(CONN), any())).thenReturn(List.of(table("customers", null)));
        SemanticTable elsewhere = model(1L, "orders", null);
        ReflectionTestUtils.setField(elsewhere, "dbName", "otherdb");

        DriftDetector.Observation obs = observe(List.of(elsewhere), Map.of());

        assertThat(obs.observed()).isEmpty();
        assertThat(obs.held()).containsKey(DriftDetector.scopeOf(USID, null, "orders"));
    }

    @Test
    void tableInTheConnectionsOwnDatabase_isJudged() {
        when(introspection.getTables(eq(CONN), any())).thenReturn(List.of(table("customers", null)));
        SemanticTable orders = model(1L, "orders", null);
        ReflectionTestUtils.setField(orders, "dbName", "Sales_DB");
        UniverseSourceDto jdbc = UniverseSourceDto.builder().universeSourceId(USID).dbConnectionId(CONN)
                .connectionType("JDBC").readCatalog("sales_db").build();

        DriftDetector.Observation obs = detector.observe(jdbc, List.of(orders), Map.of(), m -> Optional.empty(), NOW);

        assertThat(obs.observed()).extracting(DriftFlag::getKind).containsExactly(DriftKind.TABLE_GONE);
    }

    @Test
    void vanishedColumn_isFlaggedForIncludedAndExcluded_butNotDeprecated() {
        when(introspection.getTables(eq(CONN), any())).thenReturn(List.of(table("ORDERS", null)));
        when(introspection.getColumns(eq(CONN), eq("ORDERS"), any())).thenReturn(List.of(column("ID", null)));

        DriftDetector.Observation obs = observe(List.of(model(1L, "orders", null)), Map.of(1L, List.of(
                element(1L, "id", ColumnVisibility.INCLUDED),
                element(1L, "amount", ColumnVisibility.INCLUDED),
                element(1L, "secret", ColumnVisibility.EXCLUDED),
                element(1L, "old", ColumnVisibility.DEPRECATED))));

        assertThat(obs.observed()).extracting(DriftFlag::getColumn).containsExactlyInAnyOrder("amount", "secret");
        assertThat(obs.observed()).allMatch(f -> f.getKind() == DriftKind.COLUMN_GONE);
    }

    @Test
    void unreadableColumns_holdTheTableInsteadOfFlaggingEveryColumn() {
        when(introspection.getTables(eq(CONN), any())).thenReturn(List.of(table("orders", null)));
        when(introspection.getColumns(anyLong(), any(), any())).thenReturn(List.of());

        DriftDetector.Observation obs = observe(List.of(model(1L, "orders", null)),
                Map.of(1L, List.of(element(1L, "amount", ColumnVisibility.INCLUDED))));

        assertThat(obs.observed()).isEmpty();
        assertThat(obs.held()).containsKey(DriftDetector.scopeOf(USID, null, "orders"));
    }

    @Test
    void changedComment_isFlaggedAgainstTheRecord() {
        when(introspection.getTables(eq(CONN), any())).thenReturn(List.of(table("emp", "employees")));
        when(introspection.getColumns(eq(CONN), eq("emp"), any())).thenReturn(List.of(
                column("grade_cd", "grade 01-07"), column("name", "name")));
        SemanticTable emp = model(1L, "emp", null);
        SourceComments recorded = new SourceComments("employees", Map.of("grade_cd", "grade 01-05", "name", "name"));

        DriftDetector.Observation obs = detector.observe(source(), List.of(emp), Map.of(1L, List.of(
                        element(1L, "grade_cd", ColumnVisibility.INCLUDED), element(1L, "name", ColumnVisibility.INCLUDED))),
                m -> Optional.of(recorded), NOW);

        assertThat(obs.observed()).singleElement().satisfies(f -> {
            assertThat(f.getKind()).isEqualTo(DriftKind.COMMENT_CHANGED);
            assertThat(f.getColumn()).isEqualTo("grade_cd");
            assertThat(f.getRecordedComment()).isEqualTo("grade 01-05");
            assertThat(f.getCurrentComment()).isEqualTo("grade 01-07");
        });
    }

    @Test
    void noRecord_raisesNoCommentDrift() {
        when(introspection.getTables(eq(CONN), any())).thenReturn(List.of(table("emp", "employees")));
        when(introspection.getColumns(eq(CONN), eq("emp"), any())).thenReturn(List.of(column("grade_cd", "grade")));

        DriftDetector.Observation obs = observe(List.of(model(1L, "emp", null)),
                Map.of(1L, List.of(element(1L, "grade_cd", ColumnVisibility.INCLUDED))));

        assertThat(obs.observed()).isEmpty();
    }

    @Test
    void aReadWithNoCommentAtAll_isAFailedCommentRead() {
        when(introspection.getTables(eq(CONN), any())).thenReturn(List.of(table("emp", null)));
        when(introspection.getColumns(eq(CONN), eq("emp"), any())).thenReturn(List.of(column("grade_cd", null)));
        SourceComments recorded = new SourceComments("employees", Map.of("grade_cd", "grade"));

        DriftDetector.Observation obs = detector.observe(source(), List.of(model(1L, "emp", null)),
                Map.of(1L, List.of(element(1L, "grade_cd", ColumnVisibility.INCLUDED))), m -> Optional.of(recorded), NOW);

        assertThat(obs.observed()).isEmpty();
        assertThat(obs.held().get(DriftDetector.scopeOf(USID, null, "emp"))).containsExactly(DriftKind.COMMENT_CHANGED);
    }

    private DriftDetector.Observation observe(List<SemanticTable> models, Map<Long, List<SemanticColumn>> elements) {
        return detector.observe(source(), models, elements, m -> Optional.empty(), NOW);
    }

    private static UniverseSourceDto source() {
        return UniverseSourceDto.builder().universeSourceId(USID).dbConnectionId(CONN).connectionType("JDBC").build();
    }

    private static SemanticTable model(Long tableId, String table, String schema) {
        SemanticTable m = SemanticTable.builder().versionId(1L).universeSourceId(USID).name(table).tableName(table)
                .schemaName(schema).build();
        ReflectionTestUtils.setField(m, "tableId", tableId);
        return m;
    }

    private static SemanticColumn element(Long tableId, String column, ColumnVisibility visibility) {
        return SemanticColumn.builder().versionId(1L).tableId(tableId).name(column).column(column).visibility(visibility).build();
    }

    private static DbTableMetadataDto table(String name, String comment) {
        return DbTableMetadataDto.builder().tableName(name).comment(comment).build();
    }

    private static DbColumnMetadataDto column(String name, String comment) {
        return DbColumnMetadataDto.builder().columnName(name).comment(comment).build();
    }
}
