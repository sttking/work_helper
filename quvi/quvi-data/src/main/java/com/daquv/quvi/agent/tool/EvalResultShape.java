package com.daquv.quvi.agent.tool;

import com.daquv.quvi.dto.eval.EvalRunCaseComparisonDto.Bucket;
import com.daquv.quvi.dto.eval.EvalRunConditionDto;
import com.daquv.quvi.dto.eval.EvalRunResultDto;
import com.daquv.quvi.dto.eval.UndecidableReason;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 테스트 도구 셋(ReadEval view status·ReadEval view runs)이 함께 쓰는 판정 어휘와 응답의 몸통 — 건수와 케이스 번호.
 * 번호는 상한 없이 전부 싣는다: 모델이 항목을 받아 세게 두면 덜 받거나 두 번 센다.
 */
public final class EvalResultShape {

    public static final String PASSED = "passed";
    public static final String FAILED = "failed";
    /** roll-up 하면 값이 맞는다 — 사람이 볼 통. 실패가 아니다. */
    public static final String GRAIN = "grain";
    /** gold 범위로 자르면 값이 맞는다 — 사람이 볼 통. 실패가 아니다. */
    public static final String RANGE = "range";
    /** roll-up 이 성립하지 않아 맞다·틀리다를 말할 수 없다. 실패가 아니다. */
    public static final String UNDECIDABLE = "undecidable";
    /** 돌렸지만 판정이 남지 않았다 — 통과로도 실패로도 세지 않는다. */
    public static final String NOT_JUDGED = "notJudged";
    /** 이 Branch 에서도 조상 Branch 에서도 돌린 적이 없다. 최신 상태에만 있다. */
    public static final String NOT_RUN = "notRun";

    /** 판정이 Undecidable 인데 사유 종류가 기록되지 않은 옛 결과의 칸. */
    static final String KIND_UNRECORDED = "UNRECORDED";

    private EvalResultShape() {}

    // 화면 배지·run 비교와 같은 규칙(Bucket) — 시간·Trajectory 축을 못 지났으면 Result 축이 Grain·Range·Undecidable 이어도 Fail 이다.
    public static String statusOf(EvalRunResultDto dto) {
        return statusOf(dto.getBucket());
    }

    /** 이력 항목의 칸 — 상태 조회가 쓰는 말과 같은 말로 옮긴다. */
    static String statusOf(Bucket bucket) {
        return switch (bucket) {
            case PASS -> PASSED;
            case FAIL -> FAILED;
            case GRAIN -> GRAIN;
            case RANGE -> RANGE;
            case UNDECIDABLE -> UNDECIDABLE;
            case NOT_JUDGED -> NOT_JUDGED;
        };
    }

    public static List<String> kindsOf(String verdictDetail) {
        List<String> kinds = UndecidableReason.kindsOf(verdictDetail).stream().map(Enum::name).toList();
        return kinds.isEmpty() ? List.of(KIND_UNRECORDED) : kinds;
    }

    /** 케이스 하나의 판정 — 번호, 칸, (Undecidable 이면) 사유 종류. */
    record Outcome(int displayNo, String status, List<String> kinds) {
        static Outcome of(int displayNo, EvalRunResultDto dto) {
            String status = statusOf(dto);
            return new Outcome(displayNo, status,
                    UNDECIDABLE.equals(status) ? kindsOf(dto.getVerdictDetail()) : List.of());
        }
    }

