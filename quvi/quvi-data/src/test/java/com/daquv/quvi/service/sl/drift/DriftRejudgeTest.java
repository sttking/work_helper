package com.daquv.quvi.service.sl.drift;

import com.daquv.quvi.fixture.UniverseConfigRows;
import com.daquv.quvi.dto.introspection.DbColumnMetadataDto;
import com.daquv.quvi.dto.introspection.DbTableMetadataDto;
import com.daquv.quvi.dto.universe.UniverseSourceDto;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.introspection.InformationSchemaService;
import com.daquv.quvi.service.sl.ColumnDescriptionHelper;
import com.daquv.quvi.service.sl.SlVersionQueryService;
import com.daquv.quvi.service.sl.TableSourceCommentHelper;
import com.daquv.quvi.service.sl.TableSourceCommentHelper.SourceComments;
import com.daquv.quvi.service.sl.branch.MainReverted;
import com.daquv.quvi.service.sl.branch.MainVersionCommitted;
import com.daquv.quvi.service.universe.UniverseSourceViewService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — a fix closes its Drift flags without waiting a period, and only against main. Import from DB
 * re-judges the tables it read with what it read: it closes a flag the DB itself took back, never one the Branch fixed
 * while main still diverges, and reads nothing more. A merge into main re-reads only the flagged Semantic Tables it
 * changed and closes what the merged main no longer diverges on; a flagged Semantic Table it deleted closes unread.
 * Neither raises a flag.
 *
 * Rule: SL-I67, SL-I68
 */
class DriftRejudgeTest {

    private static final long UNIVERSE = 7L;
    private static final long USID = 51L;
    private static final long CONNECTION = 11L;
    private static final long OLD_MAIN = 100L;
    private static final long NEW_MAIN = 200L;
    private static final long BRANCH = 300L;
    private static final LocalDateTime T0 = LocalDateTime.of(2026, 11, 1, 3, 0);

    private final InformationSchemaService introspection = mock(InformationSchemaService.class);
    private final SemanticTableRepository tables = mock(SemanticTableRepository.class);
    private final SemanticColumnRepository columns = mock(SemanticColumnRepository.class);
    private final TableSourceCommentHelper comments = mock(TableSourceCommentHelper.class);
    private final SlVersionQueryService versions = mock(SlVersionQueryService.class);
    private final Map<String, String> texts = new HashMap<>();
    private final Map<Long, LayerVersion> byId = new HashMap<>();
    private DriftWatchStore store;
    private DriftRejudge rejudge;

    @BeforeEach
    void setUp() {
        TextStoreService textStore = mock(TextStoreService.class);
        when(textStore.read(eq(TextStoreEntityType.SL_DRIFT_WATCH), anyString(), anyString()))
                .thenAnswer(inv -> texts.get(inv.getArgument(1) + "/" + inv.getArgument(2)));
        doAnswer(inv -> texts.put(inv.getArgument(1) + "/" + inv.getArgument(2), inv.getArgument(3)))
                .when(textStore).write(eq(TextStoreEntityType.SL_DRIFT_WATCH), anyString(), anyString(), anyString());
        store = new DriftWatchStore(textStore, UniverseConfigRows.inMemory(new HashMap<>()));
        store.saveSettings(UNIVERSE, new DriftWatchSettings(true, List.of()));

        for (long v : new long[]{OLD_MAIN, NEW_MAIN, BRANCH}) {
            LayerVersion version = LayerVersion.builder().build();
            ReflectionTestUtils.setField(version, "versionId", v);
            ReflectionTestUtils.setField(version, "universeId", UNIVERSE);
            byId.put(v, version);
            when(versions.findVersionById(v)).thenReturn(Optional.of(version));
        }
        UniverseSourceViewService sources = mock(UniverseSourceViewService.class);
        when(sources.dbSourcesOf(UNIVERSE)).thenReturn(List.of(UniverseSourceDto.builder().universeSourceId(USID)
                .dbConnectionId(CONNECTION).connectionType("JDBC").build()));
        UniverseRepository universes = mock(UniverseRepository.class);
        when(universes.findById(UNIVERSE)).thenReturn(Optional.of(Universe.builder().name("u").build()));

        DriftDetector detector = new DriftDetector(introspection);
        DriftWatchService service = new DriftWatchService(store, detector, versions, tables, columns,
                mock(ColumnDescriptionHelper.class), comments, sources, universes, event -> { }, 86_400_000L);
        DriftWatchRunner runner = mock(DriftWatchRunner.class);
        doAnswer(inv -> {
            ((Runnable) inv.getArgument(2)).run();
            return null;
        }).when(runner).underLease(anyString(), anyLong(), any());
        rejudge = new DriftRejudge(service, runner, detector, store, versions, tables, columns, comments);

        // main: orders(amount 가 DB 에서 사라짐, status 의 comment 가 바뀜) · customers(table comment 가 바뀜) · legacy(table 이 사라짐)
        version(OLD_MAIN, "old", 1, "orders", "customers", "legacy");
        open(flag(DriftKind.COLUMN_GONE, "orders", "amount"), flag(DriftKind.COMMENT_CHANGED, "orders", "status"),
                flag(DriftKind.COMMENT_CHANGED, "customers", null), flag(DriftKind.TABLE_GONE, "legacy", null));
    }

