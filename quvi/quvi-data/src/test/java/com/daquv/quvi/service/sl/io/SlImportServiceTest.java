package com.daquv.quvi.service.sl.io;

import com.daquv.quvi.service.sl.SemanticTablePhysicalTables;
import com.daquv.quvi.service.sl.SlCascadeService;
import com.daquv.quvi.service.sl.TableSourceCommentHelper;
import com.daquv.quvi.service.sl.VersionWriteGuard;
import com.daquv.quvi.dto.sl.SlImportPreviewDto;
import com.daquv.quvi.service.agentcustomcontext.SemanticContexts;
import com.daquv.quvi.dto.sl.SlImportRequest;
import com.daquv.quvi.dto.sl.SlImportResultDto;
import com.daquv.quvi.dto.introspection.DbColumnMetadataDto;
import com.daquv.quvi.dto.introspection.DbTableMetadataDto;
import com.daquv.quvi.service.event.SemanticCacheEvents;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticExpression;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticJoinRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.entity.LayerVersion;
import org.junit.jupiter.api.BeforeEach;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.introspection.InformationSchemaService;
import com.daquv.quvi.entity.DbSource;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.daquv.quvi.service.sl.SlTestFixtures.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.lenient;

/**
 * Purpose: invariant — `SlImportService.importFromDb` 의 DB introspection → SL 동기화 contract
 *          (import-from-db 정책).
 *          잠그는 invariant (24건):
 *            (1) 새 model 생성 시 `tableName` 원본이 model `name` 으로 채워짐
 *                (LLM 가 자연어로 보이는 이름 자동 가공 안 함 — 운영자 수동 편집 영역).
 *            (2) 새 element 생성 시 `column` 원본이 element `name` 으로 그대로 (1) 과 동일 정책.
 *                **표기(case) 도 변환하지 않는다** — 저장값은 DB 원본이고 정규화는 비교 축에만
 *                산다. 소문자로 눕히면 quoted identifier 를 쓰는 DB 에서 없는 컬럼이 된다.
 *            (3) **모든 import 컬럼 → `INCLUDED` 분류** (이전 자동 dimension/measure 분류 폐기).
 *            (4) 이미 존재하는 model → 새 컬럼만 ADD (기존 element 유지). idempotent re-import.
 *            (5) 기존 expr 과 같은 컬럼 → skip (중복 추가 차단).
 *            (6) 여러 table 한 번에 import.
 *            (7) **DEPRECATED drift detection**: import 한 table 에서 사라진 컬럼의 element 는
 *                `DEPRECATED` 로 전환. lifecycle 의 핵심 — 운영자가 DB schema 변경 인지 가능.
 *            (8) 이미 DEPRECATED 인 element 는 재처리 안 함 (no-op).
 *            (9) 물리 컬럼 없는 derived element (expression 기반) 는 drift 검사에서 제외.
 *           (10) **EXCLUDED 도 컬럼 사라지면 DEPRECATED** (EXCLUDED 가 schema drift 면제 아님).
 *                단 dependent 는 지우지도 미리보기에서 세지도 않는다 — 제외될 때 이미 떠났다.
 *           (11) DEPRECATED 전환 시 dependent expression cascade — EvalCase 는 미변경 (cascade
 *                대상 비대칭).
 *           (12) `previewImport` — sale element + cascade 영향 카운트 노출 (운영자 confirm 전 UI).
 *           (13-17) **Table comment → model.description** propagation:
 *                  - 신규 model → DB comment 그대로
 *                  - 기존 model → comment 로 덮어쓰지 *않음* (운영자 수동 편집 보존)
 *                  - `introspection.getTables` 실패 → description 없이 import 계속 (graceful)
 *                  - 4000자 초과 → 4000자로 truncate (DB 컬럼 길이 보호)
 *                  - previewImport 도 동일하게 description 채움
 *           (18) 결과 DTO 의 count (added / deprecated 등) 정확.
 *           (19) **import 후 `VersionChanged(versionId)` 발행** — import 는 versionId 를 그 자리에서
 *                갱신하므로 warmed retriever 색인이 stale 된다. SemanticCacheInvalidator 가 수신해
 *                무효화하도록 이벤트를 발행해야 한다. import 는 항상 branch(:47
 *                guard)라 sweep 이 아니라 surgical VersionChanged.
 *           (20) **컬럼을 하나도 못 읽으면 drift 가 아니라 실패다** — model 조회만 대소문자를
 *                무시하므로 DB 의 `ORDERS` 에 `orders` 를 넘기면 model 은 찾히고 컬럼 조회만 빈
 *                리스트가 된다. 그 빈 결과를 drift 로 읽으면 멀쩡한 model 의 전 컬럼이 DEPRECATED
 *                가 되고 dependent expression/join/context 까지 cascade 삭제된다.
 *                미리보기도 같은 테이블을 거절한다 — 가져오기가 하지 않을 DEPRECATED·cascade 를 보이지 않게.
 *           (21) 새 model 의 이름(= tableName)이 Expression·Join 이름과 같으면 등록하지 않는다 —
 *                {@code [[이름]]} 인용이 테이블과 섞인다.
 *           (22) 거부 메시지는 소스를 연결 좌표 한 줄로, Universe 를 이름으로 부른다 — 운영자 화면 어디에도
 *                없는 binding·연결·Universe id 를 내보이지 않는다.
 *           (23) 새 model 도 컬럼을 하나도 못 읽으면 만들지 않는다 — 요청 표기 그대로 빈 model 이 남으면
 *                다음 가져오기가 대소문자를 접어 그것을 찾고 컬럼만 붙여, DB 에 없는 표기가 끝내 남는다.
 *           (24) 새 model 의 tableName 은 카탈로그 표기다 — 컬럼 조회가 대소문자를 접어 읽었어도 요청 표기를
 *                저장하면 quoted identifier DB 에서 없는 테이블이 된다.
 *
 * Rule: SL-I1, SL-I4, SL-I10, SL-I11, SL-I21, SL-I41, SL-I56, SL-I59, SL-I60, SL-I61, SL-I62, SL-C11
 */
@ExtendWith(MockitoExtension.class)
class SlImportServiceTest {

    @Mock
    private InformationSchemaService introspectionService;

    @Mock
    private SemanticTableRepository tableRepository;

    @Mock
    private SemanticColumnRepository columnRepository;

    @Mock
    private SlCascadeService cascadeService;

    @Mock
    private LayerVersionRepository layerVersionRepository;

    @Mock
    private UniverseService universeService;

    @Mock
    private VersionWriteGuard versionWriteGuard;

    @Mock
    private ApplicationEventPublisher eventPublisher;

    @Mock
    private TableSourceCommentHelper tableSourceCommentHelper;

    @Mock
    private SemanticTablePhysicalTables physicalTables;

    @Mock
    private SemanticExpressionRepository expressionRepository;

    @Mock
    private SemanticJoinRepository joinRepository;

    @Mock private SemanticContexts semanticContexts;


    @Mock private DbSourceService dbConnectionService;

    @Mock private PlatformTransactionManager transactionManager;

    @InjectMocks
    private SlImportService service;

    /**
     * 좌표 유도(version → Universe → binding)는 이 테스트가 잠그는 대상이 아니다 — 여기서는 그
     * 유도가 성공했다고 두고 import 정책만 본다. 유도 자체는 통합 테스트가 실물로 확인한다.
     */
    @BeforeEach
    void stubSourceCoordinate() {
        lenient().when(layerVersionRepository.findById(VERSION_ID))
                .thenReturn(Optional.of(LayerVersion.builder().universeId(UNIVERSE_ID).build()));
        lenient().when(universeService.universeSourceIdFor(eq(UNIVERSE_ID), anyLong()))
                .thenReturn(UNIVERSE_SOURCE_ID);
    }

    private static final Long UNIVERSE_ID = 900L;

    // ========== importFromDb ==========

