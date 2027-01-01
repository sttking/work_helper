package com.daquv.quvi.service.sl.retrieval;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.sl.VersionWriteGuard;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

// 탐색은 아무것도 영속하지 않는다 — 결과는 제안이고, 반영은 applyProposal 한 곳에서만 일어난다(부르는 쪽은
// RetrievalAutoTuneJobManager 의 적용 가드).
// Objective는 set recall (운영 관점). sweep 안쪽만 soft set recall로 동률 함정 회피.
// expression domain 은 <held-out> 으로 잰다 — 운영 corpus 에는 gold 질문이 이미 들어 있어(라벨과
// corpus 보강이 같은 pair) 그대로 재면 bm25 를 올릴수록 점수가 좋아지는 가짜 신호를 따라간다.
// 자세한 근거는 HeldOutExpressionIndex.
// 탐색은 4 개 weight 를 각각 훑지 않고 <방향> 격자를 전수로 훑는다 — 근거는 RetrievalWeightSearch.
@Slf4j
@Service
@RequiredArgsConstructor
public class RetrievalAutoTuner {

    // 단계 code — 진행 상태의 phase 로 그대로 나간다.
    private static final String PHASE_GOLD = "gold_labels";
    private static final String PHASE_EXPR_MATERIAL = "expression_material";
    private static final String PHASE_EXPR_SWEEP = "expression_sweep";
    private static final String PHASE_EXPR_SKIPPED = "expression_skipped";
    private static final String PHASE_MODEL_MATERIAL = "table_material";
    private static final String PHASE_MODEL_SWEEP = "table_sweep";
    private static final String PHASE_MODEL_SKIPPED = "table_skipped";
    private static final String PHASE_SCORING = "scoring";

    private final GoldCaseLoader goldCaseLoader;
    private final RetrievalConfigService retrievalConfigService;
    private final SettingService settingService;
    private final RetrievalSimulator retrievalSimulator;
    private final VersionWriteGuard versionWriteGuard;
    private final JoinAdjacencyIndexLoader joinAdjacencyIndexLoader;

    public interface ProgressCallback {
        void overall(String phase, int current, int total);
        void domain(RetrievalDomain domain, int current, int total);
        default void entryCount(RetrievalDomain domain, int count) { }

    }

    private static final ProgressCallback NOOP_PROGRESS = new ProgressCallback() {
        @Override public void overall(String phase, int current, int total) { }
        @Override public void domain(RetrievalDomain domain, int current, int total) { }
        @Override public void entryCount(RetrievalDomain domain, int count) { }
    };

