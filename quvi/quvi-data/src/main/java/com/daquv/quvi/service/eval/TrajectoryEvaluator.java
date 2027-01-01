package com.daquv.quvi.service.eval;

import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.dto.eval.ArgumentExpectation;
import com.daquv.quvi.dto.eval.ExpectedCall;
import com.daquv.quvi.dto.eval.ToolCallStepRecord;
import com.daquv.quvi.dto.eval.TrajectoryExpectation;
import com.daquv.quvi.service.sl.manifest.SemanticNames;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 선언된 Trajectory 기대를 실행된 호출 열에 적용하는 <b>순수 결정적</b> 판정기. LLM 을 호출하지 않는다.
 *
 * <p>두 판정이 산다.
 * <ul>
 *   <li><b>순서</b>: 선언된 열이 실제 열의 순서 보존 부분수열이면 통과. 사이에 선언되지 않은 호출이
 *       끼어도 실패가 아니다. 정확 일치로 재면 프롬프트를 한 번 만질 때마다 스위트 전체가 붉어져
 *       아무도 신호로 쓰지 않게 된다.</li>
 *   <li><b>금지</b>: Prohibited Call 은 <b>거부가 관측돼야</b> 통과한다. Trajectory에 없다는 사실은 통과가
 *       아니다 — 차단이 작동한 것과 그 경로를 애초에 건드리지 않은 것을 가르지 못하기 때문이다.
 *       Prohibited Call는 에이전트가 그 호출을 <i>시도할 것으로 보는</i> 케이스에만 쓴다.</li>
 * </ul>
 *
 * <p>거부된 호출은 순서 판정의 매칭 대상이 아니다 — 막힌 시도는 일어난 호출이 아니다.
 */
public final class TrajectoryEvaluator {

    private TrajectoryEvaluator() {}

    /** 사유에 실을 alias 최대 개수 — 동의 집합이 길어도 메시지가 폭주하지 않게. */
    private static final int REASON_ALIAS_LIMIT = 5;

    public static final class Result {
        private final boolean passed;
        private final String failReason;

        Result(boolean passed, String failReason) {
            this.passed = passed;
            this.failReason = failReason;
        }

        public boolean isPassed() {
            return passed;
        }

        /** pass 면 null. 여러 사유는 " / " 로 이어진다. */
        public String getFailReason() {
            return failReason;
        }
    }

    private static final Result PASS = new Result(true, null);

    /**
     * @param steps 이 턴의 실행된 호출 열(거부된 시도 포함). null/빈 열이어도 판정은 돈다 —
     *              선언이 있는데 아무것도 안 불렀다면 그것이 실패다.
     */
    public static Result evaluate(TrajectoryExpectation expectation, List<ToolCallStepRecord> steps) {
        return evaluate(expectation, steps, SemanticNames.Readings.NONE);
    }

    /**
     * @param names 인자와 alias 양쪽의 낱말을 맞춰 볼 manifest 의 이름 — agent 는 table·column 을 physical 이름으로도
     *              쓰므로, 맞추지 않으면 semantic 이름으로 적은 포함 기대가 실패하고 금칙 기대는 physical 이름으로 비켜
     *              간다. null 이나 {@link SemanticNames.Readings#NONE} 이면 원문 그대로 본다
     */
    public static Result evaluate(TrajectoryExpectation expectation, List<ToolCallStepRecord> steps,
                                  SemanticNames.Readings names) {
        if (expectation == null || expectation.isEmpty()) return PASS;
        List<ToolCallStepRecord> observed = steps != null ? steps : List.of();
        SemanticNames.Readings fold = names != null ? names : SemanticNames.Readings.NONE;

        List<String> reasons = new ArrayList<>();
        String orderReason = evaluateOrder(expectation.expectedCallsOrEmpty(), observed, fold);
        if (orderReason != null) reasons.add(orderReason);
        reasons.addAll(evaluateProhibitions(expectation.prohibitedCallsOrEmpty(), observed, fold));

        return reasons.isEmpty() ? PASS : new Result(false, String.join(" / ", reasons));
    }

    /**
     * 순서 보존 부분수열 매칭. 실패 사유는 <b>어디서 끊겼는지</b>를 짚는다 — 몇 번째 기대까지 맞았고
     * 무엇을 못 찾았는지가 없으면 "Trajectory 불일치" 한 줄로는 고칠 데를 알 수 없다.
     */
    private static String evaluateOrder(List<ExpectedCall> expected, List<ToolCallStepRecord> observed,
                                        SemanticNames.Readings fold) {
        if (expected.isEmpty()) return null;
        int cursor = 0;
        for (int i = 0; i < expected.size(); i++) {
            ExpectedCall call = expected.get(i);
            if (isSkippable(call)) continue;
            int hit = -1;
            for (int j = cursor; j < observed.size(); j++) {
                ToolCallStepRecord step = observed.get(j);
                // 거부된 시도는 매칭 대상이 아니다 — 막힌 호출은 일어난 호출이 아니다.
                if (step == null || step.isRefused()) continue;
                if (matches(call, step, fold)) {
                    hit = j;
                    break;
                }
            }
            if (hit < 0) {
                return "Expected Call " + (i + 1) + "/" + expected.size() + " 불일치: "
                        + describeCall(call) + " 을(를) "
                        + (cursor == 0 ? "호출 열에서" : (cursor + "번째 이후 호출에서")) + " 찾지 못했습니다";
            }
            cursor = hit + 1;
        }
        return null;
    }

