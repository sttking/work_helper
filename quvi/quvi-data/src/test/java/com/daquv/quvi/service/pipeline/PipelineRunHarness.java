package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.client.egress.EgressHttpClient;
import com.daquv.quvi.config.InstanceIdProvider;
import com.daquv.quvi.dto.pipeline.PipelineDefinition;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Column;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.DbSourceRead;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.SchemaChangePolicy;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Stream;
import com.daquv.quvi.dto.pipeline.PipelineObjectKind;
import com.daquv.quvi.dto.pipeline.PipelineRunState;
import com.daquv.quvi.dto.pipeline.PipelineRunTrigger;
import com.daquv.quvi.dto.pipeline.PipelineSourceKind;
import com.daquv.quvi.dto.pipeline.SyncMode;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.Pipeline;
import com.daquv.quvi.entity.PipelineCursor;
import com.daquv.quvi.entity.PipelineObject;
import com.daquv.quvi.entity.PipelineQuarantine;
import com.daquv.quvi.entity.PipelineRun;
import com.daquv.quvi.entity.PipelineRunStream;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.repository.PipelineCursorRepository;
import com.daquv.quvi.repository.PipelineObjectRepository;
import com.daquv.quvi.repository.PipelineQuarantineRepository;
import com.daquv.quvi.repository.PipelineRepository;
import com.daquv.quvi.repository.PipelineRunRepository;
import com.daquv.quvi.repository.PipelineRunStreamRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.atrest.StoredValueCipher;
import com.daquv.quvi.service.sql.LegacySchemaResponseAdapter;
import com.daquv.quvi.service.sql.PipelineTargetConnection;
import com.daquv.quvi.service.sql.ProxyService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.ConnectionCallback;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.UnaryOperator;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 시험 받침 — {@link PipelineRunner#runOnce} 를 H2(PostgreSQL 모드) 대상과 메모리 위의 quvi 저장소로 돌린다. DB 원천의 받기는 시험이
 * 넣어 둔 쪽들을 차례로 돌려주고, 받기가 받은 {@code ${cursor}} 의 글과 bind 값을 남긴다.
 */
final class PipelineRunHarness implements AutoCloseable {

    static final ObjectMapper JSON = new ObjectMapper();

    final Connection conn;
    final Map<String, String> text = new HashMap<>();
    final List<PipelineQuarantine> quarantined = new ArrayList<>();
    final List<PipelineRunStream> streamResults = new ArrayList<>();
    final List<PipelineObject> objects = new ArrayList<>();
    final Map<String, PipelineCursor> cursors = new HashMap<>();
    final Deque<List<String>> fetches = new ArrayDeque<>();
    // 쪽을 다 넘긴 뒤 실패하는 받기 — page 한도·조각 실패처럼 원본이 중간까지만 남는다.
    private final Set<List<String>> stopping = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Map<List<String>, List<ColumnHeader>> resultColumns = new IdentityHashMap<>();
    // 응답 규칙이 레코드 없이 끝낸 받기 — 쪽을 하나도 넘기지 않고 읽은 코드만 알린다.
    private final Map<List<String>, String> emptied = new IdentityHashMap<>();
    final List<String> fetchedCursors = new ArrayList<>();
    final List<Object> fetchedCursorBinds = new ArrayList<>();
    final List<String> fetchedValues = new ArrayList<>();
    // 받기마다 받은 값 변수 모두 — 이름 없는 값은 value, 이름 있는 것은 value.이름.
    final List<Map<String, String>> fetchedVariables = new ArrayList<>();
    // 받침이 돌린 실행 — 돌린 차례(실행 ID 차례)다.
    final List<PipelineRun> runs = new ArrayList<>();
    // 실행이 대상에 쓰는 연결 — 시험이 감싸 고른 문장을 실패시킨다.
    UnaryOperator<Connection> targetConnection = c -> c;
    // 지금 저장된 대상 DB Source — 시험이 실행 도중 바꾼다.
    DbSource target;
    // 대상에 나간 실행마다 그때 쓴 DB Source, 나간 차례다.
    final List<DbSource> reached = new ArrayList<>();
    // 지금 저장된 암호화 gateway(DB Source 3) — 시험이 실행 도중 바꾼다. 없으면 null.
    DbSource gateway;
    // gateway 로 나가는 HTTP.
    final EgressHttpClient gatewayHttp = mock(EgressHttpClient.class);
    // 받기가 도는 동안 일어나는 일.
    Runnable duringFetch = () -> { };
    final PipelineRunner runner;
    final Pipeline pipeline;
    private long nextId = 1;
    private long nextRunId = 1;

    PipelineRunHarness() throws SQLException {
        this(null);
    }

    /** @param egress 있으면 HTTP 원천 Pipeline 이다 — 받기는 이 egress 로 나간다 */
    PipelineRunHarness(EgressHttpClient egress) throws SQLException {
        conn = DriverManager.getConnection("jdbc:h2:mem:prh" + UUID.randomUUID().toString().replace("-", "")
                + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE");
        target = DbSource.builder().id(1L).dbType(DbType.POSTGRESQL).connectionType(ConnectionType.JDBC)
                .writesEnabled(true).build();
        DbSource source = DbSource.builder().id(2L).dbType(DbType.POSTGRESQL).connectionType(ConnectionType.JDBC).build();
        pipeline = Pipeline.builder().pipelineId(10L).name("daily").sourceKind(egress == null ? PipelineSourceKind.DB : PipelineSourceKind.HTTP)
                .targetDbSourceId(1L).targetSchema("demo").savedBy("user1").build();

        TextStoreService textStore = mock(TextStoreService.class);
        doAnswer(inv -> text.put(key(inv.getArgument(0), inv.getArgument(1), inv.getArgument(2)), inv.getArgument(3)))
                .when(textStore).write(any(), anyString(), anyString(), any());
        when(textStore.read(any(), anyString(), anyString()))
                .thenAnswer(inv -> text.get(key(inv.getArgument(0), inv.getArgument(1), inv.getArgument(2))));
        when(textStore.fieldNamesWithPrefix(any(), anyString(), anyString())).thenAnswer(inv -> {
            String head = key(inv.getArgument(0), inv.getArgument(1), inv.getArgument(2));
            String entity = key(inv.getArgument(0), inv.getArgument(1), "");
            return text.keySet().stream().filter(k -> k.startsWith(head)).map(k -> k.substring(entity.length())).toList();
        });
        doAnswer(inv -> text.keySet().removeIf(k -> k.startsWith(key(inv.getArgument(0), inv.getArgument(1),
                inv.getArgument(2))))).when(textStore).deleteByFieldPrefix(any(), anyString(), anyString());
        when(textStore.deleteByField(any(), anyString(), anyString())).thenAnswer(inv ->
                text.remove(key(inv.getArgument(0), inv.getArgument(1), inv.getArgument(2))) != null);
        StoredValueCipher cipher = mock(StoredValueCipher.class);
        when(cipher.seal(any())).thenAnswer(inv -> inv.getArgument(0));
        when(cipher.open(any())).thenAnswer(inv -> inv.getArgument(0));
        when(cipher.keyPresent()).thenReturn(true);
        PipelineDefinitionStore store = new PipelineDefinitionStore(textStore, JSON, cipher);

        PipelineRunStreamRepository runStreams = mock(PipelineRunStreamRepository.class);
        when(runStreams.save(any())).thenAnswer(inv -> {
            PipelineRunStream s = inv.getArgument(0);
            if (s.getPipelineRunStreamId() == null) {
                s.setPipelineRunStreamId(nextId++);
                streamResults.add(s);
            }
            return s;
        });
        when(runStreams.findByPipelineRunIdOrderByPipelineRunStreamIdAsc(anyLong())).thenAnswer(inv ->
                streamResults.stream().filter(s -> s.getPipelineRunId().equals(inv.getArgument(0))).toList());

        PipelineQuarantineRepository quarantines = mock(PipelineQuarantineRepository.class);
        when(quarantines.save(any())).thenAnswer(inv -> {
            PipelineQuarantine q = inv.getArgument(0);
            q.setPipelineQuarantineId(nextId++);
            quarantined.add(q);
            return q;
        });

        PipelineObjectRepository objectRepo = mock(PipelineObjectRepository.class);
        when(objectRepo.findByDbSourceIdAndKind(anyLong(), any())).thenAnswer(inv -> objects.stream()
                .filter(o -> o.getDbSourceId().equals(inv.getArgument(0))
                        && o.getKind() == (PipelineObjectKind) inv.getArgument(1)).toList());
        when(objectRepo.save(any())).thenAnswer(inv -> {
            PipelineObject o = inv.getArgument(0);
            if (o.getPipelineObjectId() == null) {
                o.setPipelineObjectId(nextId++);
                objects.add(o);
            }
            return o;
        });
        doAnswer(inv -> objects.remove((PipelineObject) inv.getArgument(0))).when(objectRepo).delete(any());

        DbSourceRepository dbSources = mock(DbSourceRepository.class);
        when(dbSources.findById(1L)).thenAnswer(inv -> Optional.of(target));
        when(dbSources.findById(2L)).thenReturn(Optional.of(source));
        when(dbSources.findById(3L)).thenAnswer(inv -> Optional.ofNullable(gateway));

        PipelineCursorRepository cursorRepo = mock(PipelineCursorRepository.class);
        when(cursorRepo.findByPipelineIdAndStreamTable(anyLong(), anyString()))
                .thenAnswer(inv -> Optional.ofNullable(cursors.get((String) inv.getArgument(1))));
        when(cursorRepo.save(any())).thenAnswer(inv -> {
            PipelineCursor c = inv.getArgument(0);
            cursors.put(c.getStreamTable(), c);
            return c;
        });
        doAnswer(inv -> cursors.remove(((PipelineCursor) inv.getArgument(0)).getStreamTable()))
                .when(cursorRepo).delete(any());

        PipelineTargetConnection targets = mock(PipelineTargetConnection.class);
        when(targets.inTarget(any(), any(), any())).thenAnswer(inv -> {
            reached.add(inv.getArgument(0));
            return ((ConnectionCallback<?>) inv.getArgument(2)).doInConnection(targetConnection.apply(conn));
        });
        // 판정을 받고 나가는 읽기도 같은 H2 대상에서 읽는다.
        TargetTableReader tableReader = mock(TargetTableReader.class);
        when(tableReader.largest(any(), any(), anyString(), anyString(), anyString(), any(), anyLong()))
                .thenAnswer(inv -> {
                    reached.add(inv.getArgument(0));
                    try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery(
                            PipelineLoader.cursorStatement(inv.getArgument(1), inv.getArgument(2), inv.getArgument(3),
                                    inv.getArgument(4)))) {
                        return rs.next() ? PipelineCursorStore.fromTarget(rs.getObject(1)) : Optional.empty();
                    }
                });

        when(tableReader.cursorSpans(any(), any(), anyString(), anyString(), anyString(), any(), anyLong()))
                .thenAnswer(inv -> {
                    reached.add(inv.getArgument(0));
                    List<Object[]> rows = new ArrayList<>();
                    try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery(
                            PipelineLoader.cursorSpansStatement(inv.getArgument(1), inv.getArgument(2),
                                    inv.getArgument(3), inv.getArgument(4)))) {
                        while (rs.next()) rows.add(new Object[]{rs.getObject(1), rs.getObject(2), rs.getObject(3)});
                    }
                    return TargetTableReader.spansByRun(rows);
                });

        when(tableReader.values(any(), any(), anyString(), any(), any(), any(), anyLong()))
                .thenAnswer(inv -> {
                    reached.add(inv.getArgument(0));
                    PipelineDefinition.ValuesFrom from = inv.getArgument(3);
                    List<List<String>> out = new ArrayList<>();
                    try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery(
                            PipelineLoader.valuesStatement(inv.getArgument(1), inv.getArgument(2), from.stream(), from,
                                    inv.getArgument(4)))) {
                        int width = rs.getMetaData().getColumnCount();
                        while (rs.next()) {
                            List<String> row = new ArrayList<>();
                            for (int i = 1; i <= width; i++) {
                                row.add(PipelineCursorStore.fromTarget(rs.getObject(i)).orElse(""));
                            }
                            out.add(row);
                        }
                    }
                    return out;
                });

        when(tableReader.rows(any(), any(), anyString(), anyString(), any(), any(), anyLong()))
                .thenAnswer(inv -> {
                    reached.add(inv.getArgument(0));
                    List<String> columns = inv.getArgument(4);
                    List<Object[]> rows = new ArrayList<>();
                    try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery(
                            PipelineLoader.rowsStatement(inv.getArgument(1), inv.getArgument(2), inv.getArgument(3),
                                    columns))) {
                        while (rs.next()) {
                            Object[] row = new Object[columns.size()];
                            for (int i = 0; i < row.length; i++) row[i] = rs.getObject(i + 1);
                            rows.add(row);
                        }
                    }
                    return TargetTableReader.nodes(columns, rows);
                });

        DbSourceFetcher fetcher = mock(DbSourceFetcher.class);
        when(fetcher.fetch(any(), any(), any(), any(), anyLong(), any())).thenAnswer(inv -> {
            duringFetch.run();
            RunVariables vars = inv.getArgument(2);
            fetchedCursors.add(vars.cursor());
            fetchedCursorBinds.add(vars.cursorBound());
            fetchedValues.add(vars.value());
            fetchedVariables.add(vars.values());
            HttpSourceFetcher.PageSink sink = inv.getArgument(5);
            List<String> pages = fetches.isEmpty() ? List.of("") : fetches.poll();
            if (emptied.containsKey(pages)) {
                sink.emptySlice(emptied.get(pages));
                return 0;
            }
            if (resultColumns.containsKey(pages)) sink.resultColumns(resultColumns.get(pages));
            for (int i = 0; i < pages.size(); i++) sink.page(i + 1, pages.get(i));
            if (stopping.contains(pages)) throw new PipelineRunFailure("쪽 한도에 닿아 일부만 받았습니다.");
            return pages.size();
        });

        PipelineRunRepository runRepo = mock(PipelineRunRepository.class);
        when(runRepo.findById(anyLong())).thenAnswer(inv -> runs.stream()
                .filter(r -> r.getPipelineRunId().equals(inv.getArgument(0))).findFirst());
        when(runRepo.findByPipelineIdAndRawKeptOrderByStartedAtDescPipelineRunIdDesc(anyLong(), any()))
                .thenAnswer(inv -> {
                    List<PipelineRun> newestFirst = new ArrayList<>(runs.stream()
                            .filter(r -> r.getRawKept().equals(inv.getArgument(1))).toList());
                    Collections.reverse(newestFirst);
                    return newestFirst;
                });
        when(runRepo.findFirstByPipelineIdAndTriggerAndPeriodFromAndPeriodToOrderByPipelineRunIdAsc(anyLong(), any(),
                any(), any())).thenAnswer(inv -> runs.stream()
                .filter(r -> r.getPipelineId().equals(inv.getArgument(0)) && r.getTrigger() == inv.getArgument(1)
                        && Objects.equals(r.getPeriodFrom(), inv.getArgument(2))
                        && Objects.equals(r.getPeriodTo(), inv.getArgument(3)))
                .findFirst());

        runner = new PipelineRunner(mock(PipelineRepository.class), runRepo, runStreams,
                quarantines, objectRepo, dbSources, store, new PipelineCursorStore(cursorRepo),
                egress == null ? mock(EgressHttpClient.class) : egress, fetcher, tableReader, targets,
                new ProxyService(gatewayHttp, new LegacySchemaResponseAdapter(), 30000L), JSON,
                mock(InstanceIdProvider.class), 1);
        // 받기가 시험이 넣어 둔 차례대로 돌게 Stream 을 하나씩 돈다.
        runner.setFetchParallelism(1);
    }

    private static String key(TextStoreEntityType type, String entityId, String field) {
        return type + "|" + entityId + "|" + field;
    }

    static Stream stream(String table, SyncMode mode, List<Column> columns, List<String> keys, String cursor) {
        return new Stream(table, mode, null, null, columns, keys, cursor, null, null, null, null, null, null, null, null);
    }

    static Stream thresholds(Stream s, Integer maxCount, Double maxPercent) {
        return new Stream(s.table(), s.syncMode(), s.http(), s.statement(), s.columns(), s.keyColumns(), s.cursorColumn(),
                s.cursorInitial(), s.dateColumn(), s.schemaChangePolicy(), maxCount, maxPercent, s.rowDropLimitPercent(),
                s.children(), s.slicing());
    }

    static Stream policy(Stream s, SchemaChangePolicy policy) {
        return new Stream(s.table(), s.syncMode(), s.http(), s.statement(), s.columns(), s.keyColumns(), s.cursorColumn(),
                s.cursorInitial(), s.dateColumn(), policy, s.quarantineMaxCount(), s.quarantineMaxPercent(),
                s.rowDropLimitPercent(), s.children(), s.slicing());
    }

    static Stream slicedBy(Stream s, PipelineDefinition.Slicing... slicings) {
        return new Stream(s.table(), s.syncMode(), s.http(), s.statement(), s.columns(), s.keyColumns(), s.cursorColumn(),
                s.cursorInitial(), s.dateColumn(), s.schemaChangePolicy(), s.quarantineMaxCount(),
                s.quarantineMaxPercent(), s.rowDropLimitPercent(), s.children(), slicings[0], null, null, null,
                List.of(slicings).subList(1, slicings.length));
    }

    static Stream sliced(Stream s, PipelineDefinition.Slicing slicing) {
        return new Stream(s.table(), s.syncMode(), s.http(), s.statement(), s.columns(), s.keyColumns(), s.cursorColumn(),
                s.cursorInitial(), s.dateColumn(), s.schemaChangePolicy(), s.quarantineMaxCount(),
                s.quarantineMaxPercent(), s.rowDropLimitPercent(), s.children(), slicing);
    }

    /** {@code s} 에 레코드 간 변환 단계를 건 Stream. */
    static Stream stepped(Stream s, PipelineDefinition.RecordStep... steps) {
        return new Stream(s.table(), s.syncMode(), s.http(), s.statement(), s.columns(), s.keyColumns(), s.cursorColumn(),
                s.cursorInitial(), s.dateColumn(), s.schemaChangePolicy(), s.quarantineMaxCount(),
                s.quarantineMaxPercent(), s.rowDropLimitPercent(), s.children(), s.slicing(), s.adoptTable(),
                s.rowFilter(), s.blankTextAsNull(), s.alsoSlicing(), s.file(), s.constants(), List.of(steps));
    }

    static PipelineDefinition definition(Stream... streams) {
        return new PipelineDefinition(null, new DbSourceRead(2L, "SELECT * FROM src WHERE updated_at > ${cursor}"),
                List.of(streams));
    }

    /** 다음 받기가 돌려줄 쪽들 — 한 쪽은 한 줄에 행 하나의 JSON 이다. */
    PipelineRunHarness willFetch(String... pages) {
        fetches.add(List.of(pages));
        return this;
    }

    /** 다음 받기가 결과 칸의 type 을 {@code columns} 로 주며 이 쪽들을 돌려준다. */
    PipelineRunHarness willFetchWithColumns(List<ColumnHeader> columns, String... pages) {
        List<String> p = List.of(pages);
        resultColumns.put(p, columns);
        fetches.add(p);
        return this;
    }

    /** 다음 받기가 이 쪽들을 넘긴 뒤 끝까지 가지 못하고 실패한다. */
    PipelineRunHarness willFetchThenStop(String... pages) {
        List<String> p = List.of(pages);
        stopping.add(p);
        fetches.add(p);
        return this;
    }

    /** 다음 받기를 응답 규칙이 {@code code} 를 읽고 레코드 없이 끝낸다. */
    PipelineRunHarness willBeEmptySlice(String code) {
        List<String> p = new ArrayList<>();
        emptied.put(p, code);
        fetches.add(p);
        return this;
    }

    PipelineRun run(PipelineDefinition def) {
        return run(def, null);
    }

    PipelineRun replay(PipelineDefinition def, PipelineRun of) {
        return run(def, of);
    }

    private PipelineRun run(PipelineDefinition def, PipelineRun replayOf) {
        PipelineRun r = PipelineRun.builder().pipelineRunId(nextRunId++).pipelineId(pipeline.getPipelineId())
                .runDate(replayOf == null ? LocalDate.of(2026, 12, 1) : replayOf.getRunDate())
                .replayOfRunId(replayOf == null ? null : replayOf.getPipelineRunId())
                .state(PipelineRunState.RUNNING).startedAt(LocalDateTime.now()).build();
        runs.add(r);
        try {
            runner.runOnce(pipeline, def, r, replayOf);
            if (r.getState() == PipelineRunState.RUNNING) r.setState(PipelineRunState.SUCCEEDED);
        } catch (PipelineRunFailure e) {
            r.setState(PipelineRunState.FAILED);
            r.setFailureReason(e.getMessage());
        }
        return r;
    }

    /** 사람이 누른 실행(backfill·reset)을 그 시작 종류로 돌린다 — {@code stream} 은 reset 이 고른 Stream. */
    PipelineRun press(PipelineDefinition def, PipelineRunTrigger trigger, String stream) {
        return press(def, trigger, stream, null, null, null);
    }

    /** 그 기간의 backfill — 실행 날짜는 기간의 끝이다. */
    PipelineRun backfill(PipelineDefinition def, LocalDate from, LocalDate to) {
        return press(def, PipelineRunTrigger.BACKFILL, null, from, to, null);
    }

    /** {@code of} 실행의 replay — 시작 종류·기간은 그 실행의 것을 이어받는다. */
    PipelineRun replayPressed(PipelineDefinition def, PipelineRun of) {
        return press(def, PipelineRunTrigger.REPLAY, null, of.getPeriodFrom(), of.getPeriodTo(), of);
    }

    /** {@code of} 실행의 replay 를 Stream 하나만 고른다. */
    PipelineRun replayPressed(PipelineDefinition def, PipelineRun of, String stream) {
        return press(def, PipelineRunTrigger.REPLAY, stream, of.getPeriodFrom(), of.getPeriodTo(), of);
    }

    private PipelineRun press(PipelineDefinition def, PipelineRunTrigger trigger, String stream, LocalDate from,
                              LocalDate to, PipelineRun replayOf) {
        LocalDate runDate = replayOf != null ? replayOf.getRunDate() : to != null ? to : LocalDate.of(2026, 12, 1);
        PipelineRun r = PipelineRun.builder().pipelineRunId(nextRunId++).pipelineId(pipeline.getPipelineId())
                .trigger(trigger).runDate(runDate).periodFrom(from).periodTo(to).state(PipelineRunState.RUNNING)
                .replayOfRunId(replayOf == null ? null : replayOf.getPipelineRunId())
                .startedAt(LocalDateTime.now()).build();
        runs.add(r);
        try {
            runner.runOnce(pipeline, def, r, replayOf, new PipelineRunner.RunContext("user1", trigger, stream, null));
            if (r.getState() == PipelineRunState.RUNNING) r.setState(PipelineRunState.SUCCEEDED);
        } catch (PipelineRunFailure e) {
            r.setState(PipelineRunState.FAILED);
            r.setFailureReason(e.getMessage());
        }
        return r;
    }

    PipelineRunStream result(PipelineRun run, String table) {
        return streamResults.stream().filter(s -> s.getPipelineRunId().equals(run.getPipelineRunId())
                && s.getStreamTable().equals(table)).findFirst().orElseThrow();
    }

    String cursor(String table) {
        PipelineCursor c = cursors.get(table);
        return c == null ? null : c.getCursorValue();
    }

    List<String> rows(String sql) throws SQLException {
        List<String> out = new ArrayList<>();
        try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            int n = rs.getMetaData().getColumnCount();
            while (rs.next()) {
                StringBuilder sb = new StringBuilder();
                for (int i = 1; i <= n; i++) {
                    if (i > 1) sb.append('|');
                    sb.append(rs.getString(i));
                }
                out.add(sb.toString());
            }
        }
        return out;
    }

    @Override
    public void close() throws SQLException {
        conn.close();
    }
}
