package com.daquv.quvi.agent.tool;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import com.daquv.quvi.agent.tool.EvalResultShape.Outcome;
import com.daquv.quvi.dto.eval.EvalRunCaseComparisonDto.Bucket;
import com.daquv.quvi.dto.eval.EvalRunConditionDto;
import com.daquv.quvi.entity.EvalSplit;
import com.daquv.quvi.entity.EvalCase;
import com.daquv.quvi.entity.EvalRun;
import com.daquv.quvi.entity.EvalRunResult;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.service.eval.AgentDrivenEvalRunService;
import com.daquv.quvi.service.eval.EvalRunService;

/**
 * Eval 도구가 서는 배포(MCP 서버를 연 배포)의 ReadEval 이 판정을 train·held-out 으로 갈라 읽는 자리 — held-out 케이스는 건수로만 나간다. 두 run 의 정답률
 * 차이가 같은 조건의 run 들이 보인 흔들림(잡음) 안인지도 여기서 잰다.
 */
public final class EvalReadings {

    static final String TRAIN = EvalSplit.TRAIN.wire();
    static final String HELD_OUT = EvalSplit.HELD_OUT.wire();
    /** 잡음을 재는 같은 조건의 run 수 — 이번 run 을 포함해 많아야 다섯. */
    static final int NOISE_RUNS = 5;
    // 같은 조건의 run 을 찾으려 거슬러 읽는 run 수 — 조건이 다른 run 이 사이에 끼어도 다섯을 모을 만큼만 읽는다.
    static final int NOISE_SCAN = 20;
    static final String NOISE_UNKNOWN = "Fewer than 2 completed runs on this Version share this run's conditions and "
            + "cases, so the noise is unknown; repeat the run under the same conditions to measure it.";

    private final EvalRunService evalRunService;
    private final EvalCaseRepository evalCaseRepository;
    private final AgentDrivenEvalRunService evalRuns;

    public EvalReadings(EvalRunService evalRunService, EvalCaseRepository evalCaseRepository,
                        AgentDrivenEvalRunService evalRuns) {
        this.evalRunService = evalRunService;
        this.evalCaseRepository = evalCaseRepository;
        this.evalRuns = evalRuns;
    }

