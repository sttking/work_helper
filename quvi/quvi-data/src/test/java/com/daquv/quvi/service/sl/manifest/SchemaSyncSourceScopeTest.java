package com.daquv.quvi.service.sl.manifest;

import com.daquv.quvi.dto.introspection.DbColumnMetadataDto;
import com.daquv.quvi.dto.sl.SchemaSyncResult;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.introspection.InformationSchemaService;
import com.daquv.quvi.service.universe.UniverseService;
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
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * Purpose: invariant — model 의 물리 대조는 <b>그 model 이 가리키는 소스</b>에서 한다. 화면에 열려 있는
 * 연결이 기준이 아니다.
 *
 * 그리고 "안 보임"은 "없음"이 아니다 — 연결이 읽지 않는 catalog 의 model 과 컬럼이 빈 목록으로 온 model 은
 * 대조하지 않고 error 로 남긴다.
 *
 * <p>이 잠금이 없으면 소스를 여럿 든 Universe 에서 다른 소스의 model 은 그 연결에 테이블이 없어
 * <b>모든 컬럼이 "사라진 컬럼"</b>으로 보고된다 — 예외가 아니라 빈 조회 결과라서 정상적인 결과의
 * 모양을 하고 있고, 그래서 관측되지 않는다.
 *
 * Rule: SL-I64
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("스키마 동기 대조 — 소스별로 갈린다")
class SchemaSyncSourceScopeTest {

    private static final Long VERSION_ID = 1L;
    private static final Long BINDING_A = 51L;
    private static final Long BINDING_B = 52L;
    private static final Long CONNECTION_A = 11L;
    private static final Long CONNECTION_B = 22L;

    @Mock private SemanticTableRepository tableRepository;
    @Mock private SemanticColumnRepository columnRepository;
    @Mock private InformationSchemaService informationSchemaService;
    @Mock private UniverseService universeService;

    @InjectMocks private SchemaSyncService schemaSyncService;

    @Test
    @DisplayName("각 model 은 자기 소스의 연결로만 introspect 된다")
    void eachTableIsCheckedAgainstItsOwnSource() {
        SemanticTable fromA = model(100L, BINDING_A, "orders");
        SemanticTable fromB = model(200L, BINDING_B, "orders");

        given(tableRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).willReturn(List.of(fromA, fromB));
        given(universeService.dbConnectionForBinding(BINDING_A))
                .willReturn(Optional.of(DbSource.builder().id(CONNECTION_A).build()));
        given(universeService.dbConnectionForBinding(BINDING_B))
                .willReturn(Optional.of(DbSource.builder().id(CONNECTION_B).build()));
        given(columnRepository.findByVersionIdAndTableIdOrderByNameAsc(VERSION_ID, 100L)).willReturn(List.of(element(100L, "order_id")));
        given(columnRepository.findByVersionIdAndTableIdOrderByNameAsc(VERSION_ID, 200L)).willReturn(List.of(element(200L, "order_id")));
        given(informationSchemaService.getColumns(CONNECTION_A, "orders", "public"))
                .willReturn(List.of(column("order_id")));
        given(informationSchemaService.getColumns(CONNECTION_B, "orders", "public"))
                .willReturn(List.of(column("order_id")));

        SchemaSyncResult result = schemaSyncService.syncCheck(VERSION_ID);

        assertThat(result.getTotalRemovedColumns())
                .as("소스가 갈렸으므로 동명 테이블 둘 다 제자리에 있다")
                .isZero();
        verify(informationSchemaService, never()).getColumns(CONNECTION_A, "orders", null);
    }

    @Test
    @DisplayName("소스를 못 짚는 model 은 그 한 건만 error 로 남고 나머지 소스의 대조는 산다")
    void unresolvedSource_failsOnlyThatTable() {
        SemanticTable fromA = model(100L, BINDING_A, "orders");
        SemanticTable orphan = model(200L, BINDING_B, "customers");

        given(tableRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).willReturn(List.of(fromA, orphan));
        given(universeService.dbConnectionForBinding(BINDING_A))
                .willReturn(Optional.of(DbSource.builder().id(CONNECTION_A).build()));
        given(universeService.dbConnectionForBinding(BINDING_B)).willReturn(Optional.empty());
        given(columnRepository.findByVersionIdAndTableIdOrderByNameAsc(VERSION_ID, 100L)).willReturn(List.of(element(100L, "order_id")));
        given(informationSchemaService.getColumns(CONNECTION_A, "orders", "public"))
                .willReturn(List.of(column("order_id")));

        SchemaSyncResult result = schemaSyncService.syncCheck(VERSION_ID);

        assertThat(result.getTables()).hasSize(2);
        assertThat(result.getTables().get(0).getError()).isNull();
        assertThat(result.getTables().get(1).getError()).isNotNull();
        assertThat(result.getTotalRemovedColumns())
                .as("소스를 못 짚은 것은 '컬럼이 사라졌다'가 아니다")
                .isZero();
    }

