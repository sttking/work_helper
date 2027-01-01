package com.daquv.quvi.service.sl.drift;

import com.daquv.quvi.dto.introspection.DbColumnMetadataDto;
import com.daquv.quvi.dto.introspection.DbTableMetadataDto;
import com.daquv.quvi.dto.universe.UniverseSourceDto;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.exception.agent.AgentExceptions;
import com.daquv.quvi.service.introspection.InformationSchemaService;
import com.daquv.quvi.service.sl.TableSourceCommentHelper;
import com.daquv.quvi.service.sl.TableSourceCommentHelper.SourceComments;
import com.daquv.quvi.util.Strings;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

/**
 * DB Source 한 곳을 읽어 main 의 Semantic Table·Semantic Column 과 견준다 — 무엇을 봤는지만 돌려주고 아무것도 쓰지 않는다. 몇 번 연속 봤는지·
 * 풀렸는지는 {@link DriftWatchService} 가 앞 결과와 이어 붙여 정한다.
 *
 * <p>읽지 못한 것은 판정하지 않는다: table 목록 실패·빈 목록은 DB Source 전체를, column 을 못 읽은 table 은 그 table 의
 * column·comment 표시를 {@link Observation#held} 에 담아 있던 그대로 두게 한다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DriftDetector {

    private static final Set<DriftKind> UNDER_TABLE = EnumSet.of(DriftKind.COLUMN_GONE, DriftKind.COMMENT_CHANGED);

    private final InformationSchemaService introspection;

    /**
     * @param judged false 면 이 DB Source 는 판정하지 않았다 — 앞 표시를 그대로 둔다.
     * @param held   판정하지 않은 자리(DB Source·schema·table) → 그 자리에서 그대로 둘 종류.
     */
    public record Observation(DriftRead read, boolean judged, List<DriftFlag> observed, Map<String, Set<DriftKind>> held) {

        static Observation unjudged(DriftRead read) {
            return new Observation(read, false, List.of(), Map.of());
        }
    }

    /**
     * 읽기의 출처. 실패는 {@link RuntimeException} 으로 던진다 — 빈 목록과 실패를 같은 것으로 돌려주지 않는다.
     * {@code schema} 는 비었으면 null(연결의 기본 schema)이다.
     */
    public interface Catalog {
        List<DbTableMetadataDto> tables(String schema);

        List<DbColumnMetadataDto> columns(String tableName, String schema);
    }

    /** 고객 DB 를 지금 읽는 출처. */
    public Catalog live(UniverseSourceDto source) {
        return new Catalog() {
            @Override
            public List<DbTableMetadataDto> tables(String schema) {
                return introspection.getTables(source.getDbConnectionId(), schema);
            }

            @Override
            public List<DbColumnMetadataDto> columns(String tableName, String schema) {
                return introspection.getColumns(source.getDbConnectionId(), tableName, schema);
            }
        };
    }

    public Observation observe(UniverseSourceDto source, List<SemanticTable> semanticTables,
                               Map<Long, List<SemanticColumn>> columnsByTable,
                               Function<SemanticTable, Optional<SourceComments>> recordedComments,
                               LocalDateTime now) {
        return observe(source, live(source), semanticTables, columnsByTable, recordedComments, now);
    }

    public Observation observe(UniverseSourceDto source, Catalog catalog, List<SemanticTable> semanticTables,
                               Map<Long, List<SemanticColumn>> columnsByTable,
                               Function<SemanticTable, Optional<SourceComments>> recordedComments,
                               LocalDateTime now) {
        // Semantic Table 이 적어 둔 schema 마다 table 목록을 한 번 읽는다. 비운 schema 는 연결의 기본 schema 다.
        Map<String, List<SemanticTable>> bySchema = new LinkedHashMap<>();
        for (SemanticTable m : semanticTables) {
            bySchema.computeIfAbsent(Strings.blankToNull(m.getSchemaName()) == null ? "" : m.getSchemaName(), k -> new ArrayList<>()).add(m);
        }
        Map<String, Map<String, DbTableMetadataDto>> tablesBySchema = new HashMap<>();
        int tablesRead = 0;
        for (String schema : bySchema.keySet()) {
            List<DbTableMetadataDto> tables;
            try {
                tables = catalog.tables(Strings.blankToNull(schema));
            } catch (RuntimeException e) {
                // 사유는 Drift 탭을 여는 누구에게나 보인다 — 사람이 고칠 거절만 그대로 두고, 드라이버·연결의 원문은 오류 ID 를 실은 줄에만 남긴다.
                String errorId = Optional.ofNullable(AgentExceptions.currentReferenceId())
                        .orElseGet(AgentExceptions::newReferenceId);
                log.error("[sl-drift] table 목록 실패 — 판정 안 함 (universeSourceId={}, schema={}, errorId={})",
                        source.getUniverseSourceId(), schema, errorId, e);
                return Observation.unjudged(new DriftRead(now, DriftReadResult.FAILED, 0,
                        AgentExceptions.userMessage(e, errorId)));
            }
            Map<String, DbTableMetadataDto> byName = new HashMap<>();
            if (tables != null) {
                for (DbTableMetadataDto t : tables) {
                    if (t.getTableName() != null) byName.put(lower(t.getTableName()), t);
                }
            }
            tablesBySchema.put(schema, byName);
            tablesRead += byName.size();
        }
        if (tablesRead == 0 && !semanticTables.isEmpty()) {
            return Observation.unjudged(new DriftRead(now, DriftReadResult.EMPTY, 0, null));
        }

        List<DriftFlag> observed = new ArrayList<>();
        Map<String, Set<DriftKind>> held = new HashMap<>();
        for (Map.Entry<String, List<SemanticTable>> group : bySchema.entrySet()) {
            Map<String, DbTableMetadataDto> tables = tablesBySchema.get(group.getKey());
            for (SemanticTable semanticTable : group.getValue()) {
                String scope = scopeOf(source.getUniverseSourceId(), semanticTable.getSchemaName(), semanticTable.getTableName());
                // 읽기는 연결의 catalog 만 본다 — 다른 catalog 를 가리키는 Semantic Table 은 이 읽기로 판정할 수 없다.
                // schema 가 비어 목록이 빈 묶음도 같다(다른 묶음은 읽혔다): "안 보임" 이 "없음" 이 아니다.
                if (!DbSource.catalogCovered(semanticTable.getDbName(), source.getReadCatalog()) || tables.isEmpty()) {
                    held.put(scope, EnumSet.allOf(DriftKind.class));
                    continue;
                }
                DbTableMetadataDto table = tables.get(lower(semanticTable.getTableName()));
                if (table == null) {
                    observed.add(flag(DriftKind.TABLE_GONE, source, semanticTable, null));
                    held.put(scope, UNDER_TABLE);
                    continue;
                }
                observeColumns(source, catalog, semanticTable, table,
                        columnsByTable.getOrDefault(semanticTable.getTableId(), List.of()),
                        recordedComments.apply(semanticTable), observed, held, scope);
            }
        }
        return new Observation(new DriftRead(now, DriftReadResult.READ, tablesRead, null), true, observed, held);
    }

    private void observeColumns(UniverseSourceDto source, Catalog catalog, SemanticTable semanticTable, DbTableMetadataDto table,
                                List<SemanticColumn> semanticColumns, Optional<SourceComments> recorded,
                                List<DriftFlag> observed, Map<String, Set<DriftKind>> held, String scope) {
        List<DbColumnMetadataDto> columns;
        try {
            columns = catalog.columns(table.getTableName(), Strings.blankToNull(semanticTable.getSchemaName()));
        } catch (RuntimeException e) {
            log.info("[sl-drift] column 목록 실패 — 그 table 은 판정 안 함 (semantic table={}): {}", semanticTable.getName(), e.toString());
            columns = null;
        }
        // 빈 column 목록은 실패와 구별되지 않는다(없는 table 에도 빈 목록이 온다) — 판정하지 않는다.
        if (columns == null || columns.isEmpty()) {
            held.put(scope, UNDER_TABLE);
            return;
        }
        Map<String, DbColumnMetadataDto> byName = new HashMap<>();
        for (DbColumnMetadataDto c : columns) {
            if (c.getColumnName() != null) byName.put(lower(c.getColumnName()), c);
        }
        for (SemanticColumn e : semanticColumns) {
            if (e.getVisibility() == ColumnVisibility.DEPRECATED || Strings.blankToNull(e.getColumn()) == null) {
                continue;
            }
            if (!byName.containsKey(lower(e.getColumn()))) {
                observed.add(flag(DriftKind.COLUMN_GONE, source, semanticTable, e));
            }
        }
        if (recorded.isEmpty()) return;
        observeComments(source, semanticTable, table, semanticColumns, recorded.get(), byName, observed, held, scope);
    }

    private void observeComments(UniverseSourceDto source, SemanticTable semanticTable, DbTableMetadataDto table,
                                 List<SemanticColumn> semanticColumns, SourceComments recorded,
                                 Map<String, DbColumnMetadataDto> columns,
                                 List<DriftFlag> observed, Map<String, Set<DriftKind>> held, String scope) {
        // comment 조회 실패는 방언 쪽에서 "comment 없음" 으로 삼켜진다 — 기록이 있는 table 에서 comment 가 하나도 안 왔으면
        // 실패로 읽는다. 모든 comment 를 지운 DB 는 놓치지만, 밤마다 모든 comment 를 "지워짐" 으로 올리는 쪽보다 낫다.
        boolean observedAny = TableSourceCommentHelper.normalize(table.getComment()) != null
                || columns.values().stream().anyMatch(c -> TableSourceCommentHelper.normalize(c.getComment()) != null);
        boolean recordedAny = recorded.table() != null || recorded.columns().values().stream().anyMatch(Objects::nonNull);
        if (!observedAny && recordedAny) {
            held.computeIfAbsent(scope, k -> EnumSet.noneOf(DriftKind.class)).add(DriftKind.COMMENT_CHANGED);
            return;
        }
        String tableNow = TableSourceCommentHelper.normalize(table.getComment());
        if (!Objects.equals(recorded.table(), tableNow)) {
            DriftFlag f = flag(DriftKind.COMMENT_CHANGED, source, semanticTable, null);
            f.setRecordedComment(recorded.table());
            f.setCurrentComment(tableNow);
            f.setDescription(semanticTable.getDescription());
            observed.add(f);
        }
        for (SemanticColumn e : semanticColumns) {
            if (e.getVisibility() == ColumnVisibility.DEPRECATED || Strings.blankToNull(e.getColumn()) == null) {
                continue;
            }
            DbColumnMetadataDto column = columns.get(lower(e.getColumn()));
            if (column == null) continue;
            String was = recorded.columnComment(e.getColumn());
            String now = TableSourceCommentHelper.normalize(column.getComment());
            if (!Objects.equals(was, now)) {
                DriftFlag f = flag(DriftKind.COMMENT_CHANGED, source, semanticTable, e);
                f.setRecordedComment(was);
                f.setCurrentComment(now);
                f.setDescription(e.getDescription());
                observed.add(f);
            }
        }
    }

    private static DriftFlag flag(DriftKind kind, UniverseSourceDto source, SemanticTable semanticTable, SemanticColumn semanticColumn) {
        DriftFlag f = new DriftFlag();
        f.setKind(kind);
        f.setUniverseSourceId(source.getUniverseSourceId());
        f.setSchemaName(Strings.blankToNull(semanticTable.getSchemaName()));
        f.setTableName(semanticTable.getTableName());
        f.setSemanticTableName(semanticTable.getName());
        if (semanticColumn != null) {
            f.setColumn(semanticColumn.getColumn());
            f.setSemanticColumnName(semanticColumn.getName());
        }
        f.setKey(DriftFlag.keyOf(kind, source.getUniverseSourceId(), f.getSchemaName(), f.getTableName(), f.getColumn()));
        return f;
    }

    /** 표시가 서는 자리 — 판정하지 않은 자리를 가리키는 데 쓴다. */
    static String scopeOf(Long universeSourceId, String schemaName, String tableName) {
        return universeSourceId + "|" + lower(Strings.blankToNull(schemaName)) + "|" + lower(tableName);
    }

    private static String lower(String v) {
        return v == null ? "" : v.toLowerCase(Locale.ROOT);
    }
}
