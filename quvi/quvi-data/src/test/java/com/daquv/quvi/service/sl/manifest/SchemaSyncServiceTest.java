package com.daquv.quvi.service.sl.manifest;

import com.daquv.quvi.service.universe.UniverseService;

import com.daquv.quvi.dto.sl.SchemaSyncResult;
import com.daquv.quvi.dto.sl.SchemaSyncResult.TableSyncResult;
import com.daquv.quvi.dto.introspection.DbColumnMetadataDto;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.introspection.InformationSchemaService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.BDDMockito.given;

/**
 * Purpose: invariant — `SchemaSyncService.syncCheck` 의 DB introspection ↔ SL element 비교
 *          contract. SL 의 element 셋과 실제 DB 의 컬럼 셋이 일치하지 않을 때 어느 쪽이
 *          drift 됐는지 운영자에게 정확히 보여줘야 한다 (잘못된 카운팅 시 운영자가 무의미한
 *          schema sync 작업).
 *            (1) **All in sync** → 모든 카운터 0 (no false positive).
 *            (2) **New column in DB** → `newColumns` 에 카운트 + 이름/physicalType 노출 (admin UI 가
 *                "이 컬럼 추가하시겠습니까" prompt).
 *            (3) **Removed element** (element expr 가 DB 컬럼에 없음) → `removedColumns` 카운트
 *                + 이름 / definedType / visibility 노출.
 *            (4) **`removedActive` vs `removedDeprecated` 분리**: 이미 DEPRECATED 인 element 가
 *                삭제된 경우와 INCLUDED/EXCLUDED 가 삭제된 경우를 따로 카운트. 운영자는 active
 *                drift 가 더 시급 — 의도된 비대칭.
 *            (5) **Type change**: element exists but definedType (semantic layer) ≠ physicalType (DB column) →
 *                `typeChanges` 카운트 + 양쪽 type 노출 (예: definedType 이 string 인데 physicalType 이 number).
 *            (6) **Introspection failure → 부분 결과 + error 필드**: `RuntimeException` 발생
 *                해도 다른 model 의 sync 결과는 살림, 실패한 model 만 `error` 필드 채움
 *                (graceful degrade — 한 connection 실패가 전체 sync 깨뜨리지 않음).
 */
@ExtendWith(MockitoExtension.class)
class SchemaSyncServiceTest {

    @Mock
    private SemanticTableRepository tableRepository;

    @Mock
    private SemanticColumnRepository columnRepository;

    @Mock
    private InformationSchemaService informationSchemaService;

    @Mock
    private UniverseService universeService;

    @InjectMocks
    private SchemaSyncService schemaSyncService;

    private static final Long VERSION_ID = 1L;
    private static final Long CONNECTION_ID = 10L;
    private static final Long UNIVERSE_SOURCE_ID = 55L;
    private static final Long MODEL_ID = 100L;

    // ── helpers ──────────────────────────────────────────────────────────────

    private SemanticTable createTable(Long tableId, String name, String tableName, String schemaName) {
        SemanticTable model = SemanticTable.builder()
                .versionId(VERSION_ID)
                .universeSourceId(UNIVERSE_SOURCE_ID)
                .name(name)
                .tableName(tableName)
                .schemaName(schemaName)
                .build();
        ReflectionTestUtils.setField(model, "tableId", tableId);
        return model;
    }

    private SemanticColumn createColumn(Long columnId, Long tableId, String name,
                                                String expr, String type) {
        return createColumn(columnId, tableId, name, expr, type, ColumnVisibility.INCLUDED);
    }

    private SemanticColumn createColumn(Long columnId, Long tableId, String name,
                                                String expr, String type, ColumnVisibility visibility) {
        SemanticColumn element = SemanticColumn.builder()
                .versionId(VERSION_ID)
               .tableId(tableId)
                .name(name)
                .visibility(visibility)
                .type(type)
                .column(expr)
                .build();
        ReflectionTestUtils.setField(element, "columnId", columnId);
        return element;
    }

    /** 대조 상대는 model 이 가리키는 소스에서 나온다 — binding → 물리 연결이 그 경로다. */
    private void givenSourceResolves() {
        given(universeService.dbConnectionForBinding(UNIVERSE_SOURCE_ID))
                .willReturn(Optional.of(DbSource.builder().id(CONNECTION_ID).build()));
    }

    private DbColumnMetadataDto createDbColumn(String columnName, String mappedType) {
        return DbColumnMetadataDto.builder()
                .columnName(columnName)
                .dataType("varchar")
                .mappedType(mappedType)
                .build();
    }