    /** 평가 top-K는 운영 런타임과 동일하게 Setting에서 domain 별로 조회 — 어긋나면 튜닝 최적점이 실 운영과 달라짐. */
    public TuningResult tune(Long versionId, ProgressCallback progress) {
        long start = System.currentTimeMillis();
        if (progress == null) progress = NOOP_PROGRESS;

        Long universeId = goldCaseLoader.resolveUniverseId(versionId);
        int expressionK = settingService.resolveExpressionTopK(versionId);
        int tableK = settingService.resolveTableTopK(versionId);

        // ⚠️ overall 진행률을 <평가 횟수>로 잡지 말 것. 평가 횟수는 예측이 정확하지만 시간과 비례하지
        // 않는다 — 실측(gold 1,008 · expression 341)에서 sweep 862 회가 0.45 초인데 그 앞의 gold 라벨
        // 계산 하나가 38 초다. 그걸 1 스텝으로 세면 막대가 40 초간 0% 에 멈췄다가 0.45 초 만에 절반을
        // 채우고 나머지가 즉시 100% 가 된다(2026-08-07 사용자 보고).
        //
        // 그래서 overall 은 <단계>를 세고, 각 단계 안의 진행은 그 단계의 current/total 로 따로 낸다.
        // 화면은 단계 이름과 그 안의 진행을 같이 보여준다.
        int exprUpper = RetrievalWeightSearch.GRID_SIZE + 1;
        int tableUpper = RetrievalWeightSearch.GRID_SIZE + 1;

        // 프론트가 bar 를 모두 그릴 수 있도록 초기 0 보고.
        // total=0 은 "얼마나 걸릴지 셀 수 없는 단계" 라는 뜻이다 — 화면이 그때만 불확정 표시를 쓴다.
        progress.overall(PHASE_GOLD, 0, 0);
        progress.domain(RetrievalDomain.EXPRESSION, 0, exprUpper);
        progress.domain(RetrievalDomain.TABLE, 0, tableUpper);

        GoldCaseLoader.GoldDataset dataset = goldCaseLoader.load(versionId);
        if (dataset.isEmpty()) {
            return new TuningResult(
                    DomainTuningSummary.empty(RetrievalDomain.EXPRESSION.value(), expressionK),
                    DomainTuningSummary.empty(RetrievalDomain.TABLE.value(), tableK),
                    0,
                    System.currentTimeMillis() - start);
        }
        List<ExpressionRetriever.Entry> exprEntries = dataset.expressionEntries();
        List<TableRetriever.Entry> tableEntries = dataset.tableEntries();
        progress.entryCount(RetrievalDomain.EXPRESSION, exprEntries.size());
        progress.entryCount(RetrievalDomain.TABLE, tableEntries.size());
        List<GoldCase> exprCases = dataset.expressionCases();
        List<GoldCase> tableCases = dataset.tableCases();

        DomainTuningSummary exprSummary = tuneExpression(versionId, exprEntries, exprCases, expressionK,
                progress, exprUpper, dataset.expressionNoEvalReason());
        DomainTuningSummary tableSummary = tuneTable(versionId, tableEntries, tableCases, tableK,
                progress, tableUpper, dataset.tableNoEvalReason());

        return new TuningResult(exprSummary, tableSummary, dataset.totalTests(),
                System.currentTimeMillis() - start);
    }

