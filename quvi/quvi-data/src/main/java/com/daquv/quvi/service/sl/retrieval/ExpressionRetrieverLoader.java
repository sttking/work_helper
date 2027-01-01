package com.daquv.quvi.service.sl.retrieval;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;

import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import com.daquv.quvi.entity.SemanticExpression;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.service.sl.retrieval.ExpressionRetriever.Entry;
import com.daquv.quvi.service.sl.expr.ExprComments;
import com.daquv.quvi.service.sl.DescriptionCitations;
import com.daquv.quvi.service.sl.VersionCacheTtl;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
@RequiredArgsConstructor
public class ExpressionRetrieverLoader {

    private final SemanticExpressionRepository expressionRepository;
    private final RetrievalConfigService retrievalConfigService;
    private final ExpressionEvalCaseLabelLoader evalCaseLabelLoader;
    private final LabelCacheWarmupTrigger labelWarmup;

    private final Map<Long, Indexed> cache = new ConcurrentHashMap<>();
    private final VersionCacheTtl ttl = new VersionCacheTtl();
    // 색인은 bin lock 밖에서 짓는다 — build 중 지나간 invalidate 를 알아채 그 결과를 담지 않으려고 센다.
    // 다른 version 의 invalidate 에도 한 번 담지 않게 되지만, 다음 호출은 지어진 라벨로 다시 지을 뿐이다.
    private final AtomicLong invalidations = new AtomicLong();
    // 라벨 cold build(전 gold SQL × 전 Expression 매칭)는 수십 초다. 지문·델타 캐시가 걸리는 build(merge 직후)는
    // 대개 이 안에 끝나 첫 질문도 gold 질문 corpus 를 갖고, 재기동 직후처럼 통째로 다시 짓는 build 만 질문을 놓아 준다.
    private Duration labelWait = Duration.ofSeconds(2);

    public ExpressionRetriever load(Long versionId) {
        if (versionId == null) {
            return new ExpressionRetriever(List.of(), List.of(),
                    TextRetriever.DEFAULT_BM25_WEIGHT, TextRetriever.DEFAULT_PAIRWISE_WEIGHT);
        }
        if (ttl.renew(versionId)) {
            invalidate(versionId);
        }
        Indexed cached = cache.get(versionId);
        if (cached != null && cached.withLabels()) {
            return cached.retriever();
        }
        // computeIfAbsent 로 짓지 않는다: 라벨 cold build 는 수십 초 걸리는 분석이라 그동안 bin lock 을 잡으면
        // 같은 version 의 invalidate(Eval Case 저장, TTL 갱신)가 그 끝까지 묶인다. 동시 호출이면 드물게 두 번 짓는다.
        long seen = invalidations.get();
        Map<Long, String> corpus = evalCaseLabelLoader.loadCorpusByExpressionId(versionId);
        // 라벨 build 가 전 chunk 실패로 끝나면 label loader 는 담지 않고 빈 corpus 를 돌려준다 — 그걸로 지은 색인을
        // 담으면 같은 캐시를 읽는 사용자 질문까지 TTL 동안 gold 질문 corpus 없이 검색한다.
        boolean withLabels = evalCaseLabelLoader.cachedCorpusByExpressionId(versionId).isPresent();
        ExpressionRetriever built = build(versionId, corpus);
        if (withLabels) {
            putUnlessInvalidated(versionId, new Indexed(built, true), seen);
        }
        return built;
    }

    /**
     * {@link #load} 와 같은 색인이되, Eval Case 라벨이 아직 없는 version 에서 그 cold build 를
     * {@code labelWait} 넘게 기다리지 않는다 — 넘기면 gold 질문 corpus 없이 지은 색인을 <b>캐시하지 않고</b>
     * 돌려주고, 라벨은 {@code dbExecutor} 에서 계속 짓는다. 사용자 질문의 프롬프트 경로 전용이다 — K 곡선·검색
     * 테스트처럼 런타임 corpus 를 재는 쪽이 이걸 쓰면 warm-up 중에 잰 값이 조용히 낮게 나온다.
     */
    public ExpressionRetriever loadForPrompt(Long versionId) {
        if (versionId == null) {
            return load(null);
        }
        if (ttl.renew(versionId)) {
            invalidate(versionId);
        }
        Indexed cached = cache.get(versionId);
        if (cached != null) {
            return cached.retriever();
        }
        long seen = invalidations.get();
        if (evalCaseLabelLoader.cachedCorpusByExpressionId(versionId).isEmpty()
                && !labelsSettleWithin(versionId)) {
            return build(versionId, Map.of());
        }
        // warm-up 이 실패로 끝났어도 여기서 다시 동기로 짓지 않는다 — 빈 corpus 로 캐시해 TTL 뒤에 다시 본다.
        // load 는 이 색인을 받지 않고 라벨부터 다시 짓는다.
        Optional<Map<Long, String>> labels = evalCaseLabelLoader.cachedCorpusByExpressionId(versionId);
        ExpressionRetriever built = build(versionId, labels.orElse(Map.of()));
        putUnlessInvalidated(versionId, new Indexed(built, labels.isPresent()), seen);
        return built;
    }

    private void putUnlessInvalidated(Long versionId, Indexed indexed, long seen) {
        // build 중 invalidate 가 지나갔으면 바뀌기 전 입력으로 지은 것이다. invalidate 는 세고 나서 지우므로
        // 세기 전에 담긴 것은 그 remove 가 지운다. 라벨을 실은 색인을 라벨 없는 색인으로 덮지 않는다.
        cache.compute(versionId, (k, old) -> invalidations.get() != seen
                || (old != null && old.withLabels() && !indexed.withLabels()) ? old : indexed);
    }