    // ── tests ────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("All in sync - DB columns match elements, 0 diffs returned")
    void syncCheck_allInSync_returnsZeroDiffs() {
        // Given
        SemanticTable model = createTable(MODEL_ID, "orders", "orders", "public");

        SemanticColumn elId = createColumn(1L, MODEL_ID, "order_id", "order_id", "number");
        SemanticColumn elName = createColumn(2L, MODEL_ID, "order_name", "order_name", "string");

        DbColumnMetadataDto colId = createDbColumn("order_id", "number");
        DbColumnMetadataDto colName = createDbColumn("order_name", "string");

        given(tableRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).willReturn(List.of(model));
        givenSourceResolves();
        given(columnRepository.findByVersionIdAndTableIdOrderByNameAsc(VERSION_ID, MODEL_ID)).willReturn(List.of(elId, elName));
        given(informationSchemaService.getColumns(CONNECTION_ID, "orders", "public"))
                .willReturn(List.of(colId, colName));

        // When
        SchemaSyncResult result = schemaSyncService.syncCheck(VERSION_ID);

        // Then
        assertThat(result.getTotalNewColumns()).isZero();
        assertThat(result.getTotalRemovedColumns()).isZero();
        assertThat(result.getTotalTypeChanges()).isZero();
        assertThat(result.getTables()).hasSize(1);

        TableSyncResult tableResult = result.getTables().get(0);
        assertThat(tableResult.getTableId()).isEqualTo(MODEL_ID);
        assertThat(tableResult.getNewColumns()).isEmpty();
        assertThat(tableResult.getRemovedColumns()).isEmpty();
        assertThat(tableResult.getTypeChanges()).isEmpty();
        assertThat(tableResult.getError()).isNull();
    }

    @Test
    @DisplayName("New column in DB - DB has a column not mapped to any element")
    void syncCheck_newColumnInDb_returnsOneNewColumn() {
        // Given
        SemanticTable model = createTable(MODEL_ID, "orders", "orders", "public");

        SemanticColumn elId = createColumn(1L, MODEL_ID, "order_id", "order_id", "number");

        DbColumnMetadataDto colId = createDbColumn("order_id", "number");
        DbColumnMetadataDto colStatus = createDbColumn("status", "string");

        given(tableRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).willReturn(List.of(model));
        givenSourceResolves();
        given(columnRepository.findByVersionIdAndTableIdOrderByNameAsc(VERSION_ID, MODEL_ID)).willReturn(List.of(elId));
        given(informationSchemaService.getColumns(CONNECTION_ID, "orders", "public"))
                .willReturn(List.of(colId, colStatus));

        // When
        SchemaSyncResult result = schemaSyncService.syncCheck(VERSION_ID);

        // Then
        assertThat(result.getTotalNewColumns()).isEqualTo(1);
        assertThat(result.getTotalRemovedColumns()).isZero();
        assertThat(result.getTotalTypeChanges()).isZero();

        TableSyncResult tableResult = result.getTables().get(0);
        assertThat(tableResult.getNewColumns()).hasSize(1);
        assertThat(tableResult.getNewColumns().get(0).getColumnName()).isEqualTo("status");
        assertThat(tableResult.getNewColumns().get(0).getPhysicalType()).isEqualTo("string");
    }

    @Test
    @DisplayName("Removed element - element expr not found in DB columns")
    void syncCheck_removedColumn_returnsOneRemovedColumn() {
        // Given
        SemanticTable model = createTable(MODEL_ID, "orders", "orders", "public");

        SemanticColumn elId = createColumn(1L, MODEL_ID, "order_id", "order_id", "number");
        SemanticColumn elOldCol = createColumn(2L, MODEL_ID, "old_column", "old_column", "string");

        DbColumnMetadataDto colId = createDbColumn("order_id", "number");

        given(tableRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).willReturn(List.of(model));
        givenSourceResolves();
        given(columnRepository.findByVersionIdAndTableIdOrderByNameAsc(VERSION_ID, MODEL_ID)).willReturn(List.of(elId, elOldCol));
        given(informationSchemaService.getColumns(CONNECTION_ID, "orders", "public"))
                .willReturn(List.of(colId));

        // When
        SchemaSyncResult result = schemaSyncService.syncCheck(VERSION_ID);

        // Then
        assertThat(result.getTotalNewColumns()).isZero();
        assertThat(result.getTotalRemovedColumns()).isEqualTo(1);
        assertThat(result.getTotalRemovedActive()).isEqualTo(1);
        assertThat(result.getTotalRemovedDeprecated()).isZero();
        assertThat(result.getTotalTypeChanges()).isZero();

        TableSyncResult tableResult = result.getTables().get(0);
        assertThat(tableResult.getRemovedColumns()).hasSize(1);
        assertThat(tableResult.getRemovedColumns().get(0).getColumnName()).isEqualTo("old_column");
        assertThat(tableResult.getRemovedColumns().get(0).getSemanticColumnName()).isEqualTo("old_column");
        assertThat(tableResult.getRemovedColumns().get(0).getDefinedType()).isEqualTo("string");
        assertThat(tableResult.getRemovedColumns().get(0).getVisibility()).isEqualTo("INCLUDED");
    }