    private DomainTuningSummary tuneExpression(Long versionId, List<ExpressionRetriever.Entry> entries,
                                                List<GoldCase> cases, int K, ProgressCallback progress,
                                                int domainUpper, String noEvalReason) {
        // 후보가 topK 이하면 retrieval 자체가 skip되므로 튜닝 의미 없음.
        if (entries.size() <= K || cases.isEmpty()) {
            progress.domain(RetrievalDomain.EXPRESSION, domainUpper, domainUpper);
            progress.overall(PHASE_EXPR_SKIPPED, 0, 0);
            return DomainTuningSummary.empty(RetrievalDomain.EXPRESSION.value(), K,
                    skipReason("expression", entries.size(), K, cases.size(), noEvalReason));
        }
        Map<String, Double> weights = currentWeights(versionId, RetrievalDomain.EXPRESSION);
        Map<Long, String> labels = expressionLabels(entries);
        Map<Long, String> exprs = expressionExprs(entries);
        RetrievalWeightSearch.Direction incumbent = RetrievalWeightSearch.directionOf(weights);

        // 탐색·보고의 주 지표. gold 질문을 corpus 에서 뺀 상태로 잰다.
        // case 마다 한 번씩 진행을 낸다 — 수 초 걸리는데 신호가 없으면 화면이 멈춘 것처럼 보인다.
        int[] material = {0};
        ProgressCallback p = progress;
        HeldOutExpressionIndex heldOut = HeldOutExpressionIndex.build(
                retrievalSimulator, versionId, entries, cases, K, weights,
                () -> p.overall(PHASE_EXPR_MATERIAL, ++material[0], cases.size()));
        Function<Map<String, Double>, RetrievalEvaluator.TopKFn> retrieverBuilder = heldOut::topKFn;
        // 참고 지표. 운영 corpus 그대로라 held-out 보다 항상 높게 나오며, 두 값의 격차가
        // "이 description 이 gold 표현에만 맞춰졌는지" 의 신호다.
        Function<Map<String, Double>, RetrievalEvaluator.TopKFn> corpusBuilder =
                w -> RetrievalEvaluator.ofExpressionRetriever(buildExpressionRetriever(entries, w));

        progress.overall(PHASE_SCORING, 0, 0);
        RetrievalEvaluator.DetailedResult before =
                RetrievalEvaluator.evaluateDetailed(retrieverBuilder.apply(weights), cases, K, labels, exprs);
        double beforeCorpus = RetrievalEvaluator.setRecall(corpusBuilder.apply(weights), cases, K);

        SweepOutcome sweep = runSweep(RetrievalDomain.EXPRESSION, weights, incumbent,
                cases, K, retrieverBuilder, progress, PHASE_EXPR_SWEEP, domainUpper);
        RetrievalWeightSearch.Direction winner = sweep.winner();
        progress.domain(RetrievalDomain.EXPRESSION, domainUpper, domainUpper);

        Map<String, Double> winnerWeights = appliedWeights(weights, winner, incumbent);
        RetrievalEvaluator.DetailedResult after =
                RetrievalEvaluator.evaluateDetailed(retrieverBuilder.apply(winnerWeights), cases, K, labels, exprs);
        double afterCorpus = RetrievalEvaluator.setRecall(corpusBuilder.apply(winnerWeights), cases, K);
        RetrievalEvaluator.Comparison comparison = RetrievalEvaluator.compare(
                retrieverBuilder.apply(weights), retrieverBuilder.apply(winnerWeights), cases, K, labels, exprs);

        log.info("[AutoTuner] expression heldOut recall {} → {} · corpus recall {} → {} (cases={}, improved={}, regressed={})",
                before.setRecall(), after.setRecall(), beforeCorpus, afterCorpus, after.totalCases(),
                comparison.improved(), comparison.regressed().size());

        Map<String, Double> changed = changedFrom(weights, winner, incumbent);
        return buildSummary(RetrievalDomain.EXPRESSION.value(), K, before, after, changed,
                beforeCorpus, afterCorpus, null, null, comparison, sweep.validatedGain());
    }

