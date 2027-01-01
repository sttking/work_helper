package com.daquv.quvi.service.sl.drift;

import com.daquv.quvi.dto.introspection.DbColumnMetadataDto;
import com.daquv.quvi.dto.introspection.DbTableMetadataDto;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.sl.SlVersionQueryService;
import com.daquv.quvi.service.sl.TableSourceCommentHelper;
import com.daquv.quvi.service.sl.TableSourceCommentHelper.SourceComments;
import com.daquv.quvi.service.sl.branch.MainReverted;
import com.daquv.quvi.service.sl.branch.MainVersionCommitted;
import com.daquv.quvi.util.Strings;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * 고친 것이 표시를 곧 닫게 한다 — 주기를 기다리지 않는다. 둘 다 main 과 견주고 닫기만 한다({@link DriftWatchService#rejudge}).
 * <ul>
 *   <li>Import from DB: 이미 읽은 DB 로, 그 table 들의 표시를 main 과 다시 견준다. 가져오기는 Branch 에 쓰니, 여기서 닫히는 것은
 *       DB 가 스스로 되돌린 표시뿐이다.</li>
 *   <li>main 으로의 merge 와 revert: 새 main 이 바꾼 Semantic Table 가운데 풀리지 않은 표시가 걸린 것만 DB 에서 다시 읽어 새
 *       main 과 견준다. main 에서 사라진 Semantic Table 의 표시는 읽지 않고 푼다.</li>
 * </ul>
 */
@Component
@RequiredArgsConstructor
public class DriftRejudge {

    private final DriftWatchService service;
    private final DriftWatchRunner runner;
    private final DriftDetector detector;
    private final DriftWatchStore store;
    private final SlVersionQueryService versionQueryService;
    private final SemanticTableRepository tableRepository;
    private final SemanticColumnRepository columnRepository;
    private final TableSourceCommentHelper sourceCommentHelper;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onImported(TablesImportedFromDb event) {
        Long universeId = universeOf(event.versionId());
        if (universeId == null || event.tables().isEmpty() || !store.settings(universeId).reads(event.universeSourceId())) {
            return;
        }
        Set<String> names = event.tables().stream().map(t -> lower(t.getTableName())).collect(Collectors.toSet());
        runner.underLease("가져오기 뒤 재판정", universeId, () -> service.rejudge(universeId, event.universeSourceId(),
                m -> sameSchema(m.getSchemaName(), event.schema()) && names.contains(lower(m.getTableName())),
                source -> held(event)));
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onMerged(MainVersionCommitted event) {
        onNewMain("merge 뒤 재판정", event.previousMainVersionId(), event.newMainVersionId());
    }

    // revert 도 정의를 바꾼 새 main 이다 — 되돌린 정의가 DB 와 다시 맞으면 그 표시도 merge 처럼 곧 닫힌다.
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onReverted(MainReverted event) {
        onNewMain("revert 뒤 재판정", event.previousMainVersionId(), event.versionId());
    }

    private void onNewMain(String what, Long previousMainId, Long newMainId) {
        Long universeId = universeOf(newMainId);
        if (universeId == null || !store.settings(universeId).enabled()) return;
        runner.underLease(what, universeId, () -> rejudgeNewMain(universeId, previousMainId, newMainId));
    }

    void rejudgeNewMain(Long universeId, Long previousMainId, Long newMainId) {
        Set<String> flagged = service.unresolvedScopes(universeId);
        if (flagged.isEmpty()) return;
        Map<String, Shape> before = shapes(previousMainId, flagged);
        Map<String, Shape> after = shapes(newMainId, flagged);
        Set<String> gone = new HashSet<>(before.keySet());
        gone.removeAll(after.keySet());
        service.resolveWithoutDefinition(universeId, gone);

        Map<Long, Set<String>> changedBySource = new HashMap<>();
        after.forEach((scope, shape) -> {
            if (!shape.equals(before.get(scope))) {
                changedBySource.computeIfAbsent(shape.universeSourceId(), k -> new HashSet<>()).add(scope);
            }
        });
        changedBySource.forEach((universeSourceId, scopes) -> service.rejudge(universeId, universeSourceId,
                m -> scopes.contains(DriftDetector.scopeOf(universeSourceId, m.getSchemaName(), m.getTableName())),
                detector::live));
    }

    /**
     * 표시가 걸린 자리마다 그 version 의 Semantic Table 이 판정에 내놓는 것 — 이것이 다르면 merge 가 그 자리를 바꿨다. 설명만 바뀐
     * Semantic Table 은 다시 읽어도 판정이 같으니 넣지 않는다.
     */
    private record Shape(Long universeSourceId, String dbName, Map<String, ColumnVisibility> columns,
                         SourceComments recorded) {
    }

    private Map<String, Shape> shapes(Long versionId, Set<String> flagged) {
        Map<String, Shape> out = new HashMap<>();
        if (versionId == null) return out;
        List<SemanticTable> tables = tableRepository.findByVersionIdOrderByNameAsc(versionId).stream()
                .filter(m -> m.getUniverseSourceId() != null)
                .filter(m -> flagged.contains(DriftDetector.scopeOf(m.getUniverseSourceId(), m.getSchemaName(), m.getTableName())))
                .toList();
        if (tables.isEmpty()) return out;
        Set<Long> ids = tables.stream().map(SemanticTable::getTableId).collect(Collectors.toSet());
        Map<Long, List<SemanticColumn>> columns = columnRepository.findByVersionIdOrderByNameAsc(versionId).stream()
                .filter(c -> ids.contains(c.getTableId()))
                .collect(Collectors.groupingBy(SemanticColumn::getTableId));
        for (SemanticTable m : tables) {
            Map<String, ColumnVisibility> cols = new TreeMap<>();
            for (SemanticColumn c : columns.getOrDefault(m.getTableId(), List.of())) {
                if (Strings.blankToNull(c.getColumn()) != null) cols.put(lower(c.getColumn()), c.getVisibility());
            }
            out.put(DriftDetector.scopeOf(m.getUniverseSourceId(), m.getSchemaName(), m.getTableName()),
                    new Shape(m.getUniverseSourceId(), Strings.blankToNull(m.getDbName()), cols,
                            sourceCommentHelper.read(versionId, m.getTableId()).orElse(null)));
        }
        return out;
    }

    // 가져오기가 읽지 않은 schema·table 은 실패로 답한다 — 빈 목록이면 "없음" 으로 읽힌다.
    private static DriftDetector.Catalog held(TablesImportedFromDb event) {
        return new DriftDetector.Catalog() {
            @Override
            public List<DbTableMetadataDto> tables(String schema) {
                if (!sameSchema(schema, event.schema())) throw new IllegalStateException("schema not read: " + schema);
                return event.tables();
            }

            @Override
            public List<DbColumnMetadataDto> columns(String tableName, String schema) {
                return event.columnsByTable().entrySet().stream()
                        .filter(e -> lower(e.getKey()).equals(lower(tableName)))
                        .map(Map.Entry::getValue)
                        .findFirst()
                        .orElseThrow(() -> new IllegalStateException("table not read: " + tableName));
            }
        };
    }

    private Long universeOf(Long versionId) {
        return versionId == null ? null
                : versionQueryService.findVersionById(versionId).map(LayerVersion::getUniverseId).orElse(null);
    }

    private static boolean sameSchema(String a, String b) {
        return Objects.equals(lower(Strings.blankToNull(a)), lower(Strings.blankToNull(b)));
    }

    private static String lower(String v) {
        return v == null ? null : v.toLowerCase(Locale.ROOT);
    }
}