    /**
     * 건수·번호 묶음·정답률을 {@code body} 에 싣는다. {@code withNotRun} 은 최신 상태에서만 — run 에는 "안 돌림" 이
     * 없다. 칸마다 번호는 들어온 순서 그대로다(호출부가 정한다).
     * 한 케이스가 Undecidable 종류 둘에 들면 두 칸 모두에 번호가 있다.
     */
    static void putCountsAndCases(Map<String, Object> body, Collection<Outcome> outcomes, boolean withNotRun) {
        Map<String, List<Integer>> byStatus = new LinkedHashMap<>();
        for (String s : withNotRun
                ? List.of(PASSED, FAILED, GRAIN, RANGE, UNDECIDABLE, NOT_JUDGED, NOT_RUN)
                : List.of(PASSED, FAILED, GRAIN, RANGE, UNDECIDABLE, NOT_JUDGED)) {
            byStatus.put(s, new ArrayList<>());
        }
        Map<String, List<Integer>> undecidableByKind = new LinkedHashMap<>();
        for (Outcome o : outcomes) {
            byStatus.computeIfAbsent(o.status(), k -> new ArrayList<>()).add(o.displayNo());
            for (String kind : o.kinds()) {
                undecidableByKind.computeIfAbsent(kind, k -> new ArrayList<>()).add(o.displayNo());
            }
        }

        Map<String, Object> counts = new LinkedHashMap<>();
        byStatus.forEach((status, nos) -> counts.put(status, nos.size()));
        Map<String, Object> cases = new LinkedHashMap<>();
        byStatus.forEach((status, nos) -> cases.put(status, UNDECIDABLE.equals(status) ? undecidableByKind : nos));

        int total = outcomes.size();
        body.put("total", total);
        body.put("counts", counts);
        body.put("successRate", successRate(byStatus.get(PASSED).size(), total));
        body.put("cases", cases);
    }

    /** 분모는 전체 건수다 — 안 돌린 몫·판정 안 남은 몫만큼 낮게 나온다. */
    static double successRate(int passed, int total) {
        if (total == 0) return 0.0;
        return Math.round((double) passed / total * 1000.0) / 10.0;
    }

    /** run 조건 — 모델, 그 run 이 돈 Effort Preset 과 그 단계로 node 마다 건 생각 수준, 결과 비교 전역값과 상한. 스냅샷이 없는 옛 run 은 null. */
    static Map<String, Object> conditionsOf(EvalRunConditionDto c) {
        if (c == null) return null;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("llmModelName", c.getLlmModelName());
        out.put("effortPreset", c.getEffortPreset());
        if (c.getNodeEfforts() != null) {
            out.put("nodeEfforts", c.getNodeEfforts());
        }
        out.put("compare", c.getCompare());
        out.put("limits", c.getLimits());
        // 밖의 agent 가 돈 run 에만 있다 — 서버가 돈 run 의 줄은 이 칸이 생기기 전과 같다.
        if (c.agentDriven()) {
            out.put("mode", c.getMode());
            out.put("client", clientOf(c.getClient()));
        }
        return out;
    }

    static Map<String, Object> clientOf(EvalRunConditionDto.Client client) {
        if (client == null) return null;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("name", client.name());
        out.put("version", client.version());
        out.put("model", client.model());
        out.put("effort", client.effort());
        return out;
    }