    private DomainTuningSummary tuneTable(Long versionId, List<TableRetriever.Entry> entries,
                                           List<GoldCase> cases, int K, ProgressCallback progress,
                                           int domainUpper, String noEvalReason) {
        if (entries.size() <= K || cases.isEmpty()) {
            progress.domain(RetrievalDomain.TABLE, domainUpper, domainUpper);
            progress.overall(PHASE_MODEL_SKIPPED, 0, 0);
            return DomainTuningSummary.empty(RetrievalDomain.TABLE.value(), K,
                    skipReason("table", entries.size(), K, cases.size(), noEvalReason));
        }
        Map<String, Double> weights = currentWeights(versionId, RetrievalDomain.TABLE);
        Map<Long, String> labels = tableLabels(entries);
        RetrievalWeightSearch.Direction incumbent = RetrievalWeightSearch.directionOf(weights);

        // expression 과 같은 이유로 재료를 한 번만 뽑는다 — 이전에는 weight 평가마다 TableRetriever
        // 를 통째로 다시 지어 (토큰화 + BM25 통계) 재색인이 평가 횟수만큼 반복됐다.
        progress.overall(PHASE_MODEL_MATERIAL, 0, 0);
        long planeStart = System.currentTimeMillis();
        FeaturePlane plane = FeaturePlane.forTable(cases, K,
                RetrievalSimulator.buildTableRetriever(entries, weights), RetrievalSimulator.STRATEGY_KEYS);
        // 재료 빌드는 분할 수와 무관하고 sweep 은 분할 수의 제곱에 비례한다. 둘의 비율이 곧
        // "해상도를 올릴 여유가 있는가" 라서 sweep 시간과 같은 축으로 찍는다.
        log.info("[AutoTuner] table 재료 준비 완료 (gold case {}, entries {}, {} ms)",
                cases.size(), entries.size(), System.currentTimeMillis() - planeStart);
        Function<Map<String, Double>, RetrievalEvaluator.TopKFn> retrieverBuilder = plane::topKFn;

        RetrievalEvaluator.DetailedResult before =
                RetrievalEvaluator.evaluateDetailed(retrieverBuilder.apply(weights), cases, K, labels, null);

        SweepOutcome sweep = runSweep(RetrievalDomain.TABLE, weights, incumbent,
                cases, K, retrieverBuilder, progress, PHASE_MODEL_SWEEP, domainUpper);
        RetrievalWeightSearch.Direction winner = sweep.winner();
        progress.domain(RetrievalDomain.TABLE, domainUpper, domainUpper);

        Map<String, Double> winnerWeights = appliedWeights(weights, winner, incumbent);
        RetrievalEvaluator.DetailedResult after = RetrievalEvaluator.evaluateDetailed(
                retrieverBuilder.apply(winnerWeights), cases, K, labels, null);
        RetrievalEvaluator.Comparison comparison = RetrievalEvaluator.compare(
                retrieverBuilder.apply(weights), retrieverBuilder.apply(winnerWeights),
                cases, K, labels, null);

        // 운영이 프롬프트에 싣는 것은 이 seed 위에 join 1-hop 이웃을 더한 집합이다(TableRetrievalApplier).
        // 탐색 objective 는 seed 예산 recall 그대로 두고 최종 결과 recall 은 곁에 보고만 한다 — 하나만
        // 내면 "확장이 집합을 키워서 오른 recall" 과 "검색이 좋아져서 오른 recall" 을 가를 수 없다.
        JoinAdjacencyIndex adjacency = joinAdjacencyIndexLoader.load(versionId);
        double beforeExpanded = RetrievalEvaluator.setRecall(
                clusterExpanded(retrieverBuilder.apply(weights), adjacency, entries), cases, K);
        double afterExpanded = RetrievalEvaluator.setRecall(
                clusterExpanded(retrieverBuilder.apply(winnerWeights), adjacency, entries), cases, K);
        log.info("[AutoTuner] table seed recall {} → {} · expanded recall {} → {} (cases={}, improved={}, regressed={})",
                before.setRecall(), after.setRecall(), beforeExpanded, afterExpanded, after.totalCases(),
                comparison.improved(), comparison.regressed().size());

        Map<String, Double> changed = changedFrom(weights, winner, incumbent);
        // semantic table corpus 는 이름·description 뿐이라 gold 질문이 안 들어간다 — held-out 이 성립하지 않고
        // 필요하지도 않다. 그래서 운영 corpus 병기 지표 없음.
        return buildSummary(RetrievalDomain.TABLE.value(), K, before, after, changed, null, null,
                beforeExpanded, afterExpanded, comparison, sweep.validatedGain());
    }