    @Test
    void anImportClosesOnlyWhatTheDbTookBack_notWhatTheBranchFixed() {
        mainIs(OLD_MAIN);

        // keep 을 한 Branch 의 가져오기 — DB 는 amount 를 되찾았고, status 의 comment 는 여전히 main 의 기록과 다르다.
        rejudge.onImported(new TablesImportedFromDb(BRANCH, USID, null,
                List.of(DbTableMetadataDto.builder().tableName("ORDERS").build()),
                Map.of("ORDERS", List.of(column("id", null), column("amount", null), column("status", "new")))));

        assertThat(status("COLUMN_GONE", "orders", "amount")).isEqualTo(DriftStatus.RESOLVED);
        assertThat(status("COMMENT_CHANGED", "orders", "status")).isEqualTo(DriftStatus.OPEN);
        assertThat(status("COMMENT_CHANGED", "customers", "")).isEqualTo(DriftStatus.OPEN);
        verifyNoInteractions(introspection);
    }

    @Test
    void aMergeRereadsOnlyTheFlaggedTablesItChanged_andClosesAgainstTheMergedMain() {
        // merge 된 main: orders 는 status 의 기록이 DB 의 지금 comment 로 옮겨졌고(keep), customers 는 그대로, legacy 는 지웠다.
        version(NEW_MAIN, "new", 11, "orders", "customers");
        mainIs(NEW_MAIN);
        when(introspection.getTables(eq(CONNECTION), isNull())).thenReturn(List.of(
                DbTableMetadataDto.builder().tableName("ORDERS").build(),
                DbTableMetadataDto.builder().tableName("CUSTOMERS").comment("changed").build()));
        when(introspection.getColumns(eq(CONNECTION), eq("ORDERS"), isNull()))
                .thenReturn(List.of(column("id", null), column("status", "new")));

        rejudge.onMerged(new MainVersionCommitted(NEW_MAIN, OLD_MAIN, "keep status comment"));

        assertThat(status("COMMENT_CHANGED", "orders", "status")).isEqualTo(DriftStatus.RESOLVED);
        assertThat(status("COLUMN_GONE", "orders", "amount")).as("the DB still lacks it").isEqualTo(DriftStatus.OPEN);
        assertThat(status("COMMENT_CHANGED", "customers", "")).as("the merge did not touch it").isEqualTo(DriftStatus.OPEN);
        assertThat(status("TABLE_GONE", "legacy", "")).isEqualTo(DriftStatus.RESOLVED);
        verify(introspection, never()).getColumns(anyLong(), eq("CUSTOMERS"), any());
        assertThat(store.state(UNIVERSE).getFlags()).hasSize(4);
    }

