package com.daquv.quvi.service.sl.retrieval;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Service;

import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.SemanticJoin;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.SemanticJoinRepository;
import com.daquv.quvi.service.sl.ColumnRef;
import com.daquv.quvi.service.sl.QueryableTables;
import com.daquv.quvi.service.sl.expr.ExprReferences;
import com.daquv.quvi.service.sl.expr.JoinExprAnalyzer;
import com.daquv.quvi.service.sl.SemanticIdentityHelper;
import com.daquv.quvi.service.sl.SemanticIdentityHelper.TableIndex;
import com.daquv.quvi.service.sl.VersionCacheGeneration;
import com.daquv.quvi.service.sl.VersionCacheTtl;
import com.daquv.quvi.service.sql.analyze.SelectAliasTrace;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * semantic table retrieval 의 클러스터 확장이 쓰는 join 인접 인덱스 loader.
 *
 * <p>인접 판정은 <b>SQL 분석기의 references 다 — expr 텍스트의 이름 포함이 아니다.</b>
 * join 엣지에는 양끝이 저장돼 있지 않고 {@code expr} 한 줄이 join 절 전체라, 이름이 다른 이름의
 * 부분 문자열이거나 description·alias 에 우연히 등장하면 없는 엣지가 생기고 그 오차가 확장
 * 임계(차수 &gt; 예산/2) 판정을 뒤집는다. {@code ExpressionScopeResolver} 가 expression scope 에
 * 대해 내린 것과 같은 결정이다.
 *
 * <p>lifecycle 은 {@link TableRetrieverLoader} 와 같은 SL Version 단위 — join·semantic table·semantic column 이 바뀌면
 * {@link #invalidate(Long)}, 다음 read 가 lazy full rebuild.
 *
 * <p>cold-build 는 그 version 의 모든 join expr 를 analyze 하므로 첫 요청에 비용이 있다
 * ({@code ExpressionReferenceIndexLoader} 와 같은 프로파일이며 join 은 expression 보다 수가 적다).
 * 분석 실패·분석기 부재는 <b>던지지 않고 빈 인접</b>이 된다 — 확장이 안 돌 뿐 좁힘은 종전대로 동작한다.
 * 그 빈 인접은 cache 하지 않아 다음 read 가 다시 build 한다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class JoinAdjacencyIndexLoader {

    private final SemanticJoinRepository joinRepository;
    private final QueryableTables queryableTables;
    private final LayerVersionRepository layerVersionRepository;
    private final JoinExprAnalyzer joinExprAnalyzer;

    private final Map<Long, JoinAdjacencyIndex> cache = new ConcurrentHashMap<>();
    private final VersionCacheTtl ttl = new VersionCacheTtl();
    private final VersionCacheGeneration generation = new VersionCacheGeneration();

    // join 이 같다고 건 물리 컬럼 쌍 — 인접과 수명이 같아 같은 자리에서 버린다. 조합 Code Mapping 이 있는
    // version 에서만 읽히므로 따로 lazy 하게 든다.
    private final Map<Long, List<SelectAliasTrace.ColumnEquality>> equalityCache = new ConcurrentHashMap<>();

    public JoinAdjacencyIndex load(Long versionId) {
        return load(versionId, null);
    }

    /**
     * @param analysisOverride cold-build 에 쓸 client. NL2SQL 프롬프트 경로처럼 SecurityContext 가
     *        없는 worker thread 를 위한 슬롯이다. cache hit 시엔 쓰지 않는다.
     */
    public JoinAdjacencyIndex load(Long versionId, SqlAnalysisService analysisOverride) {
        if (versionId == null) {
            return JoinAdjacencyIndex.empty();
        }
        if (ttl.renew(versionId)) {
            invalidate(versionId);
        }
        // computeIfAbsent 미사용: build 가 blocking 분석 호출이라 CHM bin lock 을 길게 잡지 않는다.
        // 동시 호출 시 드물게 두 번 build 되지만 결과는 같다.
        JoinAdjacencyIndex cached = cache.get(versionId);
        if (cached != null) {
            return cached;
        }
        long gen = generation.of(versionId);
        JoinAdjacencyIndex built;
        try {
            built = build(versionId, analysisOverride);
        } catch (Exception e) {
            // 확장은 recall 을 늘리는 장치라 실패해도 좁힘 자체는 살아야 한다. 빈 인접은 이 호출에만 돌려주고 cache 에
            // 넣지 않는다 — 넣으면 일시 실패 한 번이 TTL 동안 그 version 의 모든 질문에서 확장을 끈다.
            log.warn("[JoinAdjacencyIndexLoader] build 실패 — versionId={}, 확장 없이 진행: {}",
                    versionId, e.toString());
            return JoinAdjacencyIndex.empty();
        }
        putUnlessInvalidated(cache, versionId, gen, built);
        return built;
    }

    /**
     * 그 version 의 join 이 같다고 건 물리 컬럼 쌍. 읽지 못하면 던지고 아무것도 cache 하지 않는다 — 빈 목록은
     * "같다고 건 join 이 없다" 하나뿐이다.
     */
    public List<SelectAliasTrace.ColumnEquality> columnEqualities(Long versionId) {
        if (versionId == null) {
            return List.of();
        }
        if (ttl.renew(versionId)) {
            invalidate(versionId);
        }
        List<SelectAliasTrace.ColumnEquality> cached = equalityCache.get(versionId);
        if (cached != null) {
            return cached;
        }
        long gen = generation.of(versionId);
        // 인접과 달리 삼키지 않는다 — 빈 목록은 역매핑에서 "근거 없음"이라, 실패가 조합 코드를 말없이 코드로 남긴다.
        List<String> bodies = joinRepository.findByVersionIdOrderByNameAsc(versionId).stream()
                .map(SemanticJoin::getExpr)
                .filter(expr -> expr != null && !expr.isBlank())
                .toList();
        List<SelectAliasTrace.ColumnEquality> built =
                List.copyOf(joinExprAnalyzer.columnEqualities(versionId, bodies));
        putUnlessInvalidated(equalityCache, versionId, gen, built);
        return built;
    }

    // build 중 invalidate 됐으면 바뀌기 전 join 으로 만든 값이다 — 그 무효화는 지울 entry 가 없었으니 여기서 넣지 않아야
    // 다음 편집까지(또는 TTL 까지) 옛 값이 남지 않는다. 확인과 put 이 한 compute 안이라 그 사이에 끼는 무효화의 remove 는
    // put 뒤로 줄을 선다.
    private <V> void putUnlessInvalidated(Map<Long, V> target, Long versionId, long gen, V value) {
        target.compute(versionId, (k, cur) -> generation.of(k) == gen ? value : cur);
    }

    public void invalidate(Long versionId) {
        if (versionId == null) return;
        generation.bump(versionId);
        ttl.forget(versionId);
        equalityCache.remove(versionId);
        if (cache.remove(versionId) != null) {
            log.debug("[JoinAdjacencyIndexLoader] cache invalidated for versionId={}", versionId);
        }
    }

    public void invalidateByUniverseId(Long universeId) {
        if (universeId == null) return;
        int n = 0;
        for (LayerVersion lv : layerVersionRepository.findByUniverseIdOrderByVersionDesc(universeId)) {
            generation.bump(lv.getVersionId());
            ttl.forget(lv.getVersionId());
            equalityCache.remove(lv.getVersionId());
            if (cache.remove(lv.getVersionId()) != null) n++;
        }
        if (n > 0) {
            log.debug("[JoinAdjacencyIndexLoader] universeId={} invalidated {} version caches",
                    universeId, n);
        }
    }

    public void invalidateAll() {
        int size = cache.size();
        generation.bumpAll();
        ttl.clear();
        cache.clear();
        equalityCache.clear();
        if (size > 0) {
            log.info("[JoinAdjacencyIndexLoader] cache fully invalidated ({} versions)", size);
        }
    }

    private JoinAdjacencyIndex build(Long versionId, SqlAnalysisService analysisOverride) {
        long start = System.currentTimeMillis();
        List<SemanticJoin> joins = joinRepository.findByVersionIdOrderByNameAsc(versionId);
        if (joins.isEmpty()) {
            return JoinAdjacencyIndex.empty();
        }
        // INCLUDED semantic column 이 없는 semantic table 은 정점도 이웃도 아니다 — 프롬프트가 버릴 테이블이 예산 자리를 먹고,
        // seed 의 차수를 올려 보이는 이웃까지 확장에서 떨어뜨린다.
        QueryableTables.Split split = queryableTables.of(versionId);
        List<SemanticTable> semanticTables = split.queryable();
        if (semanticTables.size() < 2) {
            return JoinAdjacencyIndex.empty();
        }

        List<String> bodies = new ArrayList<>(joins.size());
        for (SemanticJoin j : joins) {
            if (j.getExpr() != null && !j.getExpr().isBlank()) {
                bodies.add(j.getExpr());
            }
        }
        if (bodies.isEmpty()) {
            return JoinAdjacencyIndex.empty();
        }

        // 조각마다 그것이 읽는 소스의 방언으로 읽는다 — 분석기가 고른다.
        Map<String, ExprReferences> refsByExpr = joinExprAnalyzer.analyzeReferences(
                versionId, bodies, analysisOverride);

        // 물리명이 여러 semantic table 에 걸리면(다른 schema 의 동명 테이블) 어느 정점도 아니다 — 둘 다 이웃으로 잇으면
        // 확장이 있지도 않은 경로로 다른 schema 의 테이블을 끌어온다. 그래서 이름 해소는 가린 semantic table 까지 넣고 한다 —
        // 빼면 가린 쪽을 가리키던 물리명이 보이는 동명 테이블로 풀린다.
        TableIndex tableIndex = SemanticIdentityHelper.tableIndex(split.all());
        Map<String, Set<String>> adjacency = new HashMap<>();
        int edges = 0;
        int unresolved = 0;
        for (String body : bodies) {
            Set<String> tables = referencedTables(refsByExpr.get(body));
            // 한 expr 이 참조하는 semantic table 전체를 서로 이웃으로 본다 — expr 이 LATERAL·다중 join 을
            // 담을 수 있어 엣지에 2-정점 보장이 없다.
            List<String> touched = new ArrayList<>(2);
            for (SemanticTable m : semanticTables) {
                if (tables.stream().anyMatch(t -> tableIndex.refersTo(t, m))) {
                    touched.add(m.getName());
                }
            }
            if (touched.size() < 2) {
                unresolved++;
                continue;
            }
            for (int i = 0; i < touched.size(); i++) {
                for (int k = i + 1; k < touched.size(); k++) {
                    JoinAdjacencyIndex.link(adjacency, touched.get(i), touched.get(k));
                    edges++;
                }
            }
        }

        // 표기를 그대로 보존하려고 LinkedHashSet 을 쓴 뒤 불변으로 굳힌다.
        Map<String, Set<String>> frozen = new HashMap<>(adjacency.size());
        for (Map.Entry<String, Set<String>> e : adjacency.entrySet()) {
            frozen.put(e.getKey(), new LinkedHashSet<>(e.getValue()));
        }
        log.info("[JoinAdjacencyIndexLoader] build versionId={} joins={} tables={} nodes={} edges={} unresolved={} in {} ms",
                versionId, bodies.size(), semanticTables.size(), frozen.size(), edges, unresolved,
                System.currentTimeMillis() - start);
        return new JoinAdjacencyIndex(frozen);
    }

    // 술어만 있는 조각(`a.id = b.a_id`)과 JOIN 절 조각의 바깥 쪽 테이블은 FROM 없이 `TABLE.col` 로만 등장한다 —
    // 그 한정자는 columns 에만 남고 tables 에 오르지 않아, tables 만 보면 엣지가 사라진다.
    private static Set<String> referencedTables(ExprReferences refs) {
        if (refs == null) {
            return Set.of();
        }
        Set<String> names = new HashSet<>(refs.tables());
        for (ColumnRef ref : refs.columns()) {
            if (ref.table() != null) {
                names.add(ref.table());
            }
        }
        return names;
    }
}