    /**
     * seed 예산 K 의 점수순 top-K 를 운영({@link TableRetrievalApplier#narrow})과 같은 규칙으로 클러스터
     * 확장한 최종 결과. seed 가 하나도 없으면 운영은 좁히지 않고 전부를 넘기므로 전체 semantic table 을 돌려준다.
     *
     * <p>⚠️ {@code seeds} 는 점수 순서를 지킨 집합을 돌려줘야 한다 — 확장은 앞선 seed 부터 예산을 채운다.
     */
    static RetrievalEvaluator.TopKFn clusterExpanded(RetrievalEvaluator.TopKFn seeds,
                                                      JoinAdjacencyIndex adjacency,
                                                      List<TableRetriever.Entry> entries) {
        Map<Long, String> nameById = new HashMap<>(entries.size() * 2);
        Map<String, Long> idByName = new HashMap<>(entries.size() * 2);
        Set<Long> all = new HashSet<>(entries.size() * 2);
        for (TableRetriever.Entry e : entries) {
            all.add(e.tableId());
            if (e.name() == null) continue;
            nameById.put(e.tableId(), e.name());
            idByName.putIfAbsent(e.name().toLowerCase(Locale.ROOT), e.tableId());
        }
        Set<Long> everything = Set.copyOf(all);
        return (c, k) -> {
            List<String> ranked = new ArrayList<>();
            for (Long id : seeds.topK(c, k)) {
                String name = nameById.get(id);
                if (name != null) ranked.add(name);
            }
            if (ranked.isEmpty()) {
                return everything;
            }
            Set<Long> ids = new HashSet<>();
            for (String m : ClusterExpansion.expand(ranked, adjacency, k).tables()) {
                Long id = idByName.get(m.toLowerCase(Locale.ROOT));
                if (id != null) ids.add(id);
            }
            return ids;
        };
    }

    /**
     * skip 사유를 정확히 구분한다. 후보 수 ≤ top-K 이면 gold case 가 있어도 retrieval 이 모든
     * 후보를 항상 반환해 변별이 불가 — "추출 불가"(gold 없음) 와는 전혀 다른 상황이다. cases 가
     * 비어 있을 때만 GoldCaseLoader 가 만든 추출-실패 사유(noEvalReason)를 쓴다.
     */
    private static String skipReason(String domainKey, int entryCount, int K, int caseCount,
                                     String noEvalReason) {
        if (caseCount > 0 && entryCount <= K) {
            return "등록된 " + domainKey + " 후보가 " + entryCount + "개로 top-K(" + K + ") 이하 — "
                    + "모든 후보가 항상 검색되어 가중치 변별이 불가합니다 (gold case " + caseCount
                    + "개는 정상 추출됨). 후보가 top-K 보다 많아야 튜닝이 의미 있습니다.";
        }
        return noEvalReason;
    }

    /** @param validatedGain 고르지 않은 case 위에서 잰 평균 이득 — 검증하지 못했으면 {@code null}. */
    private record SweepOutcome(RetrievalWeightSearch.Direction winner, Double validatedGain) {}