    /** 케이스 id → 지금의 쪽. 그 사이 지워진 케이스는 빠진다. */
    Map<Integer, EvalSplit> splitsOf(Collection<Integer> evalCaseIds) {
        Map<Integer, EvalSplit> out = new HashMap<>();
        List<Integer> ids = evalCaseIds.stream().filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) return out;
        for (EvalCase t : evalCaseRepository.findAllByIdInWithToolLimits(ids)) {
            out.put(t.getId(), EvalSplit.of(t.getEvalSplit(), t.getCaseKey()));
        }
        return out;
    }

    /**
     * run 의 결과가 가리킨 케이스 id → 쪽. 밖의 agent 가 돈 run 은 연 때의 쪽이고(그 run 의 분모가 그것이다), 서버가 돈 run 은 지금의
     * 쪽이다.
     */
    Map<Integer, EvalSplit> runSplits(Long runId, Collection<Integer> evalCaseIds) {
        List<AgentDrivenEvalRunService.Target> targets = evalRuns.targetsOf(runId);
        if (targets.isEmpty()) return splitsOf(evalCaseIds);
        Map<Integer, EvalSplit> out = new HashMap<>();
        targets.forEach(t -> out.put(t.id(), t.split()));
        return out;
    }

    /**
     * 짝지은 행의 케이스 id → 쪽. 이 run 을 연 때의 쪽, 없으면 기준 run 을 연 때의 쪽, 그것도 없으면 지금의 쪽이다. 지워져 쪽을 알 수 없는
     * 케이스는 빠진다.
     *
     * @param baseRunId 기준이 run 하나가 아니면 null
     */
    Map<Integer, EvalSplit> pairSplits(Long runId, Long baseRunId, Collection<Integer> evalCaseIds) {
        Map<Integer, EvalSplit> out = splitsOf(evalCaseIds);
        if (baseRunId != null) evalRuns.targetsOf(baseRunId).forEach(t -> out.put(t.id(), t.split()));
        evalRuns.targetsOf(runId).forEach(t -> out.put(t.id(), t.split()));
        return out;
    }

    /** 이 Version 들에 있는 케이스의 case_key 가운데, 있는 Version 모두에서 train 인 것. null 인 Version 은 건너뛴다. */
    Set<String> trainKeysIn(Collection<Long> versionIds) {
        Set<String> train = new HashSet<>();
        Set<String> heldOut = new HashSet<>();
        versionIds.stream().filter(Objects::nonNull).distinct()
                .flatMap(id -> evalCaseRepository.findByVersionIdOrderByIdAsc(id).stream())
                .forEach(t -> (splitOf(t) == EvalSplit.TRAIN ? train : heldOut).add(t.getCaseKey()));
        train.removeAll(heldOut);
        return train;
    }

    boolean agentDriven(Long runId) {
        return !evalRuns.targetsOf(runId).isEmpty();
    }

    /** 밖의 agent 가 돈 run 에서 답이 남지 않은 대상의 수(쪽별). 서버가 돈 run 은 빈 map. */
    Map<EvalSplit, Integer> unansweredOf(Long runId, Collection<Integer> answered) {
        Map<EvalSplit, Integer> out = new HashMap<>();
        for (AgentDrivenEvalRunService.Target t : evalRuns.targetsOf(runId)) {
            if (!answered.contains(t.id())) out.merge(t.split(), 1, Integer::sum);
        }
        return out;
    }

    static EvalSplit splitOf(EvalCase t) {
        return EvalSplit.of(t.getEvalSplit(), t.getCaseKey());
    }

    /**
     * 쪽마다 건수와 정답률 — 쪽의 분모는 그 쪽의 케이스 수다.
     *
     * @param extraNotJudged 결과 행이 없어 번호가 없는 대상의 수(쪽별) — 판정 없음으로 센다
     */
    static Map<String, Object> splitCounts(Collection<Outcome> outcomes, Map<Integer, EvalSplit> splitByNo,
                                           boolean withNotRun, Map<EvalSplit, Integer> extraNotJudged) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (EvalSplit split : EvalSplit.values()) {
            List<Outcome> mine = outcomes.stream().filter(o -> splitByNo.get(o.displayNo()) == split).toList();
            Map<String, Object> body = new LinkedHashMap<>();
            EvalResultShape.putCountsAndCases(body, mine, withNotRun);
            body.remove("cases");
            int extra = extraNotJudged == null ? 0 : extraNotJudged.getOrDefault(split, 0);
            if (extra > 0) {
                @SuppressWarnings("unchecked")
                Map<String, Object> counts = (Map<String, Object>) body.get("counts");
                counts.merge(EvalResultShape.NOT_JUDGED, extra, (a, b) -> (Integer) a + (Integer) b);
                int total = (Integer) body.get("total") + extra;
                body.put("total", total);
                body.put("successRate", EvalResultShape.successRate((Integer) counts.get(EvalResultShape.PASSED),
                        total));
            }
            out.put(split.wire(), body);
        }
        return out;
    }

    /** train 케이스만의 번호 묶음 — held-out 의 번호는 판정별로 나가지 않는다. */
    static Object trainCases(Collection<Outcome> outcomes, Map<Integer, EvalSplit> splitByNo, boolean withNotRun) {
        Map<String, Object> body = new LinkedHashMap<>();
        EvalResultShape.putCountsAndCases(body,
                outcomes.stream().filter(o -> splitByNo.get(o.displayNo()) == EvalSplit.TRAIN).toList(), withNotRun);
        return body.get("cases");
    }

    /**
     * run 하나를 직전 run 과 쪽마다 견준다 — train 은 번호까지, held-out 은 건수만. 쪽마다 정답률의 차이와 같은 조건의 run 들이 보인
     * 흔들림을 함께 싣는다. 직전 run 이 없으면 null.
     *
     * @param now            이번 run 의 판정(번호 = 조회하는 대화의 번호)
     * @param previousByNo   직전 run 의 판정을 같은 번호로 옮긴 것
     */
    Map<String, Object> versus(EvalRun run, Long previousRunId, Collection<Outcome> now,
                               Map<Integer, EvalSplit> splitByNo, Map<Integer, String> previousByNo) {
        if (previousRunId == null) return null;
        Map<Long, EvalRunConditionDto> conditions = evalRunService.readRunConditions(List.of(run.getId(),
                previousRunId));
        EvalRunConditionDto nowCondition = conditions.get(run.getId());
        Map<EvalSplit, Tally> nowTally = tallyOf(run.getId());
        Map<EvalSplit, Tally> previousTally = tallyOf(previousRunId);
        Map<EvalSplit, Noise> noise = noiseOf(run, nowCondition);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("runId", previousRunId);
        boolean unknownNoise = false;
        for (EvalSplit split : EvalSplit.values()) {
            List<Outcome> mine = now.stream().filter(o -> splitByNo.get(o.displayNo()) == split).toList();
            Map<String, Object> diff = EvalResultShape.versus(previousRunId, mine, previousByNo, nowCondition,
                    conditions.get(previousRunId));
            out.putIfAbsent("sameConditions", diff.get("sameConditions"));
            if (diff.containsKey("conditionDiff")) out.putIfAbsent("conditionDiff", diff.get("conditionDiff"));
            Map<String, Object> side = new LinkedHashMap<>();
            for (String key : List.of("regressed", "improved", "moved", "notInPrevious", "notJudgedNow")) {
                Object v = diff.get(key);
                side.put(key, split == EvalSplit.TRAIN ? v : v instanceof Collection<?> c ? c.size() : v);
            }
            Tally a = previousTally.get(split);
            Tally b = nowTally.get(split);
            Map<String, Object> rate = new LinkedHashMap<>();
            rate.put("previous", a == null ? null : a.rate());
            rate.put("now", b == null ? null : b.rate());
            Double delta = a == null || b == null ? null : round(b.rate() - a.rate());
            rate.put("delta", delta);
            side.put("successRate", rate);
            Noise n = noise.get(split);
            side.put("noise", n.body());
            Boolean within = delta == null || n.runs() < 2 ? null : Math.abs(delta) <= 2 * n.stdev() + 1e-9;
            side.put("withinNoise", within);
            unknownNoise |= n.runs() < 2;
            out.put(split.wire(), side);
        }
        if (unknownNoise) out.put("noiseNote", NOISE_UNKNOWN);
        return out;
    }

    record Tally(int total, int passed) {
        double rate() {
            return EvalResultShape.successRate(passed, total);
        }
    }

    /**
     * run 하나의 쪽별 건수 — 밖의 agent 가 돈 run 은 대상 목록이 분모이고(답하지 않은 케이스는 판정 없음), 서버가 돈 run 은 결과
     * 행이 분모다. 쪽은 케이스의 지금 쪽이다.
     */
    Map<EvalSplit, Tally> tallyOf(Long runId) {
        List<EvalRunResult> rows = evalRunService.getResults(runId);
        List<AgentDrivenEvalRunService.Target> targets = evalRuns.targetsOf(runId);
        Map<Integer, EvalSplit> split = new HashMap<>();
        if (!targets.isEmpty()) {
            // 대상 목록은 run 을 연 때의 쪽이다 — 사람이 그 뒤 쪽을 바꿔도 그 run 의 분모는 연 때의 것이다.
            targets.forEach(t -> split.put(t.id(), t.split()));
        } else {
            split.putAll(splitsOf(rows.stream().map(EvalRunResult::getEvalCaseId).toList()));
        }
        Map<EvalSplit, int[]> counts = new HashMap<>();
        for (EvalSplit s : EvalSplit.values()) counts.put(s, new int[2]);
        Set<Integer> answered = new HashSet<>();
        for (EvalRunResult r : rows) {
            EvalSplit s = split.get(r.getEvalCaseId());
            if (s == null) continue;
            answered.add(r.getEvalCaseId());
            counts.get(s)[0]++;
            if (Bucket.of(r.getOverallPassed(), r.getResultVerdict(), r.getTimePassed(), r.getTrajectoryPassed())
                    == Bucket.PASS) {
                counts.get(s)[1]++;
            }
        }
        for (AgentDrivenEvalRunService.Target t : targets) {
            if (!answered.contains(t.id())) counts.get(t.split())[0]++;
        }
        Map<EvalSplit, Tally> out = new HashMap<>();
        counts.forEach((s, c) -> out.put(s, new Tally(c[0], c[1])));
        return out;
    }

    record Noise(int runs, double stdev, Double min, Double max) {
        Map<String, Object> body() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("runs", runs);
            m.put("stdev", runs < 2 ? null : stdev);
            m.put("min", min);
            m.put("max", max);
            return m;
        }
    }

    /**
     * 같은 Version 에서 끝난 run 가운데 이번 run 과 조건(conditionDiff 가 빈 것)과 케이스 묶음이 같은 것, 새것부터 많아야
     * {@link #NOISE_RUNS} 개의 쪽별 정답률 흔들림. 이번 run 이 끝났으면 그것도 든다.
     */
    Map<EvalSplit, Noise> noiseOf(EvalRun run, EvalRunConditionDto condition) {
        List<EvalRun> candidates = evalRunService.recentCompletedOn(run.getUniverseId(), run.getVersionId(),
                NOISE_SCAN);
        Map<Long, EvalRunConditionDto> conditions = evalRunService.readRunConditions(
                candidates.stream().map(EvalRun::getId).toList());
        Set<Integer> cases = caseSetOf(run.getId());
        List<Map<EvalSplit, Tally>> picked = new ArrayList<>();
        for (EvalRun other : candidates) {
            if (picked.size() >= NOISE_RUNS) break;
            EvalRunConditionDto c = conditions.get(other.getId());
            Map<String, Object> diff = condition == null || c == null ? null
                    : EvalResultShape.conditionDiff(condition, c);
            if (diff == null || !diff.isEmpty() || !Objects.equals(effortOf(run), effortOf(other))
                    || !cases.equals(caseSetOf(other.getId()))) {
                continue;
            }
            picked.add(tallyOf(other.getId()));
        }
        Map<EvalSplit, Noise> out = new HashMap<>();
        for (EvalSplit s : EvalSplit.values()) {
            List<Double> rates = picked.stream().map(t -> t.get(s)).filter(Objects::nonNull)
                    .filter(t -> t.total() > 0).map(Tally::rate).toList();
            out.put(s, noise(rates));
        }
        return out;
    }

    static Noise noise(List<Double> rates) {
        if (rates.isEmpty()) return new Noise(0, 0, null, null);
        double mean = rates.stream().mapToDouble(Double::doubleValue).average().orElse(0);
        double variance = rates.stream().mapToDouble(r -> (r - mean) * (r - mean)).sum() / rates.size();
        return new Noise(rates.size(), round(Math.sqrt(variance)),
                rates.stream().mapToDouble(Double::doubleValue).min().orElse(0),
                rates.stream().mapToDouble(Double::doubleValue).max().orElse(0));
    }

    private static String effortOf(EvalRun run) {
        return run.getEffortPreset();
    }

    private Set<Integer> caseSetOf(Long runId) {
        List<AgentDrivenEvalRunService.Target> targets = evalRuns.targetsOf(runId);
        Set<Integer> out = new HashSet<>();
        if (!targets.isEmpty()) {
            targets.forEach(t -> out.add(t.id()));
            return out;
        }
        evalRunService.getResults(runId).forEach(r -> out.add(r.getEvalCaseId()));
        return out;
    }

    private static double round(double v) {
        return Math.round(v * 10.0) / 10.0;
    }
}
