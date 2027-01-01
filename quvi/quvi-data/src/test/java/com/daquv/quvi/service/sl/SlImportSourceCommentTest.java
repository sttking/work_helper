package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.io.SlImportService;
import com.daquv.quvi.dto.introspection.DbColumnMetadataDto;
import com.daquv.quvi.service.agentcustomcontext.SemanticContexts;
import com.daquv.quvi.dto.introspection.DbTableMetadataDto;
import com.daquv.quvi.dto.sl.SlImportPreviewDto;
import com.daquv.quvi.dto.sl.SlImportRequest;
import com.daquv.quvi.dto.sl.SlImportResultDto;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticJoinRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.introspection.InformationSchemaService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.sl.TableSourceCommentHelper.SourceComments;
import com.daquv.quvi.dto.universe.UniverseSourceDto;
import com.daquv.quvi.service.sl.drift.DriftDetector;
import com.daquv.quvi.service.sl.drift.DriftFlag;
import com.daquv.quvi.service.sl.drift.DriftKind;
import org.springframework.test.util.ReflectionTestUtils;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.daquv.quvi.service.sl.SlTestFixtures.UNIVERSE_SOURCE_ID;
import static com.daquv.quvi.service.sl.SlTestFixtures.VERSION_ID;
import static com.daquv.quvi.service.sl.SlTestFixtures.createColumn;
import static com.daquv.quvi.service.sl.SlTestFixtures.createTable;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — import-from-db 는 자기가 본 DB comment 원문을 model 마다 기록하고(source comment),
 *          다음 import 에서 그 기록과 지금 DB 의 comment 가 다르면 comment drift 로 보고한다.
 *          잠그는 주장:
 *            - 기록이 없는 model 은 drift 를 내지 않고 조용히 채운다 — 첫 기록은 기준점이지 변경이 아니다.
 *            - preview 는 항목마다 이전 comment·지금 comment·현재 description 을 나란히 내고,
 *              comment 만 바뀐 테이블도 UPDATE 로 분류한다.
 *            - 실행은 source comment 만 지금 값으로 옮기고 description 은 건드리지 않는다.
 *            - 새 컬럼은 comment 변경으로 세지 않는다.
 *            - table·column comment 조회가 실패하면 기록된 값을 "지워졌다"로 읽지 않고, 못 읽은 comment 로 기준점을 세우지 않는다.
 *            - 그래서 Drift Watch 의 comment 바뀜을 "유지(keep)" 로 닫는 길은 그 table 을 다시 가져오기다 — 다음 읽기는
 *              표시를 내지 않고 description 은 그대로다.
 *
 * Rule: SL-I63, SL-I68
 */
@DisplayName("import-from-db — source comment 기록과 comment drift 검출")
class SlImportSourceCommentTest {

    private static final Long MODEL_ID = 10L;
    private static final String TABLE = "ORDERS";

    private final InformationSchemaService introspectionService = mock(InformationSchemaService.class);
    private final SemanticTableRepository tableRepository = mock(SemanticTableRepository.class);
    private final SemanticColumnRepository columnRepository = mock(SemanticColumnRepository.class);
    private final ColumnDescriptionHelper columnDescriptionHelper = mock(ColumnDescriptionHelper.class);
    private final LayerVersionRepository layerVersionRepository = mock(LayerVersionRepository.class);
    private final UniverseService universeService = mock(UniverseService.class);

    private final Map<String, String> textStore = new HashMap<>();
    private final TableSourceCommentHelper sourceCommentHelper =
            new TableSourceCommentHelper(inMemoryTextStore(), new ObjectMapper());

    private final SemanticTablePhysicalTables physicalTables = mock(SemanticTablePhysicalTables.class);

    private final SlImportService service = new SlImportService(
            introspectionService, tableRepository, columnRepository, mock(SlCascadeService.class),
            columnDescriptionHelper, sourceCommentHelper, layerVersionRepository, universeService,
            mock(VersionWriteGuard.class), mock(ApplicationEventPublisher.class), physicalTables,
            mock(SemanticExpressionRepository.class), mock(SemanticJoinRepository.class),
            mock(SemanticContexts.class), mock(DbSourceService.class),
            mock(PlatformTransactionManager.class));

