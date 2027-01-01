package com.daquv.quvi.service.sl.retrieval;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

import com.daquv.quvi.service.sl.expr.ExpressionMatcher.ExpressionCandidate;
import com.daquv.quvi.service.sl.expr.ExpressionMatcher.MatchExpressionsBatchItem;
import com.daquv.quvi.service.sl.expr.ExpressionMatcher.MatchExpressionsBatchOutcome;
import com.daquv.quvi.service.sl.expr.ExpressionMatcher.MatchExpressionsBatchResultItem;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.SemanticExpression;
import com.daquv.quvi.entity.EvalCase;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.sl.EvalCaseSqlAnalyzer;
import com.daquv.quvi.service.sl.VersionCacheGeneration;

import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.util.Hashes;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Expression retrieval BM25 corpus 보강용 라벨 loader.
 *
 * <p>각 versionId 마다 {@code Map<evalCaseId, Set<expressionId>>} 를 한 번 계산해서 cache 한다 —
 * GoldCaseLoader (autotuner) 와 ExpressionRetrieverLoader (production retriever) 가 같은
 * cache 를 공유하므로 같은 매칭 호출이 중복 발생하지 않는다.
 *
 * <p>⚠️ Cache 수명 — 아래를 부르지 않으면 낡은 라벨이 계속 나간다:
 * <ul>
 *   <li>{@code expression.expr (body)} / SL merge 등으로 version 의 expression set 이 바뀌면
 *       해당 versionId 전체 {@link #invalidate(Long)} (다음 read 가 lazy 로 full rebuild).
 *   <li>EvalCase CRUD 는 변경된 evalCaseId 만 incremental 갱신 — {@link #recomputeEvalCaseId} /
 *       {@link #removeEvalCaseIds}. 전체 rebuild 회피 (60-100s → ~30ms).
 * </ul>
 *
 * <p>무효화 뒤 rebuild 가 항상 분석을 타지는 않는다 — 입력 내용이 그대로면 지문 캐시에서
 * 그대로 돌려준다({@code buildByFingerprint}). merge 는 늘 새 versionId 를 만들지만 내용은 같은
 * 경우가 흔해서, 이게 없으면 merge 마다 cold build 를 통째로 다시 낸다.
 *
 * <p>계약: 여기 corpus 를 재료로 쓰는 다른 캐시가 있다({@link ExpressionRetrieverLoader} 의 BM25 색인).
 * 그래서 corpus 를 in-place 로 바꾸는 경로는 {@link ExpressionCorpusChanged} 를 publish 해야 한다 —
 * 소비자가 "누가 내 재료를 바꿨나" 를 각자 추적하면 재료가 늘 때마다 배선을 빠뜨린다(2026-07-30
 * incident: corpus 에 테스트케이스가 추가됐는데 EvalCase CRUD 가 retriever 색인을 안 비워 옛 문구로
 * 검색됐다).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ExpressionEvalCaseLabelLoader {

    private static final int BATCH_CHUNK_SIZE = 200;
    private static final int FINGERPRINT_CACHE_MAX = 8;

    private final SemanticExpressionRepository expressionRepository;
    private final EvalCaseRepository evalCaseRepository;
    private final TextStoreService textStoreService;
    private final EvalCaseSqlAnalyzer evalCaseSqlAnalyzer;
    private final LayerVersionRepository layerVersionRepository;
    private final UniverseService universeService;
    private final ApplicationEventPublisher eventPublisher;

    // 한 version 의 라벨과 파생 view 를 한 값으로 든다 — 갱신은 값 통째 교체, 무효화는 remove 한 번.
    private final Map<Long, VersionLabels> labelsByVersion = new ConcurrentHashMap<>();
    private final VersionCacheGeneration generation = new VersionCacheGeneration();
    // version 별 진행 중인 build — 끝나거나(실패 포함) 무효화되면 빠진다. 뒤에 온 호출자는 새로 build 하지 않고 이것을 기다린다.
    private final Map<Long, CompletableFuture<VersionLabels>> buildInFlight = new ConcurrentHashMap<>();
    // body 단위 매칭 델타 캐시 — 자세한 근거는 MatchDelta.
    private final MatchDelta matchDelta = new MatchDelta();

    /**
     * 입력 내용 지문 → 그 내용으로 만든 라벨.
     *
     * <p>versionId 가 아니라 <b>입력 내용</b>이 키다. merge 는 언제나 새 versionId 를 만들지만
     * 내용(expression body 집합 · gold SQL · 질문 · dialect)이 그대로면 라벨도 그대로이므로,
     * 여기 걸리면 분석 호출이 0 이 된다 — Branch 미리보기가 만든 결과가 merge 후 새 main 에서
     * 그대로 재사용된다 (원래는 Branch 캐시가 버려지고 새 main 이 cold build 를 다시 냈다).
     *
     * <p>stale 이 원리적으로 불가능하다: 입력이 달라지면 지문이 달라져 애초에 안 걸린다. 그래서
     * 무효화 대상이 아니다 — versionId 캐시의 무효화 경로들은 이 map 을 건드리지 않아야 한다.
     * (매칭 규칙 자체는 배포로만 바뀌는데 이 캐시는 in-memory 라 재기동에 사라진다.)
     */
    private final Map<String, Build> buildByFingerprint = Collections.synchronizedMap(
            new LinkedHashMap<>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Build> eldest) {
                    return size() > FINGERPRINT_CACHE_MAX;
                }
            });

    /**
     * gold SQL 한 건을 파싱해 본 결과 중 매칭 외의 사실.
     *
     * @param tables 참조 테이블 ({@code /sql/analyze} 의 references.tables 와 같은 규칙).
     * @param parseError 파싱 자체가 실패했으면 그 사유. null 이면 파싱은 성공했고 {@code tables}
     *        가 유효하다 — 빈 리스트는 "테이블 0개" 라는 사실이지 실패가 아니다.
     */
    public record GoldSqlFacts(List<String> tables, String parseError) {
        public GoldSqlFacts {
            tables = tables == null ? List.of() : List.copyOf(tables);
        }
    }

    /**
     * 매칭 <b>후보</b> 쪽 진단 — 결과가 아니라 입력이 성립했는지를 본다.
     *
     * @param skippedExpressionIds body 가 파싱되지 않아 후보에서 빠진 expression.
     *        이들은 어떤 gold SQL 과도 매칭될 수 없으므로 gold 라벨과 corpus 양쪽에서 사라진다 —
     *        "매칭 0건" 을 데이터 부재가 아니라 입력 결함으로 설명할 수 있게 하는 값이다.
     */
    public record CandidateDiag(int totalCandidates, List<Long> skippedExpressionIds) {
        public CandidateDiag {
            skippedExpressionIds = skippedExpressionIds == null
                    ? List.of() : List.copyOf(skippedExpressionIds);
        }

        static CandidateDiag empty() {
            return new CandidateDiag(0, List.of());
        }
    }

    public Map<Long, Set<Long>> loadExpectedByEvalCaseId(Long versionId) {
        if (versionId == null) return Map.of();
        return loaded(versionId).map(VersionLabels::expectedByEvalCaseId).orElse(Map.of());
    }

    /**
     * @return 라벨이 build 된 version 이면 그 진단, build 자체가 실패해 캐시가 없으면 empty —
     *         "후보 0개" 와 "아직 못 재봤다" 는 사유가 다르므로 섞지 않는다.
     */
    public Optional<CandidateDiag> loadCandidateDiag(Long versionId) {
        if (versionId == null) return Optional.empty();
        return loaded(versionId).map(VersionLabels::candidateDiag);
    }

    /**
     * evalCaseId → gold SQL 파싱 사실. expression 매칭과 <b>같은 분석</b>에서 나오므로
     * semantic table gold 라벨을 여기서 가져오면 추가 분석 왕복이 0 이다.
     *
     * <p>map 에 evalCaseId 가 <b>아예 없는 것</b>과 {@code parseError != null} 은 다른 사건이다 —
     * 전자는 그 chunk 의 분석이 실패한 것(또는 blank 라 애초에 안 보낸 것)이고, 후자는
     * 매칭은 돌았는데 그 SQL 이 파싱되지 않은 것이다. 호출자가 사유를 가르려면 둘을 섞지 말 것.
     */
    public Map<Long, GoldSqlFacts> loadGoldSqlFactsByEvalCaseId(Long versionId) {
        if (versionId == null) return Map.of();
        return loaded(versionId).map(VersionLabels::goldSqlFacts).orElse(Map.of());
    }

    public Map<Long, String> loadCorpusByExpressionId(Long versionId) {
        if (versionId == null) return Map.of();
        return loaded(versionId).map(VersionLabels::corpusByExpressionId).orElse(Map.of());
    }

    /** {@link #loadCorpusByExpressionId} 와 달리 build 를 일으키지 않는다 — 아직 안 지어졌으면 empty. */
    public Optional<Map<Long, String>> cachedCorpusByExpressionId(Long versionId) {
        if (versionId == null) return Optional.empty();
        return Optional.ofNullable(labelsByVersion.get(versionId)).map(VersionLabels::corpusByExpressionId);
    }

    /**
     * evalCaseId → inputQuestion. {@link #loadExpectedByEvalCaseId} 와 짝으로 쓰여, corpus 를 test 단위로
     * 재조립할 수 있게 한다 (시뮬레이터의 held-out rank — 특정 질문을 corpus 에서 빼고 재측정).
     */
    public Map<Long, String> loadQuestionByEvalCaseId(Long versionId) {
        if (versionId == null) return Map.of();
        return loaded(versionId).map(VersionLabels::questionByEvalCaseId).orElse(Map.of());
    }

    public void invalidate(Long versionId) {
        if (versionId == null) return;
        markChanged(versionId);
        if (labelsByVersion.remove(versionId) != null) {
            log.debug("[ExpressionEvalCaseLabelLoader] cache invalidated for versionId={}", versionId);
        }
    }

    /**
     * dbConnection 자체가 삭제되거나 expression set 이 일괄 바뀌어 <b>모든</b> version 의 cache 가
     * 의미없어졌을 때만 호출 — 다음 NL2SQL 요청자가 cold-build 를 통째로 뒤집어쓴다.
     */
    public void invalidateByUniverseId(Long universeId) {
        if (universeId == null) return;
        List<LayerVersion> versions = layerVersionRepository
                .findByUniverseIdOrderByVersionDesc(universeId);
        int n = 0;
        for (LayerVersion lv : versions) {
            markChanged(lv.getVersionId());
            if (labelsByVersion.remove(lv.getVersionId()) != null) n++;
        }
        if (n > 0) {
            log.debug("[ExpressionEvalCaseLabelLoader] universeId={} invalidated {} version caches",
                    universeId, n);
        }
    }

    // 진행 중인 build 는 바뀌기 전 입력을 읽었다 — 세대를 올려 그 결과가 cache 에 들지 않게 하고, in-flight 에서도 빼서
    // 뒤에 온 호출자가 거기 붙어 낡은 라벨을 받지 않고 새로 build 하게 한다. 이미 기다리는 호출자는 그대로 둔다.
    private void markChanged(Long versionId) {
        generation.bump(versionId);
        buildInFlight.remove(versionId);
    }

    public void invalidateAll() {
        int size = labelsByVersion.size();
        generation.bumpAll();
        buildInFlight.clear();
        labelsByVersion.clear();
        // 내용 기반 캐시 둘을 비우는 <유일한> 경로다. 둘 다 "입력이 같으면 결과가 같다" 는 전제 위에
        // 선다. 매칭 규칙 자체가 바뀌면 그 전제가 깨지는데, 규칙은 이제 같은 프로세스 안이라 배포=재기동
        // 이고 in-memory 캐시가 함께 사라진다. 그래도 version 단위 무효화로는 못 지우는 축이라
        // 운영자 수동 무효화용 escape hatch 로 남긴다.
        buildByFingerprint.clear();
        matchDelta.invalidate();
        if (size > 0) {
            log.info("[ExpressionEvalCaseLabelLoader] cache fully invalidated ({} versions)", size);
        }
    }

    /**
     * EvalCase add/update — 변경된 evalCaseId 의 매칭만 재계산하고 cache 갱신. Eval Case 는 version 에 사는 행이라
     * 그 행의 version cache 만 만진다 — 다른 version 에 넣으면 그 version 에 없는 케이스가 corpus 에 선다.
     * cache 에 없는 versionId 는 건드리지 않음 (lazy build 가 fallback).
     *
     * <p>inputQuestion 이 비거나 goldSql 이 비면 delete 와 동일하게 처리 ({@link #removeEvalCaseIds}
     * 위임) — match 자원이 없어 corpus 에서 빠져야 함.
     */
    public void recomputeEvalCaseId(Long caseVersionId, Long evalCaseId,
                                String inputQuestion, String goldSql) {
        if (caseVersionId == null || evalCaseId == null) return;
        boolean isEffectiveDelete = inputQuestion == null || inputQuestion.isBlank()
                || goldSql == null || goldSql.isBlank();
        if (isEffectiveDelete) {
            removeEvalCaseIds(caseVersionId, List.of(evalCaseId));
            return;
        }

        try {
            if (recomputeIncrementally(caseVersionId, evalCaseId, inputQuestion, goldSql)) return;
        } catch (RuntimeException e) {
            log.warn("[ExpressionEvalCaseLabelLoader] recomputeEvalCaseId call failed versionId={} evalCaseId={} reason={}",
                    caseVersionId, evalCaseId, e.getMessage());
        }
        // 증분으로 못 쟀으면 그 version 의 corpus 를 통째로 버린다 — full build 의 "잴 수 없었다 → 뺀다" 와 같은 결론이다.
        // 그냥 돌아가면 이 Eval Case 의 이전 질문·라벨이 corpus 에 남고, 색인은 다른 무효화가 올 때까지 옛 corpus 로 검색한다.
        invalidate(caseVersionId);
        eventPublisher.publishEvent(new ExpressionCorpusChanged(caseVersionId));
    }

    /** @return false 면 분석 결과를 받지 못했다 — 호출자가 version 의 corpus 를 버린다. */
    private boolean recomputeIncrementally(Long caseVersionId, Long evalCaseId,
                                           String inputQuestion, String goldSql) {
        LayerVersion caseVersion = layerVersionRepository.findById(caseVersionId).orElse(null);
        if (caseVersion == null) return true;
        // dialect 는 anchor 가 아니라 좌표라 Universe 가 든 DB 소스에서 따로 푼다.
        String dialect = universeService.dialectHintForUniverse(caseVersion.getUniverseId());

        Long versionId = caseVersion.getVersionId();
        // 이미 돌고 있는 build 는 이 EvalCase 를 읽기 전일 수 있다 — 그 결과는 넣지 않게 한다. cold 확인보다
        // 먼저 올려야 확인과 그 build 의 put 사이에 끼지 않는다.
        markChanged(versionId);
        if (!labelsByVersion.containsKey(versionId)) {
            // cold version — lazy build 가 새 EvalCase 를 보고 알아서 채움. 통보는 그래도 한다: 색인은 이 cache 와 따로
            // corpus 를 스냅샷해 두므로, Universe sweep 이 여기만 비웠으면 색인은 옛 corpus 를 계속 낸다.
            eventPublisher.publishEvent(new ExpressionCorpusChanged(versionId));
            return true;
        }
        // 후보가 0 개여도 분석을 부른다 — gold SQL 의 참조 테이블은 같은 호출에서 나오고
        // semantic table 라벨은 Expression 유무와 무관해야 한다.
        List<ExpressionCandidate> candidates = loadCandidates(versionId);

        Set<Long> matched;
        GoldSqlFacts facts;
        MatchExpressionsBatchOutcome outcome = evalCaseSqlAnalyzer
                .matchExpressionsBatchAsync(versionId,
                        List.of(new MatchExpressionsBatchItem(evalCaseId, goldSql)),
                        candidates, dialect)
                .join();
        // candidates 는 version 단위라 여기서도 최신 진단이 나온다 — 갱신해 둔다.
        CandidateDiag diag = new CandidateDiag(candidates.size(), outcome.skippedExpressionIds());
        labelsByVersion.computeIfPresent(versionId, (k, cached) -> cached.withCandidateDiag(diag));
        List<MatchExpressionsBatchResultItem> results = outcome.results();
        if (results.isEmpty()) {
            return false;
        }
        MatchExpressionsBatchResultItem r = results.get(0);
        if (r.error() != null) {
            // 사유는 gold SQL 의 조각을 되풀이할 수 있어 길이만 남긴다 — 사유 자체는 facts 로 호출자에게 간다.
            log.warn("[ExpressionEvalCaseLabelLoader] recomputeEvalCaseId error versionId={} evalCaseId={} errorLength={}",
                    versionId, evalCaseId, r.error().length());
            // full build 와 같게 "잴 수 없었다" 로 남긴다 — 그냥 돌아가면 지금은 없는 이전 gold SQL 의
            // 라벨과 질문이 남아 corpus 에 계속 선다.
            matched = null;
            facts = new GoldSqlFacts(List.of(), r.error());
        } else {
            matched = new LinkedHashSet<>(r.matchedIds());
            facts = new GoldSqlFacts(r.tables(), null);
        }

        if (applyEvalCaseIdUpdate(versionId, evalCaseId, inputQuestion, matched, facts)) {
            eventPublisher.publishEvent(new ExpressionCorpusChanged(versionId));
        }
        return true;
    }

    /**
     * EvalCase delete — cache 에서 해당 evalCaseId 제거 + corpus view 재구성.
     */
    public void removeEvalCaseIds(Long caseVersionId, Collection<Long> evalCaseIds) {
        if (caseVersionId == null || evalCaseIds == null || evalCaseIds.isEmpty()) return;
        markChanged(caseVersionId);
        if (!labelsByVersion.containsKey(caseVersionId)) {
            // cold 여도 통보한다 — recomputeEvalCaseId 와 같은 이유.
            eventPublisher.publishEvent(new ExpressionCorpusChanged(caseVersionId));
            return;
        }

        // 임계영역 밖에서 통보하려고 결과만 받아둔다 — compute 안에서 publish 하면 listener 가
        // 같은 versionId 를 다시 만지려 할 때 lock 위에서 재진입한다.
        boolean[] changed = {false};
        // compute 가 per-versionId atomic — 같은 versionId 에 대한 동시 recompute/remove 가 직렬화된다.
        labelsByVersion.compute(caseVersionId, (k, cached) -> {
            if (cached == null) return null;
            Map<Long, Set<Long>> nextExpected = new HashMap<>(cached.expectedByEvalCaseId());
            Map<Long, String> nextQuestions = new HashMap<>(cached.questionByEvalCaseId());
            Map<Long, GoldSqlFacts> nextFacts = new HashMap<>(cached.goldSqlFacts());
            for (Long tid : evalCaseIds) {
                changed[0] |= nextExpected.remove(tid) != null;
                nextQuestions.remove(tid);
                nextFacts.remove(tid);
            }
            return VersionLabels.of(nextExpected, nextQuestions, nextFacts, cached.candidateDiag());
        });
        if (changed[0]) {
            eventPublisher.publishEvent(new ExpressionCorpusChanged(caseVersionId));
        }
    }

    /**
     * @param matched null 이면 gold SQL 이 파싱되지 않은 것 — 기대 집합과 질문을 빼고 {@code facts} 만 남긴다.
     * @return corpus view 가 실제로 갱신됐으면 true (사이에 invalidate 됐으면 false).
     */
    private boolean applyEvalCaseIdUpdate(Long versionId, Long evalCaseId, String inputQuestion,
                                      Set<Long> matched, GoldSqlFacts facts) {
        boolean[] changed = {false};
        labelsByVersion.compute(versionId, (k, cached) -> {
            if (cached == null) return null;
            Map<Long, Set<Long>> nextExpected = new HashMap<>(cached.expectedByEvalCaseId());
            Map<Long, String> nextQuestions = new HashMap<>(cached.questionByEvalCaseId());
            if (matched == null) {
                changed[0] = nextExpected.remove(evalCaseId) != null;
                nextQuestions.remove(evalCaseId);
            } else {
                nextExpected.put(evalCaseId, matched);
                nextQuestions.put(evalCaseId, inputQuestion);
                changed[0] = true;
            }
            Map<Long, GoldSqlFacts> nextFacts = new HashMap<>(cached.goldSqlFacts());
            nextFacts.put(evalCaseId, facts);
            return VersionLabels.of(nextExpected, nextQuestions, nextFacts, cached.candidateDiag());
        });
        return changed[0];
    }

    private Optional<VersionLabels> loaded(Long versionId) {
        VersionLabels built = ensureLoaded(versionId);
        VersionLabels cached = labelsByVersion.get(versionId);
        return Optional.ofNullable(cached != null ? cached : built);
    }

    /**
     * @return 이번 호출이 build 한(또는 기다린 build 가 만든) 라벨 — build 중 무효화돼 cache 에 못 넣었어도.
     *         cache hit·전 chunk 실패면 null.
     */
    private VersionLabels ensureLoaded(Long versionId) {
        if (labelsByVersion.containsKey(versionId)) {
            return null;
        }
        // computeIfAbsent 안 쓰는 이유: build 는 수십 초 걸리는 분석이라 그동안 map 의 bin lock 을 잡을 수 없다.
        // 그렇다고 가드 없이 두면 결과는 같아도 cold build(40~100 초)가 동시 호출자 수만큼 돈다 — warm-up 과
        // auto-tune 처럼 서로 모르는 호출자가 겹치는 일이 흔하다. 그래서 version 별 in-flight 로 하나만 돌린다.
        CompletableFuture<VersionLabels> mine = new CompletableFuture<>();
        CompletableFuture<VersionLabels> running = buildInFlight.putIfAbsent(versionId, mine);
        if (running != null) {
            return awaitBuild(running);
        }
        VersionLabels built = null;
        Throwable failure = null;
        try {
            // containsKey 와 putIfAbsent 사이에 앞선 build 가 끝났을 수 있다.
            if (!labelsByVersion.containsKey(versionId)) {
                built = buildAndCache(versionId);
            }
            return built;
        } catch (RuntimeException | Error e) {
            failure = e;
            throw e;
        } finally {
            // ⚠️ 빼고 나서 완료한다 — 거꾸로면 그 사이에 온 호출자가 이미 끝난 future 에 붙어, 캐시하지 않은
            // 실패(전 chunk 실패) 뒤인데도 재시도 없이 빈 결과로 돌아간다.
            buildInFlight.remove(versionId, mine);
            if (failure == null) {
                mine.complete(built);
            } else {
                mine.completeExceptionally(failure);
            }
        }
    }

    // 앞선 build 가 캐시하지 않고 끝났으면(전 chunk 실패) 대기자는 다시 build 하지 않고 빈 결과로 돌아간다 —
    // 같은 입력으로 곧바로 다시 돌려도 같은 이유로 실패할 가능성이 높고, 재시도는 다음 호출이 한다.
    private static VersionLabels awaitBuild(CompletableFuture<VersionLabels> running) {
        try {
            return running.join();
        } catch (CompletionException e) {
            if (e.getCause() instanceof RuntimeException re) throw re;
            if (e.getCause() instanceof Error err) throw err;
            throw e;
        }
    }

    private VersionLabels buildAndCache(Long versionId) {
        long start = System.currentTimeMillis();
        long gen = generation.of(versionId);
        Build built = build(versionId);
        // 전 chunk 가 분석에 실패했으면 캐시하지 않는다. 빈 결과를 앉히면 ensureLoaded 의 containsKey
        // 가드에 걸려 재시도 경로(lazy build fallback)가 통째로 죽고, 증상은 "검색 품질이 좀 나쁘다"
        // 뿐이라 영구히 조용해진다. 캐시를 비워두면 다음 호출자가 다시 시도한다.
        if (built.allChunksFailed) {
            log.warn("[ExpressionEvalCaseLabelLoader] versionId={} 전 chunk 실패 — 캐시하지 않음 "
                    + "(다음 호출에서 재시도).", versionId);
            return null;
        }
        // 로그에서 다시 get() 하지 않는다 — invalidate 가 그 사이에 끼면 null 이다.
        VersionLabels labels = VersionLabels.of(built.expectedByEvalCaseId, built.questionByEvalCaseId,
                built.goldSqlFacts, built.candidateDiag);
        // build 중 invalidate 됐으면 바뀌기 전 입력으로 만든 라벨이다 — 지울 entry 가 없던 그 무효화를 여기서 지킨다.
        boolean[] stored = {false};
        labelsByVersion.compute(versionId, (k, cur) -> {
            if (generation.of(k) != gen) return cur;
            stored[0] = true;
            return labels;
        });
        if (!stored[0]) {
            log.info("[ExpressionEvalCaseLabelLoader] versionId={} build 중 무효화돼 cache 에 넣지 않음 (다음 호출에서 다시 build)",
                    versionId);
            return labels;
        }
        log.info("[ExpressionEvalCaseLabelLoader] versionId={} loaded tests={} matched-expressions={} "
                        + "candidates={} unparseable-bodies={} in {} ms",
                versionId, built.expectedByEvalCaseId.size(),
                labels.corpusByExpressionId().size(),
                built.candidateDiag.totalCandidates(),
                built.candidateDiag.skippedExpressionIds().size(),
                System.currentTimeMillis() - start);
        return labels;
    }

    private Build build(Long versionId) {
        LayerVersion lv = layerVersionRepository.findById(versionId).orElse(null);
        if (lv == null) {
            return Build.empty();
        }
        List<ExpressionCandidate> candidates = loadCandidates(versionId);

        List<EvalCase> tests = evalCaseRepository.findByVersionIdOrderByIdAsc(versionId);
        if (tests.isEmpty()) {
            // 후보는 있는데 잴 gold 가 없는 상태 — 후보 0 과 구분되게 개수는 실어 보낸다.
            return new Build(Map.of(), Map.of(), Map.of(), false,
                    new CandidateDiag(candidates.size(), List.of()));
        }

        List<String> evalCaseIdStrs = tests.stream().map(t -> String.valueOf(t.getId())).toList();
        Map<String, Map<String, String>> textByEvalCaseId = textStoreService.readBatchMultiField(
                TextStoreEntityType.EVAL_CASE, evalCaseIdStrs, List.of("goldSql", "inputQuestion"));
        // ⚠️ null 이어도 build 를 접지 말 것 — 방언은 파싱 정확도에만 걸린다. 접으면 그 범위는 expression 라벨을
        // 통째로 잃는데, 빈 인덱스는 "후보 없음"과 구별되지 않아 실패로 보이지 않는다.
        String dialect = universeService.dialectHintForUniverse(lv.getUniverseId());

        // blank inputQuestion 또는 goldSql 인 test 는 skip — match 자원이 없음.
        List<MatchExpressionsBatchItem> allItems = new ArrayList<>(tests.size());
        Map<Long, String> questionByEvalCaseId = new HashMap<>(tests.size());
        for (EvalCase test : tests) {
            Map<String, String> tf = textByEvalCaseId.getOrDefault(String.valueOf(test.getId()), Map.of());
            String question = tf.get("inputQuestion");
            String goldSql = tf.get("goldSql");
            if (question == null || question.isBlank()) continue;
            if (goldSql == null || goldSql.isBlank()) continue;
            Long evalCaseId = Long.valueOf(test.getId());
            allItems.add(new MatchExpressionsBatchItem(evalCaseId, goldSql));
            questionByEvalCaseId.put(evalCaseId, question);
        }

        // 같은 입력으로 이미 만들어 둔 라벨이 있으면 분석을 아예 안 부른다. merge 는 늘 새
        // versionId 를 만들지만 내용은 그대로인 경우가 흔하고, 그때 cold build 60-100s 가 통째로
        // 사라진다. 지문에 안 들어간 입력이 결과를 바꾸면 틀린 라벨을 쓰게 되므로 fingerprint() 참고.
        String fingerprint = fingerprint(candidates, allItems, questionByEvalCaseId, dialect);
        Build reused = buildByFingerprint.get(fingerprint);
        if (reused != null) {
            log.info("[ExpressionEvalCaseLabelLoader] versionId={} 같은 입력의 라벨 재사용 "
                    + "— 분석 호출 0회 (tests={}, candidates={})",
                    versionId, reused.expectedByEvalCaseId.size(), candidates.size());
            return reused;
        }

        // 바뀐 부분만 다시 분석한다 — 매칭은 (body, gold SQL) 의 순수 함수라, body 가 그대로면
        // 그 결과도 그대로다. merge 는 보통 expression 을 몇 개만 바꾸는데 전량 재계산은 1,008 test
        // × 341 body 를 다시 돌린다 (실측 40 초; 그중 매칭이 23 초, 후보 파싱이 청크마다 1.2 초씩).
        Map<Long, String> goldHashes = new HashMap<>(allItems.size() * 2);
        for (MatchExpressionsBatchItem it : allItems) {
            goldHashes.put(it.id(), Hashes.sha256Hex(it.sql()));
        }
        MatchDelta.Plan plan = matchDelta.plan(candidates, allItems, goldHashes);
        Map<Long, Set<Long>> expectedByEvalCaseId = plan.cachedMatches();
        Map<Long, GoldSqlFacts> goldSqlFacts = plan.cachedFacts();
        List<Long> skipped = plan.cachedSkipped();

        // 두 직사각형: (새 body) × (전체 test), (캐시된 body) × (gold 가 바뀐 test).
        // 새 body 는 stale test 도 함께 커버하므로 두 번째에서 뺀다.
        int failedChunks = 0;
        int totalChunks = 0;
        // 후보가 0 개면 매칭할 것은 없지만 gold SQL 사실(참조 테이블)은 아직 모자란 test 만큼 필요하다 —
        // 새 body 가 없어서 첫 직사각형이 비는 델타와 구분해 이때만 사실만 얻으러 부른다.
        CallResult a = candidates.isEmpty()
                ? runMatch(versionId, plan.staleTests(), List.of(), dialect,
                        expectedByEvalCaseId, goldSqlFacts, skipped)
                : plan.newBodies().isEmpty() ? new CallResult(0, 0)
                : runMatch(versionId, allItems, plan.newBodies(), dialect,
                        expectedByEvalCaseId, goldSqlFacts, skipped);
        CallResult b = plan.cachedBodies().isEmpty() ? new CallResult(0, 0)
                : runMatch(versionId, plan.staleTests(), plan.cachedBodies(), dialect,
                        expectedByEvalCaseId, goldSqlFacts, skipped);
        failedChunks = a.failedChunks() + b.failedChunks();
        totalChunks = a.totalChunks() + b.totalChunks();

        // gold SQL 파싱 실패는 test 마다 WARN 을 쓰지 않고 여기서 건수로 모은다 —
        // dialect 가 어긋나면 대부분이 실패해 한 번 빌드에 수백 줄이 된다. 사유는 gold SQL 의 조각을
        // 되풀이할 수 있어 로그에 싣지 않는다.
        int parseInvalid = 0;
        for (MatchExpressionsBatchItem it : allItems) {
            GoldSqlFacts facts = goldSqlFacts.get(it.id());
            if (facts != null && facts.parseError() != null) {
                parseInvalid++;
            }
        }
        log.info("[ExpressionEvalCaseLabelLoader] versionId={} 델타 빌드 — "
                        + "new bodies {}/{}, stale tests {}/{}, chunks {}, parseInvalid {}",
                versionId, plan.newBodies().size(), candidates.size(),
                plan.staleTests().size(), allItems.size(), totalChunks,
                parseInvalid);

        // 매칭이 하나도 없는 test 를 "매칭 0 건" 으로 확정한다 — 델타에서는 아무 body 도 안 걸린
        // test 가 결과 map 에 아예 안 들어오기 때문이다(전량 계산 때는 빈 결과가 온다).
        //
        // ⚠️ gold SQL <파싱에 실패한> test 는 제외한다. 그건 "매칭 0 건" 이 아니라 "잴 수 없었다" 이고,
        // 아래 retainAll 이 그런 test 의 질문을 corpus 에서 빼는 것이 원래 규칙이다. 여기서 빈 집합을
        // 넣으면 파싱 실패한 gold 의 질문이 corpus 로 되살아난다.
        for (MatchExpressionsBatchItem it : allItems) {
            GoldSqlFacts facts = goldSqlFacts.get(it.id());
            if (facts != null && facts.parseError() == null) {
                expectedByEvalCaseId.computeIfAbsent(it.id(), k -> new LinkedHashSet<>());
            }
        }

        // 실패해 expectedByEvalCaseId 에 없는 evalCaseId 는 questionByEvalCaseId 에서도 빼서 corpus view 정합성 유지.
        questionByEvalCaseId.keySet().retainAll(expectedByEvalCaseId.keySet());
        Build built = new Build(expectedByEvalCaseId, questionByEvalCaseId, goldSqlFacts,
                totalChunks > 0 && failedChunks == totalChunks,
                new CandidateDiag(candidates.size(), skipped));
        // 일부 chunk 만 실패한 결과도 담지 않는다 — 그 지문으로 다음에 붙는 version 이 결손을
        // 물려받고, 결손은 "검색 품질이 좀 나쁘다" 로만 보여 조용히 남는다. 델타 캐시도 같은 이유로
        // 갱신하지 않는다 — 결손을 캐시에 앉히면 다음 빌드가 그걸 "계산 끝난 것" 으로 재사용한다.
        if (failedChunks == 0) {
            buildByFingerprint.put(fingerprint, built);
            matchDelta.store(candidates, expectedByEvalCaseId, goldSqlFacts,
                    new HashSet<>(skipped), goldHashes);
        }
        return built;
    }

    private record CallResult(int totalChunks, int failedChunks) {}

    /**
     * {@code candidates} 를 {@code items} 전체에 대해 매칭하고 결과를 누산기에 합친다.
     * {@code items} 가 비어 있으면 분석을 부르지 않는다. {@code candidates} 가 비어 있어도 부른다 —
     * gold SQL 사실만 얻는 호출이고, 후보가 비는 델타 칸은 호출자가 걸러 보낸다.
     */
    private CallResult runMatch(Long versionId, List<MatchExpressionsBatchItem> items,
                                List<ExpressionCandidate> candidates, String dialect,
                                Map<Long, Set<Long>> expectedByEvalCaseId,
                                Map<Long, GoldSqlFacts> goldSqlFacts, List<Long> skipped) {
        if (items.isEmpty()) {
            return new CallResult(0, 0);
        }
        // chunked sequential — 각 chunk 가 60s read-timeout 안에 들어오게 자른다. 같은 candidates 를
        // batch 당 1 회만 parse 하므로 청크를 늘리면 그 파싱이 청크 수만큼 반복된다.
        int totalChunks = (items.size() + BATCH_CHUNK_SIZE - 1) / BATCH_CHUNK_SIZE;
        int failedChunks = 0;
        for (int i = 0; i < items.size(); i += BATCH_CHUNK_SIZE) {
            int chunkIdx = (i / BATCH_CHUNK_SIZE) + 1;
            List<MatchExpressionsBatchItem> chunk = items.subList(i,
                    Math.min(i + BATCH_CHUNK_SIZE, items.size()));
            List<MatchExpressionsBatchResultItem> results;
            try {
                MatchExpressionsBatchOutcome outcome = evalCaseSqlAnalyzer.matchExpressionsBatchAsync(
                        versionId, chunk, candidates, dialect).join();
                results = outcome.results();
                for (Long id : outcome.skippedExpressionIds()) {
                    if (!skipped.contains(id)) skipped.add(id);
                }
            } catch (Exception e) {
                failedChunks++;
                log.warn("[ExpressionEvalCaseLabelLoader] versionId={} chunk {}/{} failed reason={}",
                        versionId, chunkIdx, totalChunks, e.getMessage());
                continue;
            }
            for (MatchExpressionsBatchResultItem r : results) {
                if (r.error() != null) {
                    log.debug("[ExpressionEvalCaseLabelLoader] evalCaseId={} match failed errorLength={}",
                            r.id(), r.error().length());
                    // 매칭은 못 했지만 "매칭은 돌았고 그 SQL 이 파싱 안 됐다" 는 사실은 남긴다 —
                    // 호출자가 chunk 실패(응답 없음)와 parse 실패를 가르는 근거다.
                    goldSqlFacts.put(r.id(), new GoldSqlFacts(List.of(), r.error()));
                    continue;
                }
                expectedByEvalCaseId.computeIfAbsent(r.id(), k -> new LinkedHashSet<>())
                        .addAll(r.matchedIds());
                goldSqlFacts.put(r.id(), new GoldSqlFacts(r.tables(), null));
            }
            log.debug("[ExpressionEvalCaseLabelLoader] versionId={} chunk {}/{} done ({} tests)",
                    versionId, chunkIdx, totalChunks, chunk.size());
        }
        return new CallResult(totalChunks, failedChunks);
    }

    /**
     * 라벨 결과를 결정하는 입력 <b>전부</b>를 한 문자열로 접은 뒤 SHA-256.
     *
     * <p>⚠️ 여기 안 들어간 입력이 결과를 바꾸면, 서로 다른 내용에 같은 지문이 붙어 <b>틀린 라벨을
     * 재사용</b>하게 된다. 증상은 검색 품질 저하뿐이라 에러도 로그도 안 남는다 — 매칭 입력을 늘릴
     * 때 반드시 여기도 같이 늘릴 것.
     *
     * <p>expressionId 까지 넣는 이유: 결과가 expressionId 집합이므로 body 가 같아도 id 가 다르면
     * 라벨이 다르다. 질문(inputQuestion)을 넣는 이유: corpus view 의 재료라서 매칭 결과가 같아도
     * 파생 view 가 달라진다.
     */
    static String fingerprint(List<ExpressionCandidate> candidates,
                              List<MatchExpressionsBatchItem> items,
                              Map<Long, String> questionByEvalCaseId,
                              String dialect) {
        StringBuilder sb = new StringBuilder(1024);
        sb.append("dialect").append(dialect).append('\n');
        candidates.stream()
                .sorted(Comparator.comparingLong(ExpressionCandidate::id))
                .forEach(c -> sb.append(c.id()).append('').append(c.expr()).append('\n'));
        sb.append("--\n");
        items.stream()
                .sorted(Comparator.comparingLong(MatchExpressionsBatchItem::id))
                .forEach(i -> sb.append(i.id()).append('').append(i.sql())
                        .append('').append(questionByEvalCaseId.get(i.id())).append('\n'));
        return Hashes.sha256Hex(sb.toString());
    }

    private List<ExpressionCandidate> loadCandidates(Long versionId) {
        List<SemanticExpression> expressions =
                expressionRepository.findByVersionIdOrderByExpressionIdAsc(versionId);
        List<ExpressionCandidate> candidates = new ArrayList<>(expressions.size());
        for (SemanticExpression e : expressions) {
            String body = e.getExpr();
            if (body == null || body.isBlank()) continue;
            candidates.add(new ExpressionCandidate(e.getExpressionId(), body));
        }
        return candidates;
    }

    private static Map<Long, String> buildCorpusView(Map<Long, Set<Long>> expectedByEvalCaseId,
                                                     Map<Long, String> questionByEvalCaseId) {
        Map<Long, List<String>> questionsByExprId = new HashMap<>();
        for (Map.Entry<Long, Set<Long>> e : expectedByEvalCaseId.entrySet()) {
            Long evalCaseId = e.getKey();
            String question = questionByEvalCaseId.get(evalCaseId);
            if (question == null || question.isBlank()) continue;
            for (Long exprId : e.getValue()) {
                questionsByExprId.computeIfAbsent(exprId, k -> new ArrayList<>()).add(question);
            }
        }
        Map<Long, String> out = new HashMap<>(questionsByExprId.size());
        for (Map.Entry<Long, List<String>> e : questionsByExprId.entrySet()) {
            out.put(e.getKey(), String.join(" ", e.getValue()));
        }
        return out;
    }

    /**
     * 한 version 에 캐시된 라벨 일습. 필드를 따로 바꾸지 말고 새 값으로 통째 교체할 것 — corpus view 는
     * 나머지에서 파생되므로 {@link #of} 로만 만들어야 둘이 어긋나지 않는다.
     */
    private record VersionLabels(Map<Long, Set<Long>> expectedByEvalCaseId,
                                 Map<Long, String> questionByEvalCaseId,
                                 Map<Long, String> corpusByExpressionId,
                                 Map<Long, GoldSqlFacts> goldSqlFacts,
                                 CandidateDiag candidateDiag) {
        static VersionLabels of(Map<Long, Set<Long>> expectedByEvalCaseId, Map<Long, String> questionByEvalCaseId,
                                Map<Long, GoldSqlFacts> goldSqlFacts, CandidateDiag candidateDiag) {
            return new VersionLabels(expectedByEvalCaseId, questionByEvalCaseId,
                    buildCorpusView(expectedByEvalCaseId, questionByEvalCaseId), goldSqlFacts, candidateDiag);
        }

        VersionLabels withCandidateDiag(CandidateDiag diag) {
            return new VersionLabels(expectedByEvalCaseId, questionByEvalCaseId, corpusByExpressionId,
                    goldSqlFacts, diag);
        }
    }

    /**
     * @param allChunksFailed 돌릴 chunk 가 있었는데 <b>전부</b> 분석에 실패했는가 —
     *        정상적으로 비어 있는 결과(테스트 없음/후보 없음)와 구분하기 위한 플래그다.
     */
    private record Build(Map<Long, Set<Long>> expectedByEvalCaseId, Map<Long, String> questionByEvalCaseId,
                         Map<Long, GoldSqlFacts> goldSqlFacts,
                         boolean allChunksFailed, CandidateDiag candidateDiag) {
        static Build empty() {
            return new Build(Map.of(), Map.of(), Map.of(), false, CandidateDiag.empty());
        }
    }
}
