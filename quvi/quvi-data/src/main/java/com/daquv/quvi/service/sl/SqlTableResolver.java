package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.expr.ExprReferences;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.sl.manifest.ActiveMainManifestCache;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * SQL 정적 분석으로 추출한 참조 table 식별자({@link ExprReferences})를
 * 해당 SL version 의 semantic table 로 역매핑한다.
 *
 * <p>매칭은 semantic table 의 {@code name}(논리명/wrapping)과 {@code tableName}(물리)을 <b>둘 다</b>
 * 소문자 인덱싱해 vocabulary 에 무관하게 잡는다 — 입력 SQL 이 agent 가 쓴 wrapping 이름이든 실제
 * 실행된 물리 이름이든 동일하게 semantic table 로 떨어진다 (wrapping 식별 규칙).
 * {@code SemanticService.findNameLabelMapByVersionId} 가 semantic column 을 name·column 양쪽으로 인덱싱하는
 * 것과 같은 정신의 semantic table 레벨 version.
 */
@Service
@RequiredArgsConstructor
public class SqlTableResolver {

    private final SemanticTableRepository semanticTableRepository;
    private final LayerVersionRepository layerVersionRepository;
    private final ActiveMainManifestCache activeMainManifestCache;

    /**
     * @param referencedTables references.tables (qualified 가능 — {@code schema.table})
     * @return 매핑된 canonical semantic table 이름 집합 + 매핑 실패한 table 식별자 집합
     */
    public Result resolve(Long versionId, Set<String> referencedTables) {
        TableResult resolved = resolveTables(versionId, referencedTables);
        Set<String> semanticTableNames = new LinkedHashSet<>();
        for (SemanticTable m : resolved.tables()) {
            semanticTableNames.add(m.getName());
        }
        return new Result(semanticTableNames, resolved.unresolvedTables());
    }

    /**
     * 이 version 이 이미 쓰고 있는 이름 전부 — semantic table 논리명과 물리 테이블명 <b>둘 다</b>.
     *
     * <p>federation 적재명이 피해야 할 이름공간이 곧 이 집합이다. 위 색인이 두 키를 같이 잡으므로,
     * 한쪽만 피한 적재명은 다른 쪽으로 같은 모호성을 도로 들여온다 — 적재본을 가리키는 이름이
     * semantic table 로도 풀리면 그 문장은 다시 두 뜻을 갖는다.
     */
    public Set<String> reservedNames(Long versionId) {
        if (versionId == null) {
            return Set.of();
        }
        return indexOf(versionId).reservedNames();
    }

    /**
     * {@link #resolve} 와 같은 매칭인데 이름 대신 semantic table 을 낸다 — 소스 좌표({@code universeSourceId})가
     * 필요한 호출자용.
     *
     * @return 참조 순서를 보존한 semantic table 목록. 같은 semantic table 을 여러 식별자가 가리켜도 1건이다
     */
    public TableResult resolveTables(Long versionId, Set<String> referencedTables) {
        Map<String, List<SemanticTable>> index = versionId == null ? Map.of() : indexOf(versionId).byName();

        // 같은 semantic table 을 논리·물리 두 이름이 가리켜도 1건이다. 식별은 참조 동등성으로 한다 —
        // semantic table 은 값이 아니라 행이고, 아직 저장 전이면 id 도 없다.
        Set<SemanticTable> hits = new LinkedHashSet<>();
        Set<String> unresolved = new LinkedHashSet<>();
        Map<String, List<SemanticTable>> candidates = new LinkedHashMap<>();
        if (referencedTables != null) {
            for (String table : referencedTables) {
                if (table == null || table.isBlank()) {
                    continue;
                }
                List<SemanticTable> found = index.get(normalize(table));
                if (found == null) {
                    // qualified 참조 (schema.table / db.schema.table) → 마지막 세그먼트로 재시도
                    String bare = stripQualifier(table);
                    if (!bare.equals(table)) {
                        found = index.get(normalize(bare));
                    }
                }
                if (found != null) {
                    hits.addAll(representatives(narrowBySchema(found, table), table));
                    candidates.put(table, List.copyOf(found));
                } else {
                    unresolved.add(table);
                }
            }
        }
        return new TableResult(List.copyOf(hits), unresolved, candidates);
    }

    /** 참조 하나의 대표 — {@code narrowed} 는 {@link #narrowBySchema} 를 거친, 비어 있지 않은 후보다. */
    static List<SemanticTable> representatives(List<SemanticTable> narrowed, String reference) {
        SemanticTable first = narrowed.get(0);
        // 같은 소스에 schema 만 다른 동명 테이블은 문장만으로 어느 쪽인지 정할 수 없다 — 둘 다 관련 semantic table 이다.
        // 대표가 논리 이름으로 맞았으면 그것이 이긴다(물리 이름이 같은 다른 semantic table 은 다른 테이블이다).
        String bare = stripQualifier(reference);
        if (!bare.equalsIgnoreCase(first.getTableName())) {
            return List.of(first);
        }
        return narrowed.stream()
                .filter(m -> m == first || Objects.equals(m.getUniverseSourceId(), first.getUniverseSourceId())
                        && bare.equalsIgnoreCase(m.getTableName()))
                .toList();
    }