    private final SlImportRequest request = new SlImportRequest(1L, List.of(TABLE), "public", "mydb");
    private SemanticTable model;
    private SemanticColumn orderId;

    @BeforeEach
    void existingTableWithOneColumn() {
        when(layerVersionRepository.findById(VERSION_ID))
                .thenReturn(Optional.of(LayerVersion.builder().universeId(900L).build()));
        when(universeService.universeSourceIdFor(eq(900L), anyLong())).thenReturn(UNIVERSE_SOURCE_ID);

        model = createTable(MODEL_ID, VERSION_ID, TABLE, TABLE);
        ReflectionTestUtils.setField(model, "schemaName", "public");
        when(physicalTables.find(VERSION_ID, UNIVERSE_SOURCE_ID, "mydb", "public", TABLE))
                .thenReturn(Optional.of(model));
        orderId = createColumn(1L, MODEL_ID, "ORDER_ID", "ORDER_ID");
        orderId.setDescription("주문을 식별하는 번호");
        when(columnRepository.findByVersionIdAndTableIdOrderByNameAsc(VERSION_ID, MODEL_ID))
                .thenReturn(List.of(orderId));
        when(columnRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    @DisplayName("기록이 없는 model 의 첫 재import 는 변경을 보고하지 않고 기준점만 세운다")
    void untrackedTable_recordsBaselineSilently() {
        dbHas("주문", column("ORDER_ID", "주문 번호"));

        SlImportPreviewDto preview = service.previewImport(VERSION_ID, request);
        assertThat(preview.getTables().get(0).getCommentChanges()).isEmpty();
        assertThat(preview.getSummary().getUntrackedTables())
                .as("다른 변경이 없어도 기준점을 세우는 것은 import 할 일이다").isEqualTo(1);
        SlImportResultDto result = service.importFromDb(VERSION_ID, request);

        assertThat(result.getCommentsChanged()).isZero();
        assertThat(sourceCommentHelper.read(VERSION_ID, MODEL_ID))
                .contains(new SourceComments("주문", Map.of("ORDER_ID", "주문 번호")));
    }

    @Test
    @DisplayName("comment 만 바뀐 테이블은 UPDATE 이고, preview 가 이전·지금 comment 와 description 을 나란히 낸다")
    void changedComment_isPreviewedBesideDescription() {
        sourceCommentHelper.write(VERSION_ID, MODEL_ID, new SourceComments("주문", Map.of("ORDER_ID", "주문 번호")));
        dbHas("주문", column("ORDER_ID", "주문 번호 (2026 부터 취소 건 포함)"));

        SlImportPreviewDto preview = service.previewImport(VERSION_ID, request);

        SlImportPreviewDto.TablePreview table = preview.getTables().get(0);
        assertThat(table.getStatus()).isEqualTo("UPDATE");
        assertThat(preview.getSummary().getCommentChanges()).isEqualTo(1);
        assertThat(table.getCommentChanges()).singleElement().satisfies(change -> {
            assertThat(change.getColumnName()).isEqualTo("ORDER_ID");
            assertThat(change.getPreviousComment()).isEqualTo("주문 번호");
            assertThat(change.getCurrentComment()).isEqualTo("주문 번호 (2026 부터 취소 건 포함)");
            assertThat(change.getDescription()).isEqualTo("주문을 식별하는 번호");
        });
    }

    @Test
    @DisplayName("실행은 기록만 지금 값으로 옮기고 description 은 그대로 둔다")
    void execution_movesRecordAndLeavesDescription() {
        sourceCommentHelper.write(VERSION_ID, MODEL_ID, new SourceComments("주문", Map.of("ORDER_ID", "주문 번호")));
        dbHas("주문 원장", column("ORDER_ID", null));

        SlImportResultDto result = service.importFromDb(VERSION_ID, request);

        assertThat(result.getCommentsChanged()).as("table comment 변경 + column comment 삭제").isEqualTo(2);
        assertThat(sourceCommentHelper.read(VERSION_ID, MODEL_ID)).contains(new SourceComments("주문 원장", Map.of()));
        assertThat(orderId.getDescription()).isEqualTo("주문을 식별하는 번호");
        assertThat(service.previewImport(VERSION_ID, request).getTables().get(0).getStatus())
                .as("옮긴 뒤에는 같은 변경을 다시 보고하지 않는다").isEqualTo("UNCHANGED");
    }

    @Test
    @DisplayName("새 컬럼은 comment 변경으로 세지 않는다")
    void newColumn_isNotACommentChange() {
        sourceCommentHelper.write(VERSION_ID, MODEL_ID, new SourceComments("주문", Map.of("ORDER_ID", "주문 번호")));
        dbHas("주문", column("ORDER_ID", "주문 번호"), column("AMOUNT", "금액(원)"));

        SlImportPreviewDto.TablePreview table = service.previewImport(VERSION_ID, request).getTables().get(0);
        SlImportResultDto result = service.importFromDb(VERSION_ID, request);

        assertThat(table.getCommentChanges()).isEmpty();
        assertThat(result.getCommentsChanged()).isZero();
        assertThat(sourceCommentHelper.read(VERSION_ID, MODEL_ID).orElseThrow().columnComment("amount"))
                .as("새 컬럼의 comment 도 기준점에 들어간다").isEqualTo("금액(원)");
    }

    @Test
    @DisplayName("table comment 조회가 실패하면 기록된 table comment 를 지워진 것으로 읽지 않는다")
    void failedTableLookup_keepsRecordedTableComment() {
        sourceCommentHelper.write(VERSION_ID, MODEL_ID, new SourceComments("주문", Map.of("ORDER_ID", "주문 번호")));
        when(introspectionService.getColumns(1L, TABLE, "public")).thenReturn(List.of(column("ORDER_ID", "주문 번호")));
        when(introspectionService.getTables(1L, "public")).thenThrow(new IllegalStateException("권한 없음"));

        SlImportPreviewDto.TablePreview table = service.previewImport(VERSION_ID, request).getTables().get(0);
        service.importFromDb(VERSION_ID, request);

        assertThat(table.getCommentChanges()).isEmpty();
        assertThat(sourceCommentHelper.read(VERSION_ID, MODEL_ID).orElseThrow().table()).isEqualTo("주문");
    }

    @Test
    @DisplayName("목록은 읽히고 comment 조회만 실패하면 기록된 table·column comment 를 그대로 둔다")
    void failedCommentQuery_keepsRecordedComments() {
        SourceComments before = new SourceComments("주문", Map.of("ORDER_ID", "주문 번호"));
        sourceCommentHelper.write(VERSION_ID, MODEL_ID, before);
        dbCommentsUnread(true, true);

        SlImportPreviewDto.TablePreview table = service.previewImport(VERSION_ID, request).getTables().get(0);
        SlImportResultDto result = service.importFromDb(VERSION_ID, request);

        assertThat(table.getStatus()).isEqualTo("UNCHANGED");
        assertThat(result.getCommentsChanged()).isZero();
        assertThat(sourceCommentHelper.read(VERSION_ID, MODEL_ID)).contains(before);
    }

    @ParameterizedTest
    @CsvSource({"true,false", "false,true"})
    @DisplayName("기록이 없을 때 table 이나 column comment 를 못 읽었으면 기준점을 세우지 않는다")
    void failedCommentQuery_setsNoBaseline(boolean tableUnread, boolean columnUnread) {
        dbCommentsUnread(tableUnread, columnUnread);

        SlImportPreviewDto.TablePreview table = service.previewImport(VERSION_ID, request).getTables().get(0);
        service.importFromDb(VERSION_ID, request);

        assertThat(table.isCommentTrackingStarts()).isFalse();
        assertThat(sourceCommentHelper.read(VERSION_ID, MODEL_ID)).isEmpty();
    }

    @Test
    @DisplayName("새로 만드는 semantic table 도 comment 를 못 읽었으면 기준점을 세우지 않는다")
    void failedCommentQuery_setsNoBaselineOnANewTable() {
        when(physicalTables.find(VERSION_ID, UNIVERSE_SOURCE_ID, "mydb", "public", TABLE)).thenReturn(Optional.empty());
        when(tableRepository.saveAndFlush(any())).thenReturn(model);
        dbCommentsUnread(true, true);

        assertThat(service.importFromDb(VERSION_ID, request).getTablesCreated()).isEqualTo(1);

        assertThat(sourceCommentHelper.read(VERSION_ID, MODEL_ID)).isEmpty();
    }

    @Test
    @DisplayName("keep — 다시 가져오기만으로 Drift Watch 의 comment 바뀜이 닫히고 description 은 그대로다")
    void keep_reimportClosesTheCommentDriftAndLeavesTheDescription() {
        sourceCommentHelper.write(VERSION_ID, MODEL_ID, new SourceComments("주문", Map.of("ORDER_ID", "주문 번호")));
        dbHas("주문", column("ORDER_ID", "주문 번호 (2026 부터 취소 건 포함)"));
        assertThat(driftWatchSees()).extracting(DriftFlag::getKind, DriftFlag::getColumn)
                .containsExactly(tuple(DriftKind.COMMENT_CHANGED, "ORDER_ID"));

        service.importFromDb(VERSION_ID, request);

        assertThat(driftWatchSees()).isEmpty();
        assertThat(orderId.getDescription()).isEqualTo("주문을 식별하는 번호");
    }

    private List<DriftFlag> driftWatchSees() {
        UniverseSourceDto source = UniverseSourceDto.builder()
                .universeSourceId(UNIVERSE_SOURCE_ID).dbConnectionId(1L).connectionType("JDBC").build();
        return new DriftDetector(introspectionService).observe(source, List.of(model), Map.of(MODEL_ID, List.of(orderId)),
                m -> sourceCommentHelper.read(VERSION_ID, m.getTableId()), LocalDateTime.of(2026, 12, 5, 3, 0)).observed();
    }

    private void dbHas(String tableComment, DbColumnMetadataDto... columns) {
        when(introspectionService.getColumns(1L, TABLE, "public")).thenReturn(List.of(columns));
        when(introspectionService.getTables(1L, "public")).thenReturn(List.of(
                DbTableMetadataDto.builder().tableName(TABLE).comment(tableComment).build()));
    }

    private void dbCommentsUnread(boolean table, boolean column) {
        when(introspectionService.getColumns(1L, TABLE, "public")).thenReturn(List.of(DbColumnMetadataDto.builder()
                .columnName("ORDER_ID").mappedType("STRING").commentUnread(column).build()));
        when(introspectionService.getTables(1L, "public")).thenReturn(List.of(
                DbTableMetadataDto.builder().tableName(TABLE).commentUnread(table).build()));
    }

    private static DbColumnMetadataDto column(String name, String comment) {
        return DbColumnMetadataDto.builder().columnName(name).mappedType("STRING").comment(comment).build();
    }

    // text_store 의 쓰기=교체·읽기 계약만 흉내 낸다 — 이 테스트가 보는 것은 import 정책이지 저장소가 아니다.
    private TextStoreService inMemoryTextStore() {
        TextStoreService store = mock(TextStoreService.class);
        doAnswer(inv -> textStore.put(inv.getArgument(1), inv.getArgument(3)))
                .when(store).write(eq(TextStoreEntityType.GRAPH_TABLE), anyString(), anyString(), anyString());
        when(store.read(eq(TextStoreEntityType.GRAPH_TABLE), anyString(), anyString()))
                .thenAnswer(inv -> textStore.get(inv.<String>getArgument(1)));
        return store;
    }
}