    @Test
    @DisplayName("컬럼이 빈 목록으로 온 model 은 사라진 컬럼 없이 error 로 남는다")
    void emptyColumnRead_isNotEveryColumnRemoved() {
        SemanticTable invisible = model(100L, BINDING_A, "orders");

        given(tableRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).willReturn(List.of(invisible));
        given(universeService.dbConnectionForBinding(BINDING_A))
                .willReturn(Optional.of(DbSource.builder().id(CONNECTION_A).build()));
        // lenient: 대조를 건너뛰면 element 를 읽지 않는다 — 그래도 element 가 있어야 "전부 사라짐"이 셀 거리가 생긴다.
        lenient().when(columnRepository.findByVersionIdAndTableIdOrderByNameAsc(VERSION_ID, 100L))
                .thenReturn(List.of(element(100L, "order_id"), element(100L, "amount")));
        given(informationSchemaService.getColumns(CONNECTION_A, "orders", "public")).willReturn(List.of());

        SchemaSyncResult result = schemaSyncService.syncCheck(VERSION_ID);

        assertThat(result.getTotalRemovedActive())
                .as("권한 회수·이름 변경으로 안 보이는 테이블도 빈 목록으로 온다")
                .isZero();
        assertThat(result.getTables().get(0).getError()).isNotNull();
        assertThat(result.getTables().get(0).getRemovedColumns()).isEmpty();
    }

    @Test
    @DisplayName("연결이 읽지 않는 catalog 의 model 은 대조하지 않고 error 로 남는다")
    void otherCatalog_isNotCompared() {
        SemanticTable otherCatalog = model(100L, BINDING_A, "orders");
        ReflectionTestUtils.setField(otherCatalog, "dbName", "archive_db");

        given(tableRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).willReturn(List.of(otherCatalog));
        given(universeService.dbConnectionForBinding(BINDING_A))
                .willReturn(Optional.of(DbSource.builder().id(CONNECTION_A).build()));

        SchemaSyncResult result = schemaSyncService.syncCheck(VERSION_ID);

        assertThat(result.getTotalRemovedColumns()).isZero();
        assertThat(result.getTotalNewColumns()).isZero();
        assertThat(result.getTables().get(0).getError()).isNotNull();
    }

    @Test
    @DisplayName("model 의 catalog 가 직결 JDBC 연결의 database 와 같으면 대조한다")
    void catalogEqualToJdbcDatabase_isCompared() {
        SemanticTable sameCatalog = model(100L, BINDING_A, "orders");
        ReflectionTestUtils.setField(sameCatalog, "dbName", "Sales_DB");

        given(tableRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).willReturn(List.of(sameCatalog));
        given(universeService.dbConnectionForBinding(BINDING_A))
                .willReturn(Optional.of(DbSource.builder().id(CONNECTION_A)
                        .dbType(DbType.POSTGRESQL).connectionType(ConnectionType.JDBC)
                        .databaseName("sales_db").build()));
        given(columnRepository.findByVersionIdAndTableIdOrderByNameAsc(VERSION_ID, 100L)).willReturn(List.of(element(100L, "order_id")));
        given(informationSchemaService.getColumns(CONNECTION_A, "orders", "public"))
                .willReturn(List.of(column("order_id")));

        SchemaSyncResult result = schemaSyncService.syncCheck(VERSION_ID);

        assertThat(result.getTables().get(0).getError()).isNull();
        assertThat(result.getTotalRemovedColumns()).isZero();
    }

    private SemanticTable model(Long tableId, Long bindingId, String tableName) {
        SemanticTable model = SemanticTable.builder()
                .versionId(VERSION_ID)
                .universeSourceId(bindingId)
                .name(tableName + "_" + bindingId)
                .tableName(tableName)
                .schemaName("public")
                .build();
        ReflectionTestUtils.setField(model, "tableId", tableId);
        return model;
    }

    private SemanticColumn element(Long tableId, String column) {
        return SemanticColumn.builder()
                .versionId(VERSION_ID)
               .tableId(tableId)
                .name(column)
                .visibility(ColumnVisibility.INCLUDED)
                .type("number")
                .column(column)
                .build();
    }

    private DbColumnMetadataDto column(String name) {
        return DbColumnMetadataDto.builder()
                .columnName(name).dataType("int").mappedType("number").build();
    }
}