    /**
     * 방향 격자를 전수로 훑어 제안할 방향을 고른다.
     *
     * <p>격자 점마다 case 별 점수를 모아 두고, 고르는 규칙은 {@link WeightSelection} 이 진다 —
     * 평탄 구간 중심, 교차 검증, 동점·소음이면 현재 유지. 격자에 현재 방향이 없을 수도 있어(저장값은
     * 격자와 무관) 현재 방향은 따로 평가한다.
     *
     * @param current 현재 운영 weight — {@code incumbent} 는 이 값이 가리키는 방향이어야 한다.
     * @param incumbent 현재 방향. {@code null} 이면 (모든 계수가 0) 비교 기준이 없어 검증 없이
     *        격자의 평탄 구간 중심을 채택한다.
     */
    private SweepOutcome runSweep(
            RetrievalDomain domain,
            Map<String, Double> current,
            RetrievalWeightSearch.Direction incumbent,
            List<GoldCase> cases, int K,
            Function<Map<String, Double>, RetrievalEvaluator.TopKFn> retrieverBuilder,
            ProgressCallback progress,
            String phase, int domainUpper) {
        int[] domainStep = {0};
        Runnable onTick = () -> {
            int at = Math.min(++domainStep[0], domainUpper);
            progress.domain(domain, at, domainUpper);
            progress.overall(phase, at, domainUpper);
        };

        long sweepStart = System.currentTimeMillis();
        double[] incumbentScores = null;
        if (incumbent != null) {
            onTick.run();
            incumbentScores = RetrievalEvaluator.softCaseScores(retrieverBuilder.apply(current), cases, K);
        }
        // 해상도별 최고점. 현재 방향은 격자점이 아니므로 넣지 않는다 — 재는 것은 "격자를 n 분할로
        // 훑었으면 무엇을 찾았을까" 뿐이고, 여기 incumbent 가 섞이면 그 답이 오염된다.
        Map<Integer, Double> bestByResolution = new LinkedHashMap<>();
        for (int steps : RetrievalWeightSearch.AUDIT_RESOLUTIONS) {
            bestByResolution.put(steps, -1.0);
        }

        List<RetrievalWeightSearch.GridPoint> grid = RetrievalWeightSearch.grid();
        double[][] gridScores = new double[grid.size()][];
        for (int p = 0; p < gridScores.length; p++) {
            RetrievalWeightSearch.GridPoint point = grid.get(p);
            onTick.run();
            gridScores[p] = RetrievalEvaluator.softCaseScores(
                    retrieverBuilder.apply(appliedWeights(current, point.direction(), incumbent)), cases, K);
            double recall = mean(gridScores[p]);
            for (int steps : RetrievalWeightSearch.AUDIT_RESOLUTIONS) {
                if (point.minSteps() <= steps && recall > bestByResolution.get(steps)) {
                    bestByResolution.put(steps, recall);
                }
            }
        }
        WeightSelection.Result picked = WeightSelection.select(grid, gridScores, incumbentScores);
        RetrievalWeightSearch.Direction best = picked.index() == WeightSelection.KEEP
                ? incumbent : grid.get(picked.index()).direction();
        // 해상도 감사(RetrievalWeightSearch.AUDIT_RESOLUTIONS)의 산출물. 값이 어느 분할 수부터
        // 안 움직이는지가 SIMPLEX_STEPS 를 정하는 근거다 — 마지막 둘이 같으면 지금 해상도가 과하고,
        // 마지막이 혼자 크면 더 촘촘해야 한다. 라벨을 ASCII 로 적는 것은 로그 파일이 UTF-8 이
        // 아닌 배포가 있어서다(한글이 ? 로 깨지면 이 줄은 읽을 수 없어 존재 이유가 사라진다).
        log.info("[AutoTuner] {} sweep {} points {} ms · best recall by steps {} · validated gain {}",
                domain.value(), RetrievalWeightSearch.GRID_SIZE,
                System.currentTimeMillis() - sweepStart, bestByResolution, picked.validatedGain());
        return new SweepOutcome(best, picked.validatedGain());
    }

    // 고정 순서로 접는다 — 합산 순서가 흔들리면 격자 점끼리의 비교가 마지막 자리에서 뒤집힌다.
    private static double mean(double[] v) {
        if (v.length == 0) return 1.0;
        double sum = 0.0;
        for (double x : v) sum += x;
        return sum / v.length;
    }

    // 그 방향을 제안으로 반영했을 때 운영이 검색에 쓰는 weight — 현재 값 위에 changedFrom 만 덮는다. 탐색·검증·보고는
    // 모두 이 값으로 잰다. 격자점의 방향을 반올림 없이 적은 weight 로 재면 안 된다: 저장 표현은 0.01 로 반올림돼 방향이
    // 움직이고(현재 bm25 가 작으면 유사도 비중이 통째로 0 이 되기도 한다) 반영 뒤 프롬프트가 받는 top-K 가 탐색이 잰
    // top-K 와 달라진다.
    private static Map<String, Double> appliedWeights(Map<String, Double> current,
                                                      RetrievalWeightSearch.Direction direction,
                                                      RetrievalWeightSearch.Direction incumbent) {
        Map<String, Double> applied = new LinkedHashMap<>(current);
        applied.putAll(changedFrom(current, direction, incumbent));
        return applied;
    }