    @Test
    @DisplayName("새 테이블 import 시 tableName 원본이 모델 name 으로 채워진다")
    void importFromDb_createsNewTable() {
        // Given
        SlImportRequest request = new SlImportRequest(1L, List.of("order_items"), "public", "mydb");
        when(physicalTables.find(eq(VERSION_ID), eq(UNIVERSE_SOURCE_ID), any(), any(), eq("order_items")))
                .thenReturn(Optional.empty());
        when(introspectionService.getColumns(1L, "order_items", "public"))
                .thenReturn(List.of(idColumn()));
        when(tableRepository.saveAndFlush(any())).thenAnswer(inv -> {
            SemanticTable m = inv.getArgument(0);
            ReflectionTestUtils.setField(m, "tableId", 10L);
            return m;
        });

        // When
        SlImportResultDto result = service.importFromDb(VERSION_ID, request);

        // Then
        ArgumentCaptor<SemanticTable> captor = ArgumentCaptor.forClass(SemanticTable.class);
        verify(tableRepository).saveAndFlush(captor.capture());
        assertThat(captor.getValue().getName()).isEqualTo("order_items");
        assertThat(result.getTablesCreated()).isEqualTo(1);
    }

    @Test
    @DisplayName("다른 소스가 이미 그 이름을 쓰고 있으면 wrapping 없이는 등록되지 않는다")
    void importFromDb_physicalNameTakenByAnotherSource_rejected() {
        // Given: DbSource 2 에서 orders 를 가져오려는데, DbSource 1 의 model 이 이미 논리 이름 'orders' 를 쓴다.
        //        새 model 의 이름은 tableName 에서 유도되므로 그대로 두면 핸들이 겹친다.
        SlImportRequest request = new SlImportRequest(2L, List.of("orders"), "public", null);
        when(physicalTables.find(eq(VERSION_ID), eq(UNIVERSE_SOURCE_ID), any(), any(), eq("orders")))
                .thenReturn(Optional.empty());
        when(introspectionService.getColumns(2L, "orders", "public")).thenReturn(List.of());
        when(tableRepository.findAllByVersionIdAndNameIgnoreCase(VERSION_ID, "orders"))
                .thenReturn(List.of(createTable(1L, "orders", "orders")));

        // When / Then
        assertThatThrownBy(() -> service.importFromDb(VERSION_ID, request))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("orders");
        verify(tableRepository, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("이름이 겹친 쪽의 소스는 binding id 가 아니라 연결 좌표 한 줄로 불린다")
    void importFromDb_nameTaken_namesHolderSourceByCoordinates() {
        SlImportRequest request = new SlImportRequest(2L, List.of("orders"), "public", null);
        when(physicalTables.find(eq(VERSION_ID), eq(UNIVERSE_SOURCE_ID), any(), any(), eq("orders")))
                .thenReturn(Optional.empty());
        when(introspectionService.getColumns(2L, "orders", "public")).thenReturn(List.of());
        when(tableRepository.findAllByVersionIdAndNameIgnoreCase(VERSION_ID, "orders"))
                .thenReturn(List.of(createTableFull(1L, VERSION_ID, "orders", null, null, "sales", "orders")));
        when(universeService.dbConnectionForBinding(UNIVERSE_SOURCE_ID))
                .thenReturn(Optional.of(DbSource.builder().id(1L).build()));
        when(dbConnectionService.labelsByConnectionId())
                .thenReturn(Map.of(1L, "postgresql://db1:6543/acme", 2L, "postgresql://db2:6543/acme"));

        assertThatThrownBy(() -> service.importFromDb(VERSION_ID, request))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("DB Source postgresql://db1:6543/acme schema sales 의 Semantic Table 'orders'")
                .message().doesNotContain(String.valueOf(UNIVERSE_SOURCE_ID));
    }

    @Test
    @DisplayName("Universe 가 묶지 않은 DB Source 의 거부는 연결 좌표와 Universe 이름으로 말한다 — 내부 id 가 아니라")
    void importFromDb_unboundSource_namesSourceAndUniverseByWhatTheScreenShows() {
        SlImportRequest request = new SlImportRequest(7L, List.of("orders"), "public", null);
        when(universeService.universeSourceIdFor(UNIVERSE_ID, 7L)).thenReturn(null);
        when(universeService.nameOf(UNIVERSE_ID)).thenReturn("Sales");
        when(dbConnectionService.labelsByConnectionId()).thenReturn(Map.of(7L, "oracle://db3:1521/acme"));

        assertThatThrownBy(() -> service.importFromDb(VERSION_ID, request))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("DB Source oracle://db3:1521/acme")
                .hasMessageContaining("Universe 'Sales'")
                .message().doesNotContain("900").doesNotContain(" 7 ");
        verify(tableRepository, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("가져올 테이블 이름이 Expression·Join 이름이면 등록되지 않는다 — [[이름]] 인용이 테이블과 섞인다")
    void importFromDb_nameOfJoin_rejected() {
        SlImportRequest request = new SlImportRequest(1L, List.of("orders_customers"), "public", null);
        when(physicalTables.find(eq(VERSION_ID), eq(UNIVERSE_SOURCE_ID), any(), any(), eq("orders_customers")))
                .thenReturn(Optional.empty());
        when(introspectionService.getColumns(1L, "orders_customers", "public")).thenReturn(List.of());
        when(joinRepository.existsByVersionIdAndNameIgnoreCase(VERSION_ID, "orders_customers")).thenReturn(true);

        assertThatThrownBy(() -> service.importFromDb(VERSION_ID, request))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("[[orders_customers]]");
        verify(tableRepository, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("대소문자만 다른 이름도 같은 핸들이라 등록되지 않는다 — DB collation 과 무관하게")
    void importFromDb_nameTakenInDifferentCase_rejected() {
        // Given: DbSource 2 의 ORDERS 를 가져오려는데, DbSource 1 의 model 이 이미 'orders' 를 쓴다.
        //        PostgreSQL·Oracle 의 이름 유일 제약은 둘을 다른 값으로 보고 통과시킨다.
        SlImportRequest request = new SlImportRequest(2L, List.of("ORDERS"), "PUBLIC", null);
        when(physicalTables.find(eq(VERSION_ID), eq(UNIVERSE_SOURCE_ID), any(), any(), eq("ORDERS")))
                .thenReturn(Optional.empty());
        when(introspectionService.getColumns(2L, "ORDERS", "PUBLIC")).thenReturn(List.of());
        when(tableRepository.findAllByVersionIdAndNameIgnoreCase(VERSION_ID, "ORDERS"))
                .thenReturn(List.of(createTable(1L, "orders", "orders")));

        // When / Then
        assertThatThrownBy(() -> service.importFromDb(VERSION_ID, request))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("'orders'");
        verify(tableRepository, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("컬럼으로부터 생성된 element 의 name 은 column 원본이 그대로 채워진다")
    void importFromDb_createsColumnsWithDerivedName() {
        // Given
        SlImportRequest request = new SlImportRequest(1L, List.of("products"), "public", null);
        DbColumnMetadataDto col = DbColumnMetadataDto.builder()
                .columnName("product_name")
                .mappedType("string")
                .build();

        when(physicalTables.find(eq(VERSION_ID), eq(UNIVERSE_SOURCE_ID), any(), any(), eq("products")))
                .thenReturn(Optional.empty());
        when(introspectionService.getColumns(1L, "products", "public"))
                .thenReturn(List.of(col));
        when(tableRepository.saveAndFlush(any())).thenAnswer(inv -> {
            SemanticTable m = inv.getArgument(0);
            ReflectionTestUtils.setField(m, "tableId", 10L);
            return m;
        });
        when(columnRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        // When
        service.importFromDb(VERSION_ID, request);

        // Then
        ArgumentCaptor<SemanticColumn> captor = ArgumentCaptor.forClass(SemanticColumn.class);
        verify(columnRepository).save(captor.capture());
        assertThat(captor.getValue().getName()).isEqualTo("product_name");
        assertThat(captor.getValue().getColumn()).isEqualTo("product_name");
        assertThat(captor.getValue().getLabel()).isEqualTo("product_name");
    }

    @Test
    @DisplayName("대문자 컬럼도 표기를 바꾸지 않고 그대로 저장한다 (새 model)")
    void importFromDb_preservesColumnCase_newTable() {
        // Given
        SlImportRequest request = new SlImportRequest(1L, List.of("ORDERS"), "public", null);
        DbColumnMetadataDto col = DbColumnMetadataDto.builder()
                .columnName("OrderDate")
                .mappedType("date")
                .build();

        when(physicalTables.find(eq(VERSION_ID), eq(UNIVERSE_SOURCE_ID), any(), any(), eq("ORDERS")))
                .thenReturn(Optional.empty());
        when(introspectionService.getColumns(1L, "ORDERS", "public"))
                .thenReturn(List.of(col));
        when(tableRepository.saveAndFlush(any())).thenAnswer(inv -> {
            SemanticTable m = inv.getArgument(0);
            ReflectionTestUtils.setField(m, "tableId", 10L);
            return m;
        });
        when(columnRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        // When
        service.importFromDb(VERSION_ID, request);

        // Then
        ArgumentCaptor<SemanticColumn> captor = ArgumentCaptor.forClass(SemanticColumn.class);
        verify(columnRepository).save(captor.capture());
        assertThat(captor.getValue().getColumn()).isEqualTo("OrderDate");
        assertThat(captor.getValue().getName()).isEqualTo("OrderDate");
    }

    @Test
    @DisplayName("기존 model 에 추가되는 대문자 컬럼도 표기를 바꾸지 않는다")
    void importFromDb_preservesColumnCase_existingTable() {
        // Given
        SlImportRequest request = new SlImportRequest(1L, List.of("orders"), "public", null);
        SemanticTable existing = createTable(1L, "Orders", "orders");
        SemanticColumn existingElem = createColumn(10L, 1L, "amount", "amount");
        DbColumnMetadataDto newCol = DbColumnMetadataDto.builder()
                .columnName("SHIP_TO").mappedType("string").build();

        when(physicalTables.find(eq(VERSION_ID), eq(UNIVERSE_SOURCE_ID), any(), any(), eq("orders")))
                .thenReturn(Optional.of(existing));
        when(introspectionService.getColumns(1L, "orders", "public"))
                .thenReturn(List.of(DbColumnMetadataDto.builder()
                        .columnName("amount").mappedType("number").build(), newCol));
        when(columnRepository.findByVersionIdAndTableIdOrderByNameAsc(anyLong(), eq(1L))).thenReturn(List.of(existingElem));
        when(columnRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        // When
        service.importFromDb(VERSION_ID, request);

        // Then
        ArgumentCaptor<SemanticColumn> captor = ArgumentCaptor.forClass(SemanticColumn.class);
        verify(columnRepository, times(1)).save(captor.capture());
        assertThat(captor.getValue().getColumn()).isEqualTo("SHIP_TO");
    }

    @Test
    @DisplayName("import된 모든 컬럼은 INCLUDED로 분류된다 (자동 분류 폐기 후)")
    void importFromDb_allColumnsBecomeIncluded() {
        // Given
        SlImportRequest request = new SlImportRequest(1L, List.of("sales"), "public", null);
        DbColumnMetadataDto intCol = DbColumnMetadataDto.builder()
                .columnName("quantity").mappedType("integer").build();
        DbColumnMetadataDto numCol = DbColumnMetadataDto.builder()
                .columnName("amount").mappedType("number").build();
        DbColumnMetadataDto strCol = DbColumnMetadataDto.builder()
                .columnName("status").mappedType("string").build();
        DbColumnMetadataDto dateCol = DbColumnMetadataDto.builder()
                .columnName("order_date").mappedType("date").build();

        when(physicalTables.find(eq(VERSION_ID), eq(UNIVERSE_SOURCE_ID), any(), any(), eq("sales")))
                .thenReturn(Optional.empty());
        when(introspectionService.getColumns(1L, "sales", "public"))
                .thenReturn(List.of(intCol, numCol, strCol, dateCol));
        when(tableRepository.saveAndFlush(any())).thenAnswer(inv -> {
            SemanticTable m = inv.getArgument(0);
            ReflectionTestUtils.setField(m, "tableId", 10L);
            return m;
        });
        when(columnRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        // When
        service.importFromDb(VERSION_ID, request);

        // Then
        ArgumentCaptor<SemanticColumn> captor = ArgumentCaptor.forClass(SemanticColumn.class);
        verify(columnRepository, times(4)).save(captor.capture());
        assertThat(captor.getAllValues()).allMatch(e -> e.getVisibility() == ColumnVisibility.INCLUDED);
    }

    @Test
    @DisplayName("이미 존재하는 모델은 새 컬럼만 추가한다")
    void importFromDb_existingTable_addsOnlyNewColumns() {
        // Given
        SlImportRequest request = new SlImportRequest(1L, List.of("orders"), "public", null);
        SemanticTable existing = createTable(1L, "Orders", "orders");

        SemanticColumn existingElem = createColumn(10L, 1L, "amount", "amount");
        DbColumnMetadataDto existingCol = DbColumnMetadataDto.builder()
                .columnName("amount").mappedType("number").build();
        DbColumnMetadataDto newCol = DbColumnMetadataDto.builder()
                .columnName("status").mappedType("string").build();

        when(physicalTables.find(eq(VERSION_ID), eq(UNIVERSE_SOURCE_ID), any(), any(), eq("orders")))
                .thenReturn(Optional.of(existing));
        when(introspectionService.getColumns(1L, "orders", "public"))
                .thenReturn(List.of(existingCol, newCol));
        when(columnRepository.findByVersionIdAndTableIdOrderByNameAsc(anyLong(), eq(1L))).thenReturn(List.of(existingElem));
        when(columnRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        // When
        SlImportResultDto result = service.importFromDb(VERSION_ID, request);

        // Then
        assertThat(result.getTablesSkipped()).isEqualTo(1);
        assertThat(result.getColumnsCreated()).isEqualTo(1);
        assertThat(result.getColumnsSkipped()).isEqualTo(1);
        verify(columnRepository, times(1)).save(any());
    }

    @Test
    @DisplayName("기존 expr과 동일한 컬럼은 건너뛴다")
    void importFromDb_existingTable_skipsExistingExprs() {
        // Given
        SlImportRequest request = new SlImportRequest(1L, List.of("orders"), "public", null);
        SemanticTable existing = createTable(1L, "Orders", "orders");
        SemanticColumn existingElem = createColumn(10L, 1L, "orderDate", "order_date");

        DbColumnMetadataDto col = DbColumnMetadataDto.builder()
                .columnName("ORDER_DATE").mappedType("date").build();

        when(physicalTables.find(eq(VERSION_ID), eq(UNIVERSE_SOURCE_ID), any(), any(), eq("orders")))
                .thenReturn(Optional.of(existing));
        when(introspectionService.getColumns(1L, "orders", "public"))
                .thenReturn(List.of(col));
        when(columnRepository.findByVersionIdAndTableIdOrderByNameAsc(anyLong(), eq(1L))).thenReturn(List.of(existingElem));

        // When
        SlImportResultDto result = service.importFromDb(VERSION_ID, request);

        // Then — "order_date" (existing expr) matches "order_date" (col lowercase)
        assertThat(result.getColumnsSkipped()).isEqualTo(1);
        assertThat(result.getColumnsCreated()).isZero();
        verify(columnRepository, never()).save(any());
    }

    @Test
    @DisplayName("여러 테이블을 한 번에 import 가능하다")
    void importFromDb_multipleTablesImport() {
        // Given
        SlImportRequest request = new SlImportRequest(1L,
                List.of("orders", "products"), "public", null);

        when(physicalTables.find(eq(VERSION_ID), eq(UNIVERSE_SOURCE_ID), any(), any(), any()))
                .thenReturn(Optional.empty());
        when(introspectionService.getColumns(eq(1L), any(), eq("public")))
                .thenReturn(List.of(idColumn()));
        when(tableRepository.saveAndFlush(any())).thenAnswer(inv -> {
            SemanticTable m = inv.getArgument(0);
            ReflectionTestUtils.setField(m, "tableId",
                    (long) m.getName().hashCode());
            return m;
        });

        // When
        SlImportResultDto result = service.importFromDb(VERSION_ID, request);

        // Then
        assertThat(result.getTablesCreated()).isEqualTo(2);
        verify(tableRepository, times(2)).saveAndFlush(any());
    }

    @Test
    @DisplayName("import 완료 후 surgical VersionChanged(versionId) 이벤트를 발행한다")
    void importFromDb_publishesVersionChanged() {
        // Given
        SlImportRequest request = new SlImportRequest(1L, List.of("orders"), "public", null);
        when(physicalTables.find(eq(VERSION_ID), eq(UNIVERSE_SOURCE_ID), any(), any(), eq("orders")))
                .thenReturn(Optional.empty());
        when(introspectionService.getColumns(1L, "orders", "public"))
                .thenReturn(List.of(idColumn()));
        when(tableRepository.saveAndFlush(any())).thenAnswer(inv -> {
            SemanticTable m = inv.getArgument(0);
            ReflectionTestUtils.setField(m, "tableId", 10L);
            return m;
        });

        // When
        service.importFromDb(VERSION_ID, request);

        // Then — versionId 를 실은 surgical 이벤트 (광역 UniverseChanged 아님)
        verify(eventPublisher).publishEvent(new SemanticCacheEvents.VersionChanged(VERSION_ID));
    }

    // ========== Drift detection (DEPRECATED transition) ==========

    @Test
    @DisplayName("imported table에 없는 컬럼의 element는 DEPRECATED로 전환된다")
    void importFromDb_missingColumn_promotesToDeprecated() {
        // Given — model has 2 elements; only one column is in DB
        SlImportRequest request = new SlImportRequest(1L, List.of("orders"), "public", null);
        SemanticTable existing = createTable(1L, "Orders", "orders");
        SemanticColumn keep = createColumn(10L, 1L, "amount",
                ColumnVisibility.INCLUDED, "number", "amount");
        SemanticColumn gone = createColumn(11L, 1L, "legacyCol",
                ColumnVisibility.INCLUDED, "string", "legacy_col");

        DbColumnMetadataDto col = DbColumnMetadataDto.builder()
                .columnName("amount").mappedType("number").build();

        when(physicalTables.find(eq(VERSION_ID), eq(UNIVERSE_SOURCE_ID), any(), any(), eq("orders")))
                .thenReturn(Optional.of(existing));
        when(introspectionService.getColumns(1L, "orders", "public"))
                .thenReturn(List.of(col));
        when(columnRepository.findByVersionIdAndTableIdOrderByNameAsc(anyLong(), eq(1L)))
                .thenReturn(List.of(keep, gone));

        // When
        SlImportResultDto result = service.importFromDb(VERSION_ID, request);

        // Then — only the missing-column element flips to DEPRECATED
        ArgumentCaptor<List<SemanticColumn>> captor = ArgumentCaptor.forClass((Class) List.class);
        verify(columnRepository).saveAll(captor.capture());
        List<SemanticColumn> saved = captor.getValue();
        assertThat(saved).hasSize(1);
        assertThat(saved.get(0).getColumnId()).isEqualTo(11L);
        assertThat(saved.get(0).getVisibility()).isEqualTo(ColumnVisibility.DEPRECATED);
        assertThat(result.getColumnsDeprecated()).isEqualTo(1);
    }

    @Test
    @DisplayName("이미 DEPRECATED인 element는 다시 처리하지 않는다")
    void importFromDb_alreadyDeprecated_skipped() {
        // Given
        SlImportRequest request = new SlImportRequest(1L, List.of("orders"), "public", null);
        SemanticTable existing = createTable(1L, "Orders", "orders");
        SemanticColumn keep = createColumn(10L, 1L, "amount",
                ColumnVisibility.INCLUDED, "number", "amount");
        SemanticColumn deprecated = createColumn(11L, 1L, "legacy",
                ColumnVisibility.DEPRECATED, "string", "legacy");
        DbColumnMetadataDto col = DbColumnMetadataDto.builder()
                .columnName("amount").mappedType("number").build();

        when(physicalTables.find(eq(VERSION_ID), eq(UNIVERSE_SOURCE_ID), any(), any(), eq("orders")))
                .thenReturn(Optional.of(existing));
        when(introspectionService.getColumns(1L, "orders", "public"))
                .thenReturn(List.of(col));
        when(columnRepository.findByVersionIdAndTableIdOrderByNameAsc(anyLong(), eq(1L)))
                .thenReturn(List.of(keep, deprecated));

        // When
        SlImportResultDto result = service.importFromDb(VERSION_ID, request);

        // Then — no save, no cascade
        verify(columnRepository, never()).saveAll(any());
        verify(cascadeService, never()).executeInactiveCascade(any());
        assertThat(result.getColumnsDeprecated()).isZero();
    }

    @Test
    @DisplayName("물리 컬럼이 없는 derived element는 drift 검사에서 제외된다")
    void importFromDb_derivedColumn_skipped() {
        // Given
        SlImportRequest request = new SlImportRequest(1L, List.of("orders"), "public", null);
        SemanticTable existing = createTable(1L, "Orders", "orders");
        SemanticColumn keep = createColumn(10L, 1L, "amount",
                ColumnVisibility.INCLUDED, "number", "amount");
        SemanticColumn derived = createColumn(11L, 1L, "totalDerived",
                ColumnVisibility.INCLUDED, "number", null);
        DbColumnMetadataDto col = DbColumnMetadataDto.builder()
                .columnName("amount").mappedType("number").build();

        when(physicalTables.find(eq(VERSION_ID), eq(UNIVERSE_SOURCE_ID), any(), any(), eq("orders")))
                .thenReturn(Optional.of(existing));
        when(introspectionService.getColumns(1L, "orders", "public"))
                .thenReturn(List.of(col));
        when(columnRepository.findByVersionIdAndTableIdOrderByNameAsc(anyLong(), eq(1L)))
                .thenReturn(List.of(keep, derived));

        // When
        SlImportResultDto result = service.importFromDb(VERSION_ID, request);

        // Then — derived element untouched
        verify(columnRepository, never()).saveAll(any());
        assertThat(result.getColumnsDeprecated()).isZero();
    }

    @Test
    @DisplayName("EXCLUDED element도 컬럼이 사라졌으면 DEPRECATED로 전환된다")
    void importFromDb_excludedMissingColumn_promotesToDeprecated() {
        // Given
        SlImportRequest request = new SlImportRequest(1L, List.of("orders"), "public", null);
        SemanticTable existing = createTable(1L, "Orders", "orders");
        SemanticColumn keep = createColumn(10L, 1L, "amount",
                ColumnVisibility.INCLUDED, "number", "amount");
        SemanticColumn excluded = createColumn(11L, 1L, "hidden",
                ColumnVisibility.EXCLUDED, "string", "hidden_col");
        DbColumnMetadataDto col = DbColumnMetadataDto.builder()
                .columnName("amount").mappedType("number").build();

        when(physicalTables.find(eq(VERSION_ID), eq(UNIVERSE_SOURCE_ID), any(), any(), eq("orders")))
                .thenReturn(Optional.of(existing));
        when(introspectionService.getColumns(1L, "orders", "public"))
                .thenReturn(List.of(col));
        when(columnRepository.findByVersionIdAndTableIdOrderByNameAsc(anyLong(), eq(1L)))
                .thenReturn(List.of(keep, excluded));

        // When
        SlImportResultDto result = service.importFromDb(VERSION_ID, request);

        // Then
        ArgumentCaptor<List<SemanticColumn>> captor = ArgumentCaptor.forClass((Class) List.class);
        verify(columnRepository).saveAll(captor.capture());
        assertThat(captor.getValue()).hasSize(1);
        assertThat(captor.getValue().get(0).getVisibility()).isEqualTo(ColumnVisibility.DEPRECATED);
        assertThat(result.getColumnsDeprecated()).isEqualTo(1);
    }

    @Test
    @DisplayName("DEPRECATED 전환 시 dependent expression cascade가 실행된다")
    void importFromDb_deprecate_executesCascade() {
        // Given
        SlImportRequest request = new SlImportRequest(1L, List.of("orders"), "public", null);
        SemanticTable existing = createTable(1L, "Orders", "orders");
        SemanticColumn keep = createColumn(10L, 1L, "amount",
                ColumnVisibility.INCLUDED, "number", "amount");
        SemanticColumn gone = createColumn(11L, 1L, "legacyCol",
                ColumnVisibility.INCLUDED, "string", "legacy_col");
        SemanticExpression dep = createExpression(20L, "total", "SUM(Orders__legacyCol)");
        SlCascadeService.InactiveCascadeImpact impact =
                new SlCascadeService.InactiveCascadeImpact(VERSION_ID, List.of(),
                        List.of(dep), List.of());
        DbColumnMetadataDto col = DbColumnMetadataDto.builder()
                .columnName("amount").mappedType("number").build();

        when(physicalTables.find(eq(VERSION_ID), eq(UNIVERSE_SOURCE_ID), any(), any(), eq("orders")))
                .thenReturn(Optional.of(existing));
        when(introspectionService.getColumns(1L, "orders", "public"))
                .thenReturn(List.of(col));
        when(columnRepository.findByVersionIdAndTableIdOrderByNameAsc(anyLong(), eq(1L)))
                .thenReturn(List.of(keep, gone));
        when(cascadeService.computeImpactsForColumns(eq(VERSION_ID), any()))
                .thenReturn(List.of(impact));

        // When
        SlImportResultDto result = service.importFromDb(VERSION_ID, request);

        // Then
        verify(cascadeService).executeInactiveCascade(impact);
        assertThat(result.getCascadeExpressions()).isEqualTo(1);
    }

    @Test
    @DisplayName("EXCLUDED 였던 semantic column 이 사라지면 DEPRECATED 로만 내리고 dependent 는 지우지 않는다")
    void importFromDb_excludedMissingColumn_cascadesNothing() {
        // Given — INCLUDED·EXCLUDED 컬럼이 함께 사라졌고, 둘 다 아직 dependent expression 이 있다
        SlImportRequest request = new SlImportRequest(1L, List.of("orders"), "public", null);
        SemanticTable existing = createTable(1L, "Orders", "orders");
        SemanticColumn keep = createColumn(10L, 1L, "amount",
                ColumnVisibility.INCLUDED, "number", "amount");
        SemanticColumn gone = createColumn(11L, 1L, "legacyCol",
                ColumnVisibility.INCLUDED, "string", "legacy_col");
        SemanticColumn hidden = createColumn(12L, 1L, "hidden",
                ColumnVisibility.EXCLUDED, "string", "hidden_col");
        Map<Long, SemanticExpression> dependentByColumnId = Map.of(
                11L, createExpression(20L, "total", "SUM(Orders__legacyCol)"),
                12L, createExpression(21L, "hiddenCount", "COUNT(Orders__hidden)"));
        DbColumnMetadataDto col = DbColumnMetadataDto.builder()
                .columnName("amount").mappedType("number").build();

        when(physicalTables.find(eq(VERSION_ID), eq(UNIVERSE_SOURCE_ID), any(), any(), eq("orders")))
                .thenReturn(Optional.of(existing));
        when(introspectionService.getColumns(1L, "orders", "public"))
                .thenReturn(List.of(col));
        when(columnRepository.findByVersionIdAndTableIdOrderByNameAsc(anyLong(), eq(1L)))
                .thenReturn(List.of(keep, gone, hidden));
        // 실물처럼, 넘겨받은 컬럼마다 그 dependent 를 돌려준다
        when(cascadeService.computeImpactsForColumns(eq(VERSION_ID), any())).thenAnswer(inv -> {
            Map<SemanticTable, List<SemanticColumn>> byTable = inv.getArgument(1);
            return byTable.values().stream()
                    .map(columns -> new SlCascadeService.InactiveCascadeImpact(VERSION_ID, columns,
                            columns.stream().map(c -> dependentByColumnId.get(c.getColumnId())).toList(),
                            List.of()))
                    .toList();
        });

        // When
        SlImportResultDto result = service.importFromDb(VERSION_ID, request);

        // Then — 둘 다 DEPRECATED 지만 지워지는 dependent 는 INCLUDED 였던 컬럼의 것뿐이다
        assertThat(gone.getVisibility()).isEqualTo(ColumnVisibility.DEPRECATED);
        assertThat(hidden.getVisibility()).isEqualTo(ColumnVisibility.DEPRECATED);
        assertThat(result.getColumnsDeprecated()).isEqualTo(2);
        assertThat(result.getCascadeExpressions()).isEqualTo(1);
        ArgumentCaptor<SlCascadeService.InactiveCascadeImpact> executed =
                ArgumentCaptor.forClass(SlCascadeService.InactiveCascadeImpact.class);
        verify(cascadeService).executeInactiveCascade(executed.capture());
        assertThat(executed.getValue().dependentExpressions())
                .extracting(SemanticExpression::getExpressionId).containsExactly(20L);
    }

    @Test
    @DisplayName("컬럼을 하나도 못 읽으면 전 컬럼 DEPRECATED 대신 예외로 끊는다")
    void importFromDb_noColumnsRead_abortsInsteadOfDeprecatingEverything() {
        // Given — DB 의 ORDERS 에 'orders' 를 넘긴 꼴: model 은 IgnoreCase 로 찾히고 컬럼만 0개다.
        //         컬럼이 0개인 테이블은 DB 에 존재할 수 없으므로 이건 drift 가 아니라 조회 실패다.
        SlImportRequest request = new SlImportRequest(1L, List.of("orders"), "public", null);
        SemanticTable existing = createTable(1L, "Orders", "orders");

        when(physicalTables.find(eq(VERSION_ID), eq(UNIVERSE_SOURCE_ID), any(), any(), eq("orders")))
                .thenReturn(Optional.of(existing));
        when(introspectionService.getColumns(1L, "orders", "public"))
                .thenReturn(List.of());

        // When / Then — element 는 하나도 건드리지 않고 cascade 도 돌지 않는다
        assertThatThrownBy(() -> service.importFromDb(VERSION_ID, request))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("orders");

        verify(columnRepository, never()).saveAll(any());
        verify(columnRepository, never()).save(any());
        verify(cascadeService, never()).executeInactiveCascade(any());
    }

    @Test
    @DisplayName("미리보기도 컬럼을 하나도 못 읽은 기존 테이블을 거절한다 — 일어나지 않을 전 컬럼 DEPRECATED 를 보이지 않는다")
    void previewImport_noColumnsRead_rejectedLikeImport() {
        // Given — 가져오기가 거절하는 바로 그 꼴: semantic table 은 찾히고 컬럼만 0개다
        SlImportRequest request = new SlImportRequest(1L, List.of("orders"), "public", null);
        SemanticTable existing = createTable(1L, "Orders", "orders");
        when(physicalTables.find(eq(VERSION_ID), eq(UNIVERSE_SOURCE_ID), any(), any(), eq("orders")))
                .thenReturn(Optional.of(existing));
        when(introspectionService.getColumns(1L, "orders", "public")).thenReturn(List.of());
        lenient().when(columnRepository.findByVersionIdAndTableIdOrderByNameAsc(anyLong(), eq(1L)))
                .thenReturn(List.of(createColumn(10L, 1L, "amount",
                        ColumnVisibility.INCLUDED, "number", "amount")));

        // When / Then — 미리보기는 가져오기와 같은 판정을 내린다
        assertThatThrownBy(() -> service.previewImport(VERSION_ID, request))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("orders");
    }

    @Test
    @DisplayName("새 테이블에서 컬럼을 하나도 못 읽으면 빈 semantic table 을 만들지 않고 거절한다")
    void importFromDb_newTableNoColumnsRead_rejected() {
        // Given — DB 의 ORDERS 에 'orders' 를 넘긴 꼴: 컬럼 조회가 표기 그대로라 0개다.
        SlImportRequest request = new SlImportRequest(1L, List.of("orders"), "public", null);
        when(physicalTables.find(eq(VERSION_ID), eq(UNIVERSE_SOURCE_ID), any(), any(), eq("orders")))
                .thenReturn(Optional.empty());
        when(introspectionService.getColumns(1L, "orders", "public")).thenReturn(List.of());

        // When / Then — DB 에 없는 표기의 빈 semantic table 이 남지 않는다
        assertThatThrownBy(() -> service.importFromDb(VERSION_ID, request))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("orders");

        verify(tableRepository, never()).saveAndFlush(any());
        verify(columnRepository, never()).save(any());
    }

    @Test
    @DisplayName("새 semantic table 의 tableName 은 요청 표기가 아니라 카탈로그 표기로 저장한다")
    void importFromDb_newTable_storesCatalogSpelling() {
        // Given — 'orders' 로 요청했고 컬럼 조회는 대소문자를 접어 ORDERS 를 읽었다(Oracle 이 그렇다).
        SlImportRequest request = new SlImportRequest(1L, List.of("orders"), "public", null);
        when(introspectionService.getTables(1L, "public")).thenReturn(List.of(
                DbTableMetadataDto.builder().tableName("ORDERS").tableSchema("public").build()));
        when(physicalTables.find(eq(VERSION_ID), eq(UNIVERSE_SOURCE_ID), any(), any(), eq("orders")))
                .thenReturn(Optional.empty());
        when(introspectionService.getColumns(1L, "orders", "public")).thenReturn(List.of(idColumn()));
        when(tableRepository.saveAndFlush(any())).thenAnswer(inv -> {
            SemanticTable m = inv.getArgument(0);
            ReflectionTestUtils.setField(m, "tableId", 10L);
            return m;
        });

        // When
        service.importFromDb(VERSION_ID, request);

        // Then — quoted identifier DB 에서도 실재하는 이름이다
        ArgumentCaptor<SemanticTable> captor = ArgumentCaptor.forClass(SemanticTable.class);
        verify(tableRepository).saveAndFlush(captor.capture());
        assertThat(captor.getValue().getTableName()).isEqualTo("ORDERS");
    }

    @Test
    @DisplayName("대소문자만 다른 테이블이 카탈로그에 둘이면 요청 표기와 같은 쪽으로 저장한다")
    void importFromDb_newTable_catalogHasBothSpellings_keepsExactMatch() {
        // Given — quoted identifier DB 에는 orders 와 ORDERS 가 따로 있을 수 있다
        SlImportRequest request = new SlImportRequest(1L, List.of("orders"), "public", null);
        when(introspectionService.getTables(1L, "public")).thenReturn(List.of(
                DbTableMetadataDto.builder().tableName("ORDERS").tableSchema("public").build(),
                DbTableMetadataDto.builder().tableName("orders").tableSchema("public").build()));
        when(physicalTables.find(eq(VERSION_ID), eq(UNIVERSE_SOURCE_ID), any(), any(), eq("orders")))
                .thenReturn(Optional.empty());
        when(introspectionService.getColumns(1L, "orders", "public")).thenReturn(List.of(idColumn()));
        when(tableRepository.saveAndFlush(any())).thenAnswer(inv -> {
            SemanticTable m = inv.getArgument(0);
            ReflectionTestUtils.setField(m, "tableId", 10L);
            return m;
        });

        // When
        service.importFromDb(VERSION_ID, request);

        // Then
        ArgumentCaptor<SemanticTable> captor = ArgumentCaptor.forClass(SemanticTable.class);
        verify(tableRepository).saveAndFlush(captor.capture());
        assertThat(captor.getValue().getTableName()).isEqualTo("orders");
    }

    @Test
    @DisplayName("previewImport는 sale element와 cascade 영향 카운트를 포함한다")
    void previewImport_surfacesStaleColumnsAndCascadeCounts() {
        // Given — model has 2 elements, only 1 is in DB
        SlImportRequest request = new SlImportRequest(1L, List.of("orders"), "public", null);
        SemanticTable existing = createTable(1L, "Orders", "orders");
        SemanticColumn keep = createColumn(10L, 1L, "amount",
                ColumnVisibility.INCLUDED, "number", "amount");
        SemanticColumn gone = createColumn(11L, 1L, "legacyCol",
                ColumnVisibility.INCLUDED, "string", "legacy_col");
        SemanticExpression dep = createExpression(20L, "total", "SUM(Orders__legacyCol)");

        DbColumnMetadataDto col = DbColumnMetadataDto.builder()
                .columnName("amount").mappedType("number").build();

        when(physicalTables.find(eq(VERSION_ID), eq(UNIVERSE_SOURCE_ID), any(), any(), eq("orders")))
                .thenReturn(Optional.of(existing));
        when(introspectionService.getColumns(1L, "orders", "public"))
                .thenReturn(List.of(col));
        when(columnRepository.findByVersionIdAndTableIdOrderByNameAsc(anyLong(), eq(1L)))
                .thenReturn(List.of(keep, gone));
        SlCascadeService.InactiveCascadeImpact impact = new SlCascadeService.InactiveCascadeImpact(
                VERSION_ID, List.of(gone), List.of(dep), List.of());
        when(cascadeService.computeImpactsPerColumn(eq(VERSION_ID), any()))
                .thenReturn(Map.of(1L, new SlCascadeService.ColumnImpacts(impact, Map.of(11L, impact))));

        // When
        SlImportPreviewDto preview = service.previewImport(VERSION_ID, request);

        // Then
        assertThat(preview.getSummary().getDeprecatedColumns()).isEqualTo(1);
        assertThat(preview.getSummary().getCascadeExpressions()).isEqualTo(1);
        assertThat(preview.getTables()).hasSize(1);
        SlImportPreviewDto.TablePreview tp = preview.getTables().get(0);
        assertThat(tp.getStatus()).isEqualTo("UPDATE");
        assertThat(tp.getDeprecatedColumns()).hasSize(1);
        SlImportPreviewDto.DeprecatedPreview dp = tp.getDeprecatedColumns().get(0);
        assertThat(dp.getSemanticColumnName()).isEqualTo("legacyCol");
        assertThat(dp.getColumnName()).isEqualTo("legacy_col");
        assertThat(dp.getCurrentVisibility()).isEqualTo("INCLUDED");
        assertThat(dp.getCascadeExpressions()).isEqualTo(1);
    }

    @Test
    @DisplayName("previewImport 는 EXCLUDED 였던 사라진 semantic column 의 dependent 를 세지 않는다")
    void previewImport_excludedMissingColumn_countsNoCascade() {
        // Given — EXCLUDED 컬럼만 사라졌고, 아직 그 컬럼을 쓰는 expression 이 남아 있다
        SlImportRequest request = new SlImportRequest(1L, List.of("orders"), "public", null);
        SemanticTable existing = createTable(1L, "Orders", "orders");
        SemanticColumn keep = createColumn(10L, 1L, "amount",
                ColumnVisibility.INCLUDED, "number", "amount");
        SemanticColumn hidden = createColumn(12L, 1L, "hidden",
                ColumnVisibility.EXCLUDED, "string", "hidden_col");
        SemanticExpression dep = createExpression(21L, "hiddenCount", "COUNT(Orders__hidden)");
        DbColumnMetadataDto col = DbColumnMetadataDto.builder()
                .columnName("amount").mappedType("number").build();

        when(physicalTables.find(eq(VERSION_ID), eq(UNIVERSE_SOURCE_ID), any(), any(), eq("orders")))
                .thenReturn(Optional.of(existing));
        when(introspectionService.getColumns(1L, "orders", "public"))
                .thenReturn(List.of(col));
        when(columnRepository.findByVersionIdAndTableIdOrderByNameAsc(anyLong(), eq(1L)))
                .thenReturn(List.of(keep, hidden));
        // 실물처럼, 넘겨받은 컬럼마다 그 dependent 를 센다
        lenient().when(cascadeService.computeImpactsPerColumn(eq(VERSION_ID), any())).thenAnswer(inv -> {
            Map<SemanticTable, List<SemanticColumn>> byTable = inv.getArgument(1);
            Map<Long, SlCascadeService.ColumnImpacts> result = new HashMap<>();
            byTable.forEach((table, columns) -> {
                SlCascadeService.InactiveCascadeImpact impact = new SlCascadeService.InactiveCascadeImpact(
                        VERSION_ID, columns, List.of(dep), List.of());
                Map<Long, SlCascadeService.InactiveCascadeImpact> byColumnId = new HashMap<>();
                columns.forEach(c -> byColumnId.put(c.getColumnId(), impact));
                result.put(table.getTableId(), new SlCascadeService.ColumnImpacts(impact, byColumnId));
            });
            return result;
        });

        // When
        SlImportPreviewDto preview = service.previewImport(VERSION_ID, request);

        // Then — DEPRECATED 후보로는 보이지만 cascade 수는 0 이다
        assertThat(preview.getSummary().getDeprecatedColumns()).isEqualTo(1);
        assertThat(preview.getSummary().getCascadeExpressions()).isZero();
        SlImportPreviewDto.DeprecatedPreview dp = preview.getTables().get(0).getDeprecatedColumns().get(0);
        assertThat(dp.getCurrentVisibility()).isEqualTo("EXCLUDED");
        assertThat(dp.getCascadeExpressions()).isZero();
    }

    // ========== Table comment → model description propagation ==========

    @Test
    @DisplayName("신규 모델 생성 시 DB table comment가 model description으로 propagate된다")
    void importFromDb_propagatesTableCommentToNewTableDescription() {
        // Given
        SlImportRequest request = new SlImportRequest(1L, List.of("orders"), "public", null);
        DbTableMetadataDto tableMeta = DbTableMetadataDto.builder()
                .tableName("orders")
                .tableSchema("public")
                .comment("주문 트랜잭션 마스터 테이블")
                .build();
        when(introspectionService.getTables(1L, "public")).thenReturn(List.of(tableMeta));
        when(physicalTables.find(eq(VERSION_ID), eq(UNIVERSE_SOURCE_ID), any(), any(), eq("orders")))
                .thenReturn(Optional.empty());
        when(introspectionService.getColumns(1L, "orders", "public"))
                .thenReturn(List.of(idColumn()));
        when(tableRepository.saveAndFlush(any())).thenAnswer(inv -> {
            SemanticTable m = inv.getArgument(0);
            ReflectionTestUtils.setField(m, "tableId", 10L);
            return m;
        });

        // When
        service.importFromDb(VERSION_ID, request);

        // Then
        ArgumentCaptor<SemanticTable> captor = ArgumentCaptor.forClass(SemanticTable.class);
        verify(tableRepository).saveAndFlush(captor.capture());
        assertThat(captor.getValue().getDescription()).isEqualTo("주문 트랜잭션 마스터 테이블");
    }

    @Test
    @DisplayName("기존 모델은 table comment에 의해 description이 덮어쓰여지지 않는다")
    void importFromDb_existingTable_doesNotOverwriteDescription() {
        // Given
        SlImportRequest request = new SlImportRequest(1L, List.of("orders"), "public", null);
        SemanticTable existing = createTableFull(1L, VERSION_ID, "Orders",
                "기존 설명", null, "public", "orders");
        DbTableMetadataDto tableMeta = DbTableMetadataDto.builder()
                .tableName("orders")
                .tableSchema("public")
                .comment("DB에서 새로 들어온 코멘트")
                .build();
        DbColumnMetadataDto col = DbColumnMetadataDto.builder()
                .columnName("amount").mappedType("number").build();
        when(introspectionService.getTables(1L, "public")).thenReturn(List.of(tableMeta));
        when(physicalTables.find(eq(VERSION_ID), eq(UNIVERSE_SOURCE_ID), any(), any(), eq("orders")))
                .thenReturn(Optional.of(existing));
        when(introspectionService.getColumns(1L, "orders", "public"))
                .thenReturn(List.of(col));
        when(columnRepository.findByVersionIdAndTableIdOrderByNameAsc(anyLong(), eq(1L)))
                .thenReturn(List.of(createColumn(10L, 1L, "amount",
                        ColumnVisibility.INCLUDED, "number", "amount")));

        // When
        service.importFromDb(VERSION_ID, request);

        // Then — 기존 description 그대로 유지
        assertThat(existing.getDescription()).isEqualTo("기존 설명");
        verify(tableRepository, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("introspection getTables 실패 시 description 없이 import는 계속된다")
    void importFromDb_introspectionFailure_continuesWithoutDescription() {
        // Given
        SlImportRequest request = new SlImportRequest(1L, List.of("orders"), "public", null);
        when(introspectionService.getTables(1L, "public"))
                .thenThrow(new RuntimeException("introspection failed"));
        when(physicalTables.find(eq(VERSION_ID), eq(UNIVERSE_SOURCE_ID), any(), any(), eq("orders")))
                .thenReturn(Optional.empty());
        when(introspectionService.getColumns(1L, "orders", "public"))
                .thenReturn(List.of(idColumn()));
        when(tableRepository.saveAndFlush(any())).thenAnswer(inv -> {
            SemanticTable m = inv.getArgument(0);
            ReflectionTestUtils.setField(m, "tableId", 10L);
            return m;
        });

        // When
        SlImportResultDto result = service.importFromDb(VERSION_ID, request);

        // Then
        ArgumentCaptor<SemanticTable> captor = ArgumentCaptor.forClass(SemanticTable.class);
        verify(tableRepository).saveAndFlush(captor.capture());
        assertThat(captor.getValue().getDescription()).isNull();
        assertThat(result.getTablesCreated()).isEqualTo(1);
    }

    @Test
    @DisplayName("4000자를 초과하는 table comment는 4000자로 잘려서 저장된다")
    void importFromDb_longComment_truncatedToMaxLength() {
        // Given
        SlImportRequest request = new SlImportRequest(1L, List.of("orders"), "public", null);
        String longComment = "x".repeat(5000);
        DbTableMetadataDto tableMeta = DbTableMetadataDto.builder()
                .tableName("orders")
                .tableSchema("public")
                .comment(longComment)
                .build();
        when(introspectionService.getTables(1L, "public")).thenReturn(List.of(tableMeta));
        when(physicalTables.find(eq(VERSION_ID), eq(UNIVERSE_SOURCE_ID), any(), any(), eq("orders")))
                .thenReturn(Optional.empty());
        when(introspectionService.getColumns(1L, "orders", "public"))
                .thenReturn(List.of(idColumn()));
        when(tableRepository.saveAndFlush(any())).thenAnswer(inv -> {
            SemanticTable m = inv.getArgument(0);
            ReflectionTestUtils.setField(m, "tableId", 10L);
            return m;
        });

        // When
        service.importFromDb(VERSION_ID, request);

        // Then
        ArgumentCaptor<SemanticTable> captor = ArgumentCaptor.forClass(SemanticTable.class);
        verify(tableRepository).saveAndFlush(captor.capture());
        assertThat(captor.getValue().getDescription()).hasSize(4000);
    }

    @Test
    @DisplayName("previewImport는 신규 테이블의 tableDescription을 table comment로 채운다")
    void previewImport_newTable_includesTableDescription() {
        // Given
        SlImportRequest request = new SlImportRequest(1L, List.of("orders"), "public", null);
        DbTableMetadataDto tableMeta = DbTableMetadataDto.builder()
                .tableName("orders")
                .tableSchema("public")
                .comment("주문 마스터")
                .build();
        when(introspectionService.getTables(1L, "public")).thenReturn(List.of(tableMeta));
        when(physicalTables.find(eq(VERSION_ID), eq(UNIVERSE_SOURCE_ID), any(), any(), eq("orders")))
                .thenReturn(Optional.empty());
        when(introspectionService.getColumns(1L, "orders", "public"))
                .thenReturn(List.of());

        // When
        SlImportPreviewDto preview = service.previewImport(VERSION_ID, request);

        // Then
        assertThat(preview.getTables()).hasSize(1);
        SlImportPreviewDto.TablePreview tp = preview.getTables().get(0);
        assertThat(tp.getStatus()).isEqualTo("NEW");
        assertThat(tp.getTableDescription()).isEqualTo("주문 마스터");
    }

    @Test
    @DisplayName("요청에 tableComments 가 있으면 comment 를 얻으려고 DB 를 다시 조회하지 않는다")
    void previewImport_requestComments_skipsIntrospection() {
        // Given — 화면이 목록 불러오기에서 받은 comment 를 실어 보냈다
        SlImportRequest request = new SlImportRequest(1L, List.of("orders"), "public", null,
                Map.of("orders", "주문 마스터", "other", "선택 안 한 테이블"));
        when(physicalTables.find(eq(VERSION_ID), eq(UNIVERSE_SOURCE_ID), any(), any(), eq("orders")))
                .thenReturn(Optional.empty());
        when(introspectionService.getColumns(1L, "orders", "public"))
                .thenReturn(List.of());

        // When
        SlImportPreviewDto preview = service.previewImport(VERSION_ID, request);

        // Then
        assertThat(preview.getTables().get(0).getTableDescription()).isEqualTo("주문 마스터");
        verify(introspectionService, never()).getTables(any(), any());
    }

    @Test
    @DisplayName("미리보기 직후 가져오기는 미리보기가 조회한 컬럼을 다시 쓴다")
    void importFromDb_afterPreview_reusesPreviewedColumns() {
        // Given
        SlImportRequest request = new SlImportRequest(1L, List.of("orders"), "public", null, Map.of());
        DbColumnMetadataDto col = DbColumnMetadataDto.builder()
                .columnName("amount").mappedType("number").build();
        when(physicalTables.find(eq(VERSION_ID), eq(UNIVERSE_SOURCE_ID), any(), any(), eq("orders")))
                .thenReturn(Optional.empty());
        when(introspectionService.getColumns(1L, "orders", "public")).thenReturn(List.of(col));
        when(tableRepository.saveAndFlush(any())).thenAnswer(inv -> {
            SemanticTable m = inv.getArgument(0);
            ReflectionTestUtils.setField(m, "tableId", 10L);
            return m;
        });
        when(columnRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        // When
        service.previewImport(VERSION_ID, request);
        SlImportResultDto result = service.importFromDb(VERSION_ID, request);
        service.importFromDb(VERSION_ID, request);

        // Then — 미리보기 1번 + (재사용한 가져오기 0번) + 재사용분을 비운 뒤의 가져오기 1번
        verify(introspectionService, times(2)).getColumns(1L, "orders", "public");
        assertThat(result.getColumnsCreated()).isEqualTo(1);
    }

    @Test
    @DisplayName("TTL 이 지난 미리보기 컬럼은 가져오기가 다시 쓰지 않고 DB 에 다시 묻는다")
    void importFromDb_afterPreviewTtlExpired_fetchesAgain() {
        // Given
        SlImportRequest request = new SlImportRequest(1L, List.of("orders"), "public", null, Map.of());
        DbColumnMetadataDto col = DbColumnMetadataDto.builder()
                .columnName("amount").mappedType("number").build();
        when(physicalTables.find(eq(VERSION_ID), eq(UNIVERSE_SOURCE_ID), any(), any(), eq("orders")))
                .thenReturn(Optional.empty());
        when(introspectionService.getColumns(1L, "orders", "public")).thenReturn(List.of(col));
        when(tableRepository.saveAndFlush(any())).thenAnswer(inv -> {
            SemanticTable m = inv.getArgument(0);
            ReflectionTestUtils.setField(m, "tableId", 10L);
            return m;
        });
        when(columnRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        long[] now = {0L};
        service.nanoClock = () -> now[0];

        // When
        service.previewImport(VERSION_ID, request);
        now[0] = SlImportService.PREVIEWED_COLUMNS_TTL.toNanos();
        service.importFromDb(VERSION_ID, request);

        // Then — 미리보기 1번 + 만료라 재사용하지 않은 가져오기 1번
        verify(introspectionService, times(2)).getColumns(1L, "orders", "public");
    }

    @Test
    @DisplayName("미리보기에서 컬럼을 못 읽은 테이블은 가져오기가 DB 에 다시 확인한다")
    void importFromDb_afterPreviewWithNoColumns_fetchesAgain() {
        // Given
        SlImportRequest request = new SlImportRequest(1L, List.of("orders"), "public", null, Map.of());
        when(physicalTables.find(eq(VERSION_ID), eq(UNIVERSE_SOURCE_ID), any(), any(), eq("orders")))
                .thenReturn(Optional.empty());
        when(introspectionService.getColumns(1L, "orders", "public"))
                .thenReturn(List.of())
                .thenReturn(List.of(idColumn()));
        when(tableRepository.saveAndFlush(any())).thenAnswer(inv -> {
            SemanticTable m = inv.getArgument(0);
            ReflectionTestUtils.setField(m, "tableId", 10L);
            return m;
        });

        // When
        service.previewImport(VERSION_ID, request);
        service.importFromDb(VERSION_ID, request);

        // Then
        verify(introspectionService, times(2)).getColumns(1L, "orders", "public");
    }

    @Test
    @DisplayName("결과 DTO의 count가 정확하다")
    void importFromDb_resultCountsCorrectly() {
        // Given — 1 new model with 2 columns
        SlImportRequest request = new SlImportRequest(1L, List.of("orders"), "public", null);
        DbColumnMetadataDto col1 = DbColumnMetadataDto.builder()
                .columnName("id").mappedType("integer").build();
        DbColumnMetadataDto col2 = DbColumnMetadataDto.builder()
                .columnName("name").mappedType("string").build();

        when(physicalTables.find(eq(VERSION_ID), eq(UNIVERSE_SOURCE_ID), any(), any(), eq("orders")))
                .thenReturn(Optional.empty());
        when(introspectionService.getColumns(1L, "orders", "public"))
                .thenReturn(List.of(col1, col2));
        when(tableRepository.saveAndFlush(any())).thenAnswer(inv -> {
            SemanticTable m = inv.getArgument(0);
            ReflectionTestUtils.setField(m, "tableId", 10L);
            return m;
        });
        when(columnRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        // When
        SlImportResultDto result = service.importFromDb(VERSION_ID, request);

        // Then
        assertThat(result.getTablesCreated()).isEqualTo(1);
        assertThat(result.getTablesSkipped()).isZero();
        assertThat(result.getColumnsCreated()).isEqualTo(2);
        assertThat(result.getColumnsSkipped()).isZero();
    }

    private static DbColumnMetadataDto idColumn() {
        return DbColumnMetadataDto.builder().columnName("id").mappedType("number").build();
    }
}
