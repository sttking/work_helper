package com.daquv.quvi.service.sl.retrieval;

import java.util.ArrayList;
import com.daquv.quvi.service.sl.expr.ExprComments;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Service;

import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.SemanticExpression;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.service.sl.expr.ExprReferences;
import com.daquv.quvi.service.sl.expr.ExpressionExprAnalyzer;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * NL2SQL 프롬프트 expression scope 결정용 reference 인덱스 loader.
 *
 * <p>각 versionId 마다 {@code Map<exprBody, ExprReferences>} 를 한 번 SQL 분석으로
 * 계산해 cache 한다 — expr 본문이 실제 어느 table/column 을 참조하는지(별칭 해소 포함)를
 * {@code ExpressionScopeResolver} 가 조회해, 선택 semantic table 밖 테이블의 expression 이 프롬프트에
 * 누출되는 것을 막는다.
 *
 * <p>lifecycle 은 {@link ExpressionRetrieverLoader} / {@link ExpressionEvalCaseLabelLoader} 와
 * 동일하게 SL Version 단위 — expression set/본문이
 * 바뀌면 {@link #invalidate(Long)}, 다음 read 가 lazy full rebuild.
 *
 * <p>cold-build 는 그 version 의 모든 expr 를 analyze 하므로 비용이 있다. label loader 의
 * match cold-build 와 같은 first-request 비용 프로파일이며, analyze 는 chunk 병렬로 억제한다
 * ({@link ExpressionExprAnalyzer#analyzeReferences}).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ExpressionReferenceIndexLoader {

    private final SemanticExpressionRepository expressionRepository;
    private final LayerVersionRepository layerVersionRepository;
    private final ExpressionExprAnalyzer expressionExprAnalyzer;

    private final Map<Long, Map<String, ExprReferences>> cache = new ConcurrentHashMap<>();
    // 진행 중 build — warmup 과 lazy load 가 cold 구간에 겹쳐 같은 version 을 N 번 분석하지 않도록 공유한다.
    private final Map<Long, CompletableFuture<Map<String, ExprReferences>>> inFlight = new ConcurrentHashMap<>();

    public Map<String, ExprReferences> load(Long versionId) {
        return load(versionId, null);
    }

    /**
     * {@link #load(Long)} 와 동일하되, cold-build 시 분석에 쓸 client 를 명시
     * 주입한다. NL2SQL 프롬프트 경로처럼 SecurityContext 가 없는 async worker thread 에서 userId
     * 해석 실패로 build 가 throw 되는 것을 막는다. cache hit 시엔 client 를 쓰지 않는다.
     */
    public Map<String, ExprReferences> load(Long versionId, SqlAnalysisService analysisOverride) {
        if (versionId == null) {
            return Map.of();
        }
        Map<String, ExprReferences> cached = cache.get(versionId);
        if (cached != null) {
            return cached;
        }
        // computeIfAbsent 로 build 를 돌리지 않는다: blocking 분석 동안 CHM bin lock 을 잡게 된다. 빈 future 를
        // putIfAbsent 로 먼저 세우고 build 는 처음 도착한 호출자 스레드가 돈다 — 뒤에 온 호출자는 그 future 를
        // 기다린다(analysisOverride 는 먼저 온 쪽 것, 결과는 같다).
        CompletableFuture<Map<String, ExprReferences>> mine = new CompletableFuture<>();
        CompletableFuture<Map<String, ExprReferences>> running = inFlight.putIfAbsent(versionId, mine);
        if (running != null) {
            return await(running);
        }
        return buildAs(versionId, analysisOverride, mine);
    }

    /**
     * 미리 데우기 — 그 version 이 이미 cache 에 있거나 다른 호출자가 build 중이면 기다리지 않고 곧바로 돌아온다.
     *
     * <p>trap: warmup 은 공유 {@code dbExecutor} 에서 돈다. 여기서 진행 중 build 를 기다리면 같은 version 으로 몰린
     * 요청 수만큼 풀 스레드가 대기로 묶이고, build 가 그 풀에 내는 분석이 돌 스레드가 없어 서로 영원히 기다린다.
     */
    public void warm(Long versionId, SqlAnalysisService analysisOverride) {
        if (versionId == null || cache.containsKey(versionId)) {
            return;
        }
        CompletableFuture<Map<String, ExprReferences>> mine = new CompletableFuture<>();
        if (inFlight.putIfAbsent(versionId, mine) != null) {
            return;
        }
        buildAs(versionId, analysisOverride, mine);
    }

    private Map<String, ExprReferences> buildAs(Long versionId, SqlAnalysisService analysisOverride,
                                                CompletableFuture<Map<String, ExprReferences>> mine) {
        try {
            // putIfAbsent 직전에 다른 build 가 끝나 cache 에 넣고 inFlight 를 비웠을 수 있다.
            Map<String, ExprReferences> built = cache.get(versionId);
            if (built == null) {
                Map<String, ExprReferences> result = build(versionId, analysisOverride);
                built = result;
                // build 중 invalidate 됐으면(future 가 내려졌으면) 바뀌기 전 결과라 cache 에 두지 않는다.
                // invalidate 가 inFlight 를 먼저 내리므로 같은 bin lock 안에서 확인해야 그 사이에 끼지 않는다.
                inFlight.computeIfPresent(versionId, (k, f) -> {
                    if (f == mine) cache.put(k, result);
                    return f;
                });
            }
            mine.complete(built);
            return built;
        } catch (RuntimeException | Error e) {
            // 실패한 future 는 아래 finally 에서 내려가므로 다음 호출이 새로 build 한다.
            mine.completeExceptionally(e);
            throw e;
        } finally {
            inFlight.remove(versionId, mine);
        }
    }

    private static Map<String, ExprReferences> await(CompletableFuture<Map<String, ExprReferences>> running) {
        try {
            return running.join();
        } catch (CompletionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof RuntimeException re) throw re;
            if (cause instanceof Error err) throw err;
            throw e;
        }
    }

    public void invalidate(Long versionId) {
        if (versionId == null) return;
        // 진행 중 build 는 바뀌기 전 본문을 읽었을 수 있다 — 이후 호출자가 그것에 합류하지 않게 내린다.
        inFlight.remove(versionId);
        if (cache.remove(versionId) != null) {
            log.debug("[ExpressionReferenceIndexLoader] cache invalidated for versionId={}", versionId);
        }
    }

    /** Universe 단위 광역 변경 (SL import, main revert 등) — 그 Universe 의 모든 version wipe. */
    public void invalidateByUniverseId(Long universeId) {
        if (universeId == null) return;
        int n = 0;
        for (LayerVersion lv : layerVersionRepository.findByUniverseIdOrderByVersionDesc(universeId)) {
            inFlight.remove(lv.getVersionId());
            if (cache.remove(lv.getVersionId()) != null) n++;
        }
        if (n > 0) {
            log.debug("[ExpressionReferenceIndexLoader] universeId={} invalidated {} version caches",
                    universeId, n);
        }
    }

    public void invalidateAll() {
        int size = cache.size();
        inFlight.clear();
        cache.clear();
        if (size > 0) {
            log.info("[ExpressionReferenceIndexLoader] cache fully invalidated ({} versions)", size);
        }
    }

    private Map<String, ExprReferences> build(Long versionId, SqlAnalysisService analysisOverride) {
        long start = System.currentTimeMillis();
        List<SemanticExpression> expressions =
                expressionRepository.findByVersionIdOrderByExpressionIdAsc(versionId);
        if (expressions.isEmpty()) {
            return Map.of();
        }
        List<String> bodies = new ArrayList<>(expressions.size());
        for (SemanticExpression e : expressions) {
            String body = e.getExpr();
            if (body != null && !body.isBlank()) {
                bodies.add(body);
            }
        }
        if (bodies.isEmpty()) {
            return Map.of();
        }

        // 본문마다 그것이 읽는 소스의 방언으로 읽는다 — 분석기가 고른다.
        Map<String, ExprReferences> analyzed =
                expressionExprAnalyzer.analyzeReferences(versionId, bodies, analysisOverride);
        // 인용 괄호를 벗긴 키로 둔다 — 조회하는 쪽(scope 판정)이 agent 표면의 글로 짚어도 같은 항목이 나온다.
        Map<String, ExprReferences> index = new HashMap<>(analyzed.size());
        analyzed.forEach((body, refs) -> index.put(ExprComments.keyOf(body), refs));

        // empty refs(tables·columns 모두 빈) 카운트는 진단용으로만 info 로그에 남긴다. catastrophic
        // 실패(dialect 전역 오설정 등)는 같은 분석기를 쓰는 ExecuteSql 단계에서 hard fail 로
        // 먼저 드러나므로 여기서 별도 경보를 울리지 않는다. sparse 한 per-expr 파싱 실패는 의도된
        // graceful keep 이다.
        int emptyRefs = 0;
        for (ExprReferences r : index.values()) {
            if (r == null || (r.tables().isEmpty() && r.columns().isEmpty())) emptyRefs++;
        }
        log.info("[ExpressionReferenceIndexLoader] build versionId={} expressions={} indexed={} emptyRefs={} in {} ms",
                versionId, bodies.size(), index.size(), emptyRefs, System.currentTimeMillis() - start);
        return index;
    }
}