    /**
     * 방향이 그대로면 <b>변경 없음</b>이다 — 저장값이 달라 보여도 검색 결과가 완전히 같기 때문이다.
     * 값만 비교하면 순위가 하나도 안 바뀐 제안이 "가중치 3 개 변경" 으로 올라온다.
     */
    private static Map<String, Double> changedFrom(Map<String, Double> current,
                                                   RetrievalWeightSearch.Direction winner,
                                                   RetrievalWeightSearch.Direction incumbent) {
        if (winner == null || winner.sameAs(incumbent)) {
            return Map.of();
        }
        Map<String, Double> proposed = RetrievalWeightSearch.toWeights(winner, current);
        Map<String, Double> changed = new LinkedHashMap<>();
        for (Map.Entry<String, Double> e : proposed.entrySet()) {
            double base = current.getOrDefault(e.getKey(), Double.NaN);
            if (Math.abs(e.getValue() - base) > 1e-9) {
                changed.put(e.getKey(), e.getValue());
            }
        }
        return changed;
    }

    private DomainTuningSummary buildSummary(String domain, int K,
                                              RetrievalEvaluator.DetailedResult before,
                                              RetrievalEvaluator.DetailedResult after,
                                              Map<String, Double> changed,
                                              Double beforeCorpusRecall,
                                              Double afterCorpusRecall,
                                              Double beforeExpandedRecall,
                                              Double afterExpandedRecall,
                                              RetrievalEvaluator.Comparison comparison,
                                              Double validatedGain) {
        return new DomainTuningSummary(domain,
                before.setRecall(), after.setRecall(),
                before.fullySatisfied(), after.fullySatisfied(),
                after.totalCases(), K, changed, after.failingCases(), null,
                beforeCorpusRecall, afterCorpusRecall,
                comparison.improved(), comparison.regressed(), validatedGain,
                beforeExpandedRecall, afterExpandedRecall);
    }

    /** 현재 운영 가중치 (version override → global → 코드 default 순 해소). 컨트롤러가 UI 노출에도 쓴다. */
    public Map<String, Double> currentWeights(Long versionId, RetrievalDomain domain) {
        return TextRetriever.weights(retrievalConfigService.resolveAll(versionId, domain));
    }

    /**
     * 제안된 weight 를 실제로 반영한다 — 탐색과 분리된 유일한 write 지점. 탐색이 쓰지 않아야 탐색을 몇 번 돌려도
     * 안전하고, 어느 Proposal 을 반영할지(그 version 의 최신 하나)는 부르는 쪽이 가른다.
     */
    // domain 별로 여러 key 를 쓰므로 한 트랜잭션 — 중간에 실패하면 expression 만 반영된 상태로 남고
    // 그 조합은 어느 제안에도 대응하지 않는다.
    @Transactional
    public void applyProposal(Long versionId, TuningResult result) {
        // job 은 시작한 version 을 들고 있어 탐색이 도는 사이 그 main 이 다음 merge 로 내려갔을 수 있다 — 반영 시점의
        // 상태로 다시 판정한다.
        versionWriteGuard.rejectUnlessActiveMain(versionId);
        applyDomain(versionId, RetrievalDomain.EXPRESSION, result.expression());
        applyDomain(versionId, RetrievalDomain.TABLE, result.table());
    }

    private void applyDomain(Long versionId, RetrievalDomain domain, DomainTuningSummary summary) {
        for (Map.Entry<String, Double> e : summary.changedWeights().entrySet()) {
            retrievalConfigService.set(versionId, domain, e.getKey(), e.getValue());
        }
        if (!summary.changedWeights().isEmpty()) {
            log.info("[AutoTuner] applied versionId={} domain={} keys={}",
                    versionId, domain.value(), summary.changedWeights().keySet());
        }
    }

    // strategy 조합은 RetrievalSimulator 의 builder 한 곳에서만 정의 — tuner / advisor 가 운영과
    // 다른 조합으로 갈리면 튜닝 최적점이 운영과 어긋난다.
    private ExpressionRetriever buildExpressionRetriever(List<ExpressionRetriever.Entry> entries,
                                                          Map<String, Double> w) {
        return RetrievalSimulator.buildRetriever(entries, w);
    }