    // execute_sql 한 문장이 소스 유도·Access Rule 의 소스 판정·적재명 회피로 이 색인을 여러 번 찾는다. main 은 manifest 와
    // 같은 조건으로 한 번만 짓는다 — 캐시에 있으면 main 이라 다시 묻지 않는다. branch 는 같은 id 아래서 편집되므로 매번 읽는다.
    private TableIndex indexOf(Long versionId) {
        TableIndex cached = activeMainManifestCache.cachedTableIndex(versionId);
        if (cached != null) {
            return cached;
        }
        if (!insideWriteTransaction() && isMainCommit(versionId)) {
            return activeMainManifestCache.getOrLoadTableIndex(versionId, () -> buildIndex(versionId));
        }
        return buildIndex(versionId);
    }

    // why: 쓰기 트랜잭션 안의 main 은 커밋 전이라 내용이 바뀔 수 있다(merge 는 새 main 에 옛 main 을 복사한 뒤 diff 를
    // 적용한다). 여기서 캐시에 넣으면 diff 적용 전 색인이 그 versionId 로 남는다.
    private static boolean insideWriteTransaction() {
        return TransactionSynchronizationManager.isActualTransactionActive()
                && !TransactionSynchronizationManager.isCurrentTransactionReadOnly();
    }

    private boolean isMainCommit(Long versionId) {
        return layerVersionRepository.findById(versionId)
                .map(v -> LayerVersion.MAIN_BRANCH_NAME.equals(v.getBranchName()))
                .orElse(false);
    }

    private TableIndex buildIndex(Long versionId) {
        List<SemanticTable> tables = semanticTableRepository.findByVersionIdOrderByNameAsc(versionId);

        // 한 키를 여러 소스의 semantic table 이 가리키면 목록 맨 앞(먼저 등장한 쪽)의 소스가 대표다. source 가 다른 동명 table 은
        // 정상 상태라, 대표만 보고 소스를 고르는 호출자는 후보 전부(candidates)를 함께 본다.
        Map<String, List<SemanticTable>> index = new HashMap<>();
        Set<String> reserved = new LinkedHashSet<>();
        for (SemanticTable m : tables) {
            String name = m.getName();
            if (name != null && !name.isBlank()) {
                addCandidate(index, normalize(name), m);
                reserved.add(name);
            }
            String tableName = m.getTableName();
            if (tableName != null && !tableName.isBlank()) {
                addCandidate(index, normalize(tableName), m);
                reserved.add(tableName);
            }
        }
        Map<String, List<SemanticTable>> byName = new HashMap<>();
        index.forEach((key, found) -> byName.put(key, List.copyOf(found)));
        return new TableIndex(Collections.unmodifiableMap(byName), Collections.unmodifiableSet(reserved));
    }

    /** {@code schema.table} 로 쓴 참조면 그 schema 의 semantic table 로 좁힌다. 맞는 것이 없으면 그대로 둔다. */
    public static List<SemanticTable> narrowBySchema(List<SemanticTable> found, String reference) {
        int dot = reference.lastIndexOf('.');
        if (found.size() < 2 || dot <= 0) {
            return found;
        }
        String qualifier = reference.substring(0, dot);
        String schema = qualifier.substring(qualifier.lastIndexOf('.') + 1).trim();
        List<SemanticTable> narrowed = found.stream()
                .filter(m -> schema.equalsIgnoreCase(m.getSchemaName()) || schema.equalsIgnoreCase(m.getDbName()))
                .toList();
        return narrowed.isEmpty() ? found : narrowed;
    }

    private static void addCandidate(Map<String, List<SemanticTable>> index, String key, SemanticTable m) {
        List<SemanticTable> list = index.computeIfAbsent(key, k -> new ArrayList<>());
        if (list.stream().noneMatch(existing -> existing == m)) {
            list.add(m);
        }
    }

    private static String normalize(String s) {
        return s.trim().toLowerCase(Locale.ROOT);
    }

    private static String stripQualifier(String table) {
        int idx = table.lastIndexOf('.');
        return idx >= 0 ? table.substring(idx + 1) : table;
    }

    public record Result(Set<String> semanticTableNames, Set<String> unresolvedTables) {}

    /**
     * 한 version 의 semantic table 색인. main 이면 요청 사이에 공유되므로 불변이다 — 담긴 semantic table 을 고치지 않는다.
     *
     * @param byName 정규화한 논리명·물리 테이블명 → 그 이름의 semantic table 전부(먼저 등장한 쪽이 앞)
     */
    public record TableIndex(Map<String, List<SemanticTable>> byName, Set<String> reservedNames) {}

    /**
     * @param tables     참조마다 대표 semantic table — 한 이름을 여러 소스의 semantic table 이 가리키면 먼저 등장한 쪽의 소스, 그 소스 안에서
     *                   schema 만 다른 동명 테이블이면 그 전부다
     * @param candidates 풀린 참조 식별자 → 그 이름이 가리키는 semantic table 전부(대표가 맨 앞)
     */
    public record TableResult(List<SemanticTable> tables, Set<String> unresolvedTables,
                              Map<String, List<SemanticTable>> candidates) {

        public TableResult(List<SemanticTable> tables, Set<String> unresolvedTables) {
            this(tables, unresolvedTables, Map.of());
        }
    }
}