    @Test
    void aRevertRereadsTheFlaggedTablesItChanged_likeAMerge() {
        // 되돌린 main: orders 의 status 기록이 DB 의 지금 comment 와 같던 때, legacy 가 없던 때로 돌아간다.
        version(NEW_MAIN, "new", 11, "orders", "customers");
        mainIs(NEW_MAIN);
        when(introspection.getTables(eq(CONNECTION), isNull())).thenReturn(List.of(
                DbTableMetadataDto.builder().tableName("ORDERS").build(),
                DbTableMetadataDto.builder().tableName("CUSTOMERS").comment("changed").build()));
        when(introspection.getColumns(eq(CONNECTION), eq("ORDERS"), isNull()))
                .thenReturn(List.of(column("id", null), column("status", "new")));

        rejudge.onReverted(new MainReverted(UNIVERSE, NEW_MAIN, OLD_MAIN));

        assertThat(status("COMMENT_CHANGED", "orders", "status")).isEqualTo(DriftStatus.RESOLVED);
        assertThat(status("COLUMN_GONE", "orders", "amount")).isEqualTo(DriftStatus.OPEN);
        assertThat(status("COMMENT_CHANGED", "customers", "")).isEqualTo(DriftStatus.OPEN);
        assertThat(status("TABLE_GONE", "legacy", "")).isEqualTo(DriftStatus.RESOLVED);
        verify(introspection, never()).getColumns(anyLong(), eq("CUSTOMERS"), any());
    }

    @Test
    void driftWatchOff_aRevertReadsNothing() {
        version(NEW_MAIN, "new", 11, "orders", "customers");
        mainIs(NEW_MAIN);
        store.saveSettings(UNIVERSE, DriftWatchSettings.OFF);

        rejudge.onReverted(new MainReverted(UNIVERSE, NEW_MAIN, OLD_MAIN));

        verifyNoInteractions(introspection);
        assertThat(status("TABLE_GONE", "legacy", "")).isEqualTo(DriftStatus.OPEN);
    }

    /** orders 의 status 만 comment 기록이 있다({@code statusRecord}). */
    private void version(long versionId, String statusRecord, long firstTableId, String... names) {
        List<SemanticTable> ts = new ArrayList<>();
        List<SemanticColumn> cols = new ArrayList<>();
        long id = firstTableId;
        for (String name : names) {
            SemanticTable t = SemanticTable.builder().versionId(versionId).universeSourceId(USID).name(name)
                    .tableName(name).build();
            ReflectionTestUtils.setField(t, "tableId", id++);
            ts.add(t);
            boolean orders = name.equals("orders");
            for (String c : orders ? List.of("id", "amount", "status") : List.of("id")) {
                cols.add(SemanticColumn.builder().versionId(versionId).tableId(t.getTableId()).name(c).column(c)
                        .visibility(ColumnVisibility.INCLUDED).build());
            }
            when(comments.read(versionId, t.getTableId())).thenReturn(Optional.of(
                    new SourceComments(null, orders ? Map.of("status", statusRecord) : Map.of())));
        }
        when(tables.findByVersionIdOrderByNameAsc(versionId)).thenReturn(ts);
        when(columns.findByVersionIdOrderByNameAsc(versionId)).thenReturn(cols);
    }

    private void mainIs(long versionId) {
        when(versions.findMainVersion(UNIVERSE)).thenReturn(Optional.of(byId.get(versionId)));
    }

    private void open(DriftFlag... flags) {
        DriftWatchState state = new DriftWatchState();
        state.setLastRunAt(T0);
        state.setFlags(new ArrayList<>(List.of(flags)));
        store.saveState(UNIVERSE, state);
    }

    private DriftStatus status(String kind, String table, String column) {
        return store.state(UNIVERSE).getFlags().stream()
                .filter(f -> f.getKind().name().equals(kind) && f.getTableName().equals(table)
                        && (f.getColumn() == null ? "" : f.getColumn()).equals(column))
                .map(DriftFlag::getStatus).findFirst().orElseThrow();
    }

    private static DriftFlag flag(DriftKind kind, String table, String column) {
        DriftFlag f = new DriftFlag();
        f.setKind(kind);
        f.setUniverseSourceId(USID);
        f.setTableName(table);
        f.setSemanticTableName(table);
        f.setColumn(column);
        f.setSemanticColumnName(column);
        f.setKey(DriftFlag.keyOf(kind, USID, null, table, column));
        f.setStatus(DriftStatus.OPEN);
        f.setStreak(2);
        f.setFirstSeenAt(T0);
        f.setLastSeenAt(T0);
        return f;
    }

    private static DbColumnMetadataDto column(String name, String comment) {
        return DbColumnMetadataDto.builder().columnName(name.toUpperCase()).comment(comment).build();
    }
}