    private boolean labelsSettleWithin(Long versionId) {
        CompletableFuture<Void> warmup = labelWarmup.warmupAsync(versionId);
        try {
            warmup.get(labelWait.toMillis(), TimeUnit.MILLISECONDS);
            return true;
        } catch (TimeoutException e) {
            log.info("[ExpressionRetrieverLoader] versionId={} Eval Case 라벨을 짓는 중 — 이번 질문은 "
                    + "gold 질문 corpus 없이 검색한다", versionId);
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } catch (ExecutionException e) {
            return true;
        }
    }

    public void invalidate(Long versionId) {
        if (versionId == null) return;
        ttl.forget(versionId);
        invalidations.incrementAndGet();
        Indexed removed = cache.remove(versionId);
        if (removed != null) {
            log.debug("[ExpressionRetrieverLoader] cache invalidated for versionId={}", versionId);
        }
    }

    public void invalidateAll() {
        int size = cache.size();
        ttl.clear();
        invalidations.incrementAndGet();
        cache.clear();
        if (size > 0) {
            log.info("[ExpressionRetrieverLoader] cache fully invalidated ({} versions)", size);
        }
    }

    @EventListener
    public void onConfigChanged(RetrievalConfigChanged event) {
        if (event.domain() != RetrievalDomain.EXPRESSION) {
            return;
        }
        if (event.versionId() == null) {
            invalidateAll();
        } else {
            invalidate(event.versionId());
        }
    }

    /**
     * 색인은 {@link #build} 시점의 evalCase corpus 를 스냅샷한다 — corpus 소유자가 그것을 바꾸면
     * 여기도 버려야 한다. EvalCase CRUD 는 label cache 만 incremental 갱신하므로 데이터 변경
     * 이벤트({@code VersionChanged}) 가 뜨지 않는다 = 이 구독이 유일한 통보 경로.
     */
    @EventListener
    public void onCorpusChanged(ExpressionCorpusChanged event) {
        invalidate(event.versionId());
    }

    // withLabels — Eval Case 라벨이 label loader 에 담긴 뒤 그 corpus 로 지었는가. false 는 라벨 build 가 실패해
    // gold 질문 corpus 없이 지은 색인이다.
    private record Indexed(ExpressionRetriever retriever, boolean withLabels) {}

    // evalCasesByExpressionId — BM25 corpus 보강. 라벨 cache 를 autotuner 와 공유해 warm path 에서는 분석 호출 0.
    private ExpressionRetriever build(Long versionId, Map<Long, String> evalCasesByExpressionId) {
        List<SemanticExpression> expressions =
                expressionRepository.findByVersionIdOrderByExpressionIdAsc(versionId);

        List<Entry> entries = entriesOf(expressions, evalCasesByExpressionId);
        long duplicateBodyCount = expressions.stream()
                .filter(e -> e.getExpr() != null && !e.getExpr().isBlank()).count() - entries.size();
        if (duplicateBodyCount > 0) {
            log.warn("[ExpressionRetrieverLoader] versionId={} 에 동일 expr body 를 가진 중복 row {} 건 발견 — "
                    + "최소 expressionId 의 description 만 채택. 데이터 정합성 점검 필요.",
                    versionId, duplicateBodyCount);
        }

        Map<String, Double> weights = TextRetriever.weights(
                retrievalConfigService.resolveAll(versionId, RetrievalDomain.EXPRESSION));

        log.info("[ExpressionRetrieverLoader] build versionId={} entries={} bm25={} pairwise={}",
                versionId, entries.size(), weights.get(RetrievalConfigKeys.WEIGHT_BM25),
                weights.get(RetrievalConfigKeys.WEIGHT_PAIRWISE_SUM));
        return RetrievalSimulator.buildRetriever(entries, weights);
    }

    // 운영 색인과 tuner(GoldCaseLoader) 가 같은 entry 를 쓰도록 하는 유일한 조립 경로 — 따로 베끼면 tuner 가
    // 운영이 쓰지 않는 corpus 에 가중치를 맞춘다. expressions 는 expressionId 오름차순이어야 body 중복에서 최소 id 가 남는다.
    static List<Entry> entriesOf(List<SemanticExpression> expressions, Map<Long, String> evalCasesByExpressionId) {
        // expression identity = expr body — consumer가 body 기준으로 dedup하므로 K 슬롯 손실 방지 위해 여기서 미리 dedup.
        List<Entry> entries = new ArrayList<>(expressions.size());
        Set<String> seenBodies = new HashSet<>(expressions.size());
        for (SemanticExpression e : expressions) {
            String raw = e.getExpr();
            if (raw == null || raw.isBlank()) continue;
            // 키는 인용 괄호를 벗긴 expr — agent 표면(괄호 없음)과 저작 표면이 같은 항목을 짚는다.
            String body = ExprComments.keyOf(raw);
            if (!seenBodies.add(body)) continue;
            String evalCasesText = evalCasesByExpressionId.getOrDefault(e.getExpressionId(), "");
            // 인용 괄호는 저작용 표지 — 에이전트가 읽는 글과 같은 글로 점수를 매긴다
            entries.add(new Entry(e.getExpressionId(),
                    DescriptionCitations.strip(ExprComments.text(raw)), body,
                    evalCasesText));
        }
        return entries;
    }
}