    /**
     * 이번 run 을 직전 run 과 견준다 — 이번 run 이 다룬 케이스만. 회귀는 통과하다 통과하지 못하게 된 것, 개선은 그
     * 반대, moved 는 통과하지 못한 칸끼리 옮긴 것이다. 견줄 수 없는 케이스는 어느 쪽이 비었는지로 나눠 따로 둔다 —
     * 직전에 결과가 없거나 판정이 안 남았으면 notInPrevious, 직전엔 판정이 있었는데 이번에 안 남았으면 notJudgedNow.
     * 통과로도 실패로도 세지 않는다.
     */
    static Map<String, Object> versus(Long previousRunId, Collection<Outcome> now, Map<Integer, String> previous,
            EvalRunConditionDto nowCondition, EvalRunConditionDto previousCondition) {
        List<Integer> regressed = new ArrayList<>();
        List<Integer> improved = new ArrayList<>();
        List<Map<String, Object>> moved = new ArrayList<>();
        List<Integer> notInPrevious = new ArrayList<>();
        List<Integer> notJudgedNow = new ArrayList<>();
        for (Outcome o : now) {
            String before = previous.get(o.displayNo());
            if (before == null || NOT_JUDGED.equals(before)) {
                notInPrevious.add(o.displayNo());
                continue;
            }
            if (NOT_JUDGED.equals(o.status())) {
                notJudgedNow.add(o.displayNo());
                continue;
            }
            boolean passedBefore = PASSED.equals(before);
            boolean passedNow = PASSED.equals(o.status());
            if (passedBefore && !passedNow) {
                regressed.add(o.displayNo());
            } else if (!passedBefore && passedNow) {
                improved.add(o.displayNo());
            } else if (!passedBefore && !before.equals(o.status())) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("displayNo", o.displayNo());
                m.put("from", before);
                m.put("to", o.status());
                moved.add(m);
            }
        }
        regressed.sort(null);
        improved.sort(null);
        notInPrevious.sort(null);
        notJudgedNow.sort(null);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("runId", previousRunId);
        Map<String, Object> diff = conditionDiff(nowCondition, previousCondition);
        out.put("sameConditions", diff == null ? null : diff.isEmpty());
        if (diff != null && !diff.isEmpty()) out.put("conditionDiff", diff);
        out.put("regressed", regressed);
        out.put("improved", improved);
        out.put("moved", moved);
        out.put("notInPrevious", notInPrevious);
        out.put("notJudgedNow", notJudgedNow);
        return out;
    }

    /**
     * 다른 조건만 {키: [직전, 이번]}. 어느 한쪽 스냅샷이 없으면 null(견줄 수 없음). 실행 방식은 누가 답했는가(서버·밖의 agent)만
     * 견준다 — 서버가 돈 run 끼리의 순차·연속 차이는 조건으로 세지 않아 왔다.
     */
    static Map<String, Object> conditionDiff(EvalRunConditionDto now, EvalRunConditionDto before) {
        if (now == null || before == null) return null;
        Map<String, Object> diff = new LinkedHashMap<>();
        if (!Objects.equals(now.getLlmModelName(), before.getLlmModelName())) {
            diff.put("llmModelName", List.of(String.valueOf(before.getLlmModelName()),
                    String.valueOf(now.getLlmModelName())));
        }
        if (!Objects.equals(now.getEffortPreset(), before.getEffortPreset())) {
            diff.put("effortPreset", List.of(String.valueOf(before.getEffortPreset()),
                    String.valueOf(now.getEffortPreset())));
        }
        putDiffs(diff, before.getCompare(), now.getCompare());
        putDiffs(diff, before.getLimits(), now.getLimits());
        if (now.agentDriven() != before.agentDriven()) {
            diff.put("mode", List.of(answeredBy(before), answeredBy(now)));
        }
        EvalRunConditionDto.Client a = before.getClient();
        EvalRunConditionDto.Client b = now.getClient();
        putDiff(diff, "client.name", a == null ? null : a.name(), b == null ? null : b.name());
        putDiff(diff, "client.version", a == null ? null : a.version(), b == null ? null : b.version());
        putDiff(diff, "client.model", a == null ? null : a.model(), b == null ? null : b.model());
        putDiff(diff, "client.effort", a == null ? null : a.effort(), b == null ? null : b.effort());
        return diff;
    }

    private static String answeredBy(EvalRunConditionDto c) {
        return c.agentDriven() ? EvalRunConditionDto.MODE_AGENT_DRIVEN : "serverDriven";
    }

    private static void putDiff(Map<String, Object> diff, String key, Object before, Object now) {
        if (!Objects.equals(before, now)) {
            diff.put(key, List.of(String.valueOf(before), String.valueOf(now)));
        }
    }

    private static void putDiffs(Map<String, Object> diff, Map<String, Object> before, Map<String, Object> now) {
        Map<String, Object> a = before != null ? before : Map.of();
        Map<String, Object> b = now != null ? now : Map.of();
        for (String key : union(a.keySet(), b.keySet())) {
            if (!Objects.equals(a.get(key), b.get(key))) {
                diff.put(key, List.of(String.valueOf(a.get(key)), String.valueOf(b.get(key))));
            }
        }
    }

    private static List<String> union(Collection<String> a, Collection<String> b) {
        List<String> out = new ArrayList<>(a);
        for (String k : b) if (!out.contains(k)) out.add(k);
        return out;
    }
}