    @Test
    @DisplayName("Removed split — active (VISIBLE/INTERNAL/EXCLUDED) vs deprecated counted separately")
    void syncCheck_removedSplit_separatesActiveAndDeprecated() {
        // Given
        SemanticTable model = createTable(MODEL_ID, "orders", "orders", "public");

        SemanticColumn elKept = createColumn(3L, MODEL_ID, "order_id", "order_id", "number");
        SemanticColumn elActive = createColumn(1L, MODEL_ID, "active_gone",
                "active_gone", "string", ColumnVisibility.INCLUDED);
        SemanticColumn elDeprecated = createColumn(2L, MODEL_ID, "already_deprecated",
                "already_deprecated", "string", ColumnVisibility.DEPRECATED);

        given(tableRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).willReturn(List.of(model));
        givenSourceResolves();
        given(columnRepository.findByVersionIdAndTableIdOrderByNameAsc(VERSION_ID, MODEL_ID))
                .willReturn(List.of(elKept, elActive, elDeprecated));
        given(informationSchemaService.getColumns(CONNECTION_ID, "orders", "public"))
                .willReturn(List.of(createDbColumn("order_id", "number")));

        // When
        SchemaSyncResult result = schemaSyncService.syncCheck(VERSION_ID);

        // Then
        assertThat(result.getTotalRemovedColumns()).isEqualTo(2);
        assertThat(result.getTotalRemovedActive()).isEqualTo(1);
        assertThat(result.getTotalRemovedDeprecated()).isEqualTo(1);

        TableSyncResult tableResult = result.getTables().get(0);
        assertThat(tableResult.getRemovedColumns()).hasSize(2);
        assertThat(tableResult.getRemovedColumns())
                .extracting("semanticColumnName", "visibility")
                .containsExactlyInAnyOrder(
                        tuple("active_gone", "INCLUDED"),
                        tuple("already_deprecated", "DEPRECATED"));
    }

    @Test
    @DisplayName("Type change - element exists but type differs from DB mappedType")
    void syncCheck_typeChange_returnsOneTypeChange() {
        // Given
        SemanticTable model = createTable(MODEL_ID, "orders", "orders", "public");

        SemanticColumn elAmount = createColumn(1L, MODEL_ID, "amount", "amount", "string");

        DbColumnMetadataDto colAmount = createDbColumn("amount", "number");

        given(tableRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).willReturn(List.of(model));
        givenSourceResolves();
        given(columnRepository.findByVersionIdAndTableIdOrderByNameAsc(VERSION_ID, MODEL_ID)).willReturn(List.of(elAmount));
        given(informationSchemaService.getColumns(CONNECTION_ID, "orders", "public"))
                .willReturn(List.of(colAmount));

        // When
        SchemaSyncResult result = schemaSyncService.syncCheck(VERSION_ID);

        // Then
        assertThat(result.getTotalNewColumns()).isZero();
        assertThat(result.getTotalRemovedColumns()).isZero();
        assertThat(result.getTotalTypeChanges()).isEqualTo(1);

        TableSyncResult tableResult = result.getTables().get(0);
        assertThat(tableResult.getTypeChanges()).hasSize(1);
        assertThat(tableResult.getTypeChanges().get(0).getColumnName()).isEqualTo("amount");
        assertThat(tableResult.getTypeChanges().get(0).getSemanticColumnName()).isEqualTo("amount");
        assertThat(tableResult.getTypeChanges().get(0).getPhysicalType()).isEqualTo("number");
        assertThat(tableResult.getTypeChanges().get(0).getDefinedType()).isEqualTo("string");
    }

    @Test
    @DisplayName("Introspection failure - RuntimeException sets error field on TableSyncResult")
    void syncCheck_introspectionFailure_setsErrorField() {
        // Given
        SemanticTable model = createTable(MODEL_ID, "orders", "orders", "public");

        given(tableRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).willReturn(List.of(model));
        givenSourceResolves();
        given(informationSchemaService.getColumns(CONNECTION_ID, "orders", "public"))
                .willThrow(new RuntimeException("Connection refused"));

        // When
        SchemaSyncResult result = schemaSyncService.syncCheck(VERSION_ID);

        // Then
        assertThat(result.getTables()).hasSize(1);
        assertThat(result.getTotalNewColumns()).isZero();
        assertThat(result.getTotalRemovedColumns()).isZero();
        assertThat(result.getTotalTypeChanges()).isZero();

        TableSyncResult tableResult = result.getTables().get(0);
        assertThat(tableResult.getError()).isNotBlank().doesNotContain("Connection refused");
        assertThat(tableResult.getTableId()).isEqualTo(MODEL_ID);
        assertThat(tableResult.getSemanticTableName()).isEqualTo("orders");
        assertThat(tableResult.getTableName()).isEqualTo("orders");
        assertThat(tableResult.getNewColumns()).isEmpty();
        assertThat(tableResult.getRemovedColumns()).isEmpty();
        assertThat(tableResult.getTypeChanges()).isEmpty();
    }
}