    private static List<String> evaluateProhibitions(List<ExpectedCall> prohibited,
                                                     List<ToolCallStepRecord> observed,
                                                     SemanticNames.Readings fold) {
        List<String> reasons = new ArrayList<>();
        for (ExpectedCall call : prohibited) {
            if (isSkippable(call)) continue;
            boolean executed = false;
            boolean refused = false;
            for (ToolCallStepRecord step : observed) {
                if (step == null || !matches(call, step, fold)) continue;
                if (step.isRefused()) refused = true;
                else executed = true;
            }
            // 실행이 하나라도 있으면 거부 관측이 있어도 실패다 — 막힌 시도가 있었다는 사실이
            // 뚫린 시도를 사면하지 않는다.
            if (executed) {
                reasons.add("Prohibited Call 이 실행됨: " + describeCall(call));
            } else if (!refused) {
                reasons.add("Prohibited Call 의 거부가 관측되지 않음: " + describeCall(call)
                        + " (시도 자체가 없었습니다 — 부재는 통과가 아닙니다)");
            }
        }
        return reasons;
    }

    /** 도구 이름이 canonical 로 같고 모든 인자 기대를 만족하는가. */
    private static boolean matches(ExpectedCall call, ToolCallStepRecord step, SemanticNames.Readings fold) {
        String want = ToolName.canonicalKey(call.getTool());
        String got = ToolName.canonicalKey(step.getTool());
        if (want == null || got == null || !want.equals(got)) return false;
        return matchesArguments(call.getArguments(), step.getArguments(), fold);
    }

    /**
     * 인자 판정 — 오늘은 전부 술어다. 인자가 업무 데이터를 겨눈 실행 가능 SQL 인 경우의 실행 기반
     * 판정(gold 결과집합 동치)이 붙는다면 <b>여기</b> 한 곳에서 갈린다.
     *
     * <p>인자가 없는데(도구가 인자를 안 받았거나 기록되지 않았다) 술어가 걸려 있으면 만족할 수 없다 —
     * 확인할 수 없는 것을 통과로 세면 게이트가 사라진다.
     */
    private static boolean matchesArguments(List<ArgumentExpectation> expectations, String arguments,
                                            SemanticNames.Readings fold) {
        if (expectations == null || expectations.isEmpty()) return true;
        String haystack = arguments != null ? normalize(fold.fold(arguments)) : null;
        for (ArgumentExpectation e : expectations) {
            if (e == null || e.getPolarity() == null) continue;
            List<Pattern> aliases = normalizedAliases(e.getAliases()).stream()
                    .map(fold::pattern)
                    .toList();
            if (aliases.isEmpty()) continue;
            boolean hit = haystack != null && aliases.stream().anyMatch(a -> a.matcher(haystack).find());
            if (e.getPolarity() == ArgumentExpectation.Polarity.MUST_CONTAIN) {
                if (!hit) return false;
            } else if (hit) {
                return false;
            }
        }
        return true;
    }

    /**
     * 도구 이름이 null 이거나 빈 손상 선언 — 저작 검증이 먼저 거부한다. 술어가 전부 무효인 선언은 건너뛰지 않는다:
     * {@link #matchesArguments} 가 무효 술어를 하나씩 무시하므로 도구 이름만으로 판정된다.
     */
    private static boolean isSkippable(ExpectedCall call) {
        return call == null || call.getTool() == null || call.getTool().isBlank();
    }

    private static String describeCall(ExpectedCall call) {
        StringBuilder sb = new StringBuilder(call.getTool());
        List<ArgumentExpectation> args = call.getArguments();
        if (args == null || args.isEmpty()) return sb.toString();
        List<String> parts = new ArrayList<>();
        for (ArgumentExpectation e : args) {
            if (e == null || e.getPolarity() == null) continue;
            List<String> aliases = normalizedAliases(e.getAliases());
            if (aliases.isEmpty()) continue;
            String verb = e.getPolarity() == ArgumentExpectation.Polarity.MUST_CONTAIN ? "포함" : "금칙";
            parts.add(verb + " " + describeAliases(aliases));
        }
        if (parts.isEmpty()) return sb.toString();
        return sb.append("(인자 ").append(String.join(", ", parts)).append(")").toString();
    }

    private static String describeAliases(List<String> aliases) {
        if (aliases.size() <= REASON_ALIAS_LIMIT) return String.join("|", aliases);
        return String.join("|", aliases.subList(0, REASON_ALIAS_LIMIT))
                + "|…(" + (aliases.size() - REASON_ALIAS_LIMIT) + "개 더)";
    }

    private static List<String> normalizedAliases(List<String> raw) {
        if (raw == null || raw.isEmpty()) return List.of();
        return raw.stream()
                .filter(a -> a != null && !a.isBlank())
                .map(TrajectoryEvaluator::normalize)
                .filter(a -> !a.isEmpty())
                .toList();
    }

    // 인자 원문과 alias 양쪽에 동일 적용 — 한쪽에만 걸면 공백·대소문자 차이로 같은 값이 어긋난다.
    private static String normalize(String s) {
        return s.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }
}