    private Map<Long, String> expressionLabels(List<ExpressionRetriever.Entry> entries) {
        Map<Long, String> m = new HashMap<>();
        for (ExpressionRetriever.Entry e : entries) {
            String label = e.description();
            if (label == null || label.isBlank()) label = e.exprBody();
            m.put(e.expressionId(), label == null ? "" : label);
        }
        return m;
    }

    private Map<Long, String> expressionExprs(List<ExpressionRetriever.Entry> entries) {
        Map<Long, String> m = new HashMap<>();
        for (ExpressionRetriever.Entry e : entries) {
            m.put(e.expressionId(), e.exprBody() == null ? "" : e.exprBody());
        }
        return m;
    }

    private Map<Long, String> tableLabels(List<TableRetriever.Entry> entries) {
        Map<Long, String> m = new HashMap<>();
        for (TableRetriever.Entry e : entries) {
            m.put(e.tableId(), e.name() == null ? "" : e.name());
        }
        return m;
    }

    /**
     * @param beforeRecall expression domain 은 held-out 기준이다 (탐색 objective 와 같은 정의).
     *        운영 corpus 기준 값과 섞어 보고하지 말 것 — 항상 held-out 이 낮게 나온다.
     * @param beforeCorpusRecall 운영 corpus 기준 참고값. held-out 이 성립하지 않는 domain(semantic table)은 null.
     * @param improvedCases 제안으로 expected 를 모두 담게 된 case 수. 제안이 없으면 0.
     * @param regressedCases 제안으로 expected 를 놓치게 된 case — 순증에 가려지지 않게 따로 보고한다.
     * @param validatedGain 고르지 않은 case 위에서 잰 평균 이득(soft set recall, 0~1). 검증하지
     *        못했으면 null.
     * @param beforeExpandedRecall 같은 seed 예산으로 join 1-hop 확장까지 한 최종 결과의 set recall —
     *        운영이 프롬프트에 싣는 집합 기준. table domain 에서만 채워지고 expression 은 null.
     */
    public record DomainTuningSummary(String domain,
                                       double beforeRecall,
                                       double afterRecall,
                                       int beforeFullySatisfied,
                                       int afterFullySatisfied,
                                       int evaluatedCases,
                                       int topK,
                                       Map<String, Double> changedWeights,
                                       List<FailingCase> failingCases,
                                       String noEvalReason,
                                       Double beforeCorpusRecall,
                                       Double afterCorpusRecall,
                                       int improvedCases,
                                       List<FailingCase> regressedCases,
                                       Double validatedGain,
                                       Double beforeExpandedRecall,
                                       Double afterExpandedRecall) {
        public DomainTuningSummary {
            changedWeights = changedWeights == null ? Map.of() : Map.copyOf(changedWeights);
            failingCases = failingCases == null ? List.of() : List.copyOf(failingCases);
            regressedCases = regressedCases == null ? List.of() : List.copyOf(regressedCases);
        }
        public static DomainTuningSummary empty(String domain, int topK) {
            return empty(domain, topK, null);
        }
        // noEvalReason: evaluatedCases==0 일 때 UI 가 일반 문구 대신 보여줄 사유 (gold 추출 실패 원인).
        public static DomainTuningSummary empty(String domain, int topK, String noEvalReason) {
            return new DomainTuningSummary(domain, 0.0, 0.0, 0, 0, 0, topK, Map.of(), List.of(),
                    noEvalReason, null, null, 0, List.of(), null, null, null);
        }
    }

    // totalEvalCases는 dbConnection 전체 EvalCase 개수 — gold 추출 실패 case는 evaluatedCases에서 제외되므로 다를 수 있음.
    public record TuningResult(DomainTuningSummary expression,
                                DomainTuningSummary table,
                                int totalEvalCases,
                                long durationMs) {
    }
}
