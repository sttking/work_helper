package com.daquv.quvi.service.agent;

import com.daquv.quvi.config.QuviSettingDefaults;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.service.decision.DecisionNodeSpec;
import com.daquv.quvi.service.decision.DecisionNodes;
import com.daquv.quvi.service.sql.PresentationConfig;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * node override 중 값이 열려 있지 않은 항목들의 선택지.
 */
public final class NodeOverrideChoices {

    public static final List<String> EFFORT = List.of("none", "low", "medium", "high");
    /** Effort Preset 의 이름 — 고정 네 단계다. 채팅 칩·API·MCP 가 이 이름으로 고르고, node 는 단계마다 effort 를 정한다. */
    public static final List<String> EFFORT_PRESETS = List.of("none", "low", "medium", "high");

    /**
     * 그 node 만 읽는 on/off 항목과 비었을 때 서는 값. 읽지 않는 node 에 그 칸을 보이면 켜 둔 값이
     * 아무 일도 하지 않는데 화면은 켜졌다고 말한다. 값은 런타임이 빈 칸을 푸는 상수와 같은 것이어야
     * 한다 — 화면이 빈 칸을 이 값으로 그린다.
     */
    public static Map<String, Boolean> switchDefaults(NodeType nodeType) {
        return switch (nodeType) {
            // finalAfterDataResponse 는 orchestrator 에만 선다 — sqlAgent 는 MakeDataResponse 를 부르지 않아 켜도 아무 일이 없다.
            case SQL_AGENT -> Map.of("concurrentToolExecution", QuviSettingDefaults.CONCURRENT_TOOL_EXECUTION,
                    "dataResponseFallback", QuviSettingDefaults.DATA_RESPONSE_FALLBACK,
                    "finalOnLimit", QuviSettingDefaults.AGENT_FINAL_ON_LIMIT,
                    "textToolCallGuard", QuviSettingDefaults.AGENT_TEXT_TOOL_CALL_GUARD,
                    "lengthRetryNudge", QuviSettingDefaults.AGENT_LENGTH_RETRY_NUDGE,
                    "toolCallRequired", QuviSettingDefaults.AGENT_TOOL_CALL_REQUIRED,
                    "executeSqlFromText", QuviSettingDefaults.AGENT_EXECUTE_SQL_FROM_TEXT);
            case QUVI_BOT -> Map.of("concurrentToolExecution", QuviSettingDefaults.CONCURRENT_TOOL_EXECUTION,
                    "finalOnLimit", QuviSettingDefaults.AGENT_FINAL_ON_LIMIT,
                    "textToolCallGuard", QuviSettingDefaults.AGENT_TEXT_TOOL_CALL_GUARD,
                    "lengthRetryNudge", QuviSettingDefaults.AGENT_LENGTH_RETRY_NUDGE,
                    "toolCallRequired", QuviSettingDefaults.AGENT_TOOL_CALL_REQUIRED);
            case ORCHESTRATOR -> Map.of("concurrentToolExecution", QuviSettingDefaults.CONCURRENT_TOOL_EXECUTION,
                    "finalOnLimit", QuviSettingDefaults.AGENT_FINAL_ON_LIMIT,
                    "finalAfterDataResponse", QuviSettingDefaults.AGENT_FINAL_AFTER_DATA_RESPONSE,
                    "textToolCallGuard", QuviSettingDefaults.AGENT_TEXT_TOOL_CALL_GUARD,
                    "lengthRetryNudge", QuviSettingDefaults.AGENT_LENGTH_RETRY_NUDGE,
                    "toolCallRequired", QuviSettingDefaults.AGENT_TOOL_CALL_REQUIRED);
            case PROSPECTOR -> Map.of("concurrentToolExecution", QuviSettingDefaults.CONCURRENT_TOOL_EXECUTION,
                    "finalOnLimit", QuviSettingDefaults.AGENT_FINAL_ON_LIMIT,
                    "textToolCallGuard", QuviSettingDefaults.AGENT_TEXT_TOOL_CALL_GUARD,
                    "lengthRetryNudge", QuviSettingDefaults.AGENT_LENGTH_RETRY_NUDGE,
                    "toolCallRequired", QuviSettingDefaults.AGENT_TOOL_CALL_REQUIRED);
            default -> Map.of();
        };
    }

    /**
     * 그 node 만 읽는 숫자 override 항목과 비었을 때 서는 값. {@link #switchDefaults} 와 같은 계약이다 —
     * 화면은 여기 있는 항목만 그리고 빈 칸을 이 값으로 보여 준다. 범위 설정으로 떨어지는 칸(LLM 파라미터·
     * {@code retryCount})은 여기 두지 않는다 — 빈 칸이 상수가 아니라 그 범위의 값이다.
     */
    public static Map<String, Integer> numberDefaults(NodeType nodeType) {
        if (nodeType == NodeType.SQL_AGENT) {
            return Map.of("maxRepeatedFailures", QuviSettingDefaults.AGENT_MAX_REPEATED_FAILURES,
                    "noProgressWarnAfter", QuviSettingDefaults.AGENT_NO_PROGRESS_WARN_AFTER,
                    "sameToolWarnAfter", QuviSettingDefaults.AGENT_SAME_TOOL_WARN_AFTER,
                    "resultViewMaxChars", PresentationConfig.DEFAULT_PAGE_CHARS,
                    "maxLoopSeconds", QuviSettingDefaults.SQL_AGENT_MAX_LOOP_SECONDS);
        }
        return nodeType.isToolCalling()
                ? Map.of("maxRepeatedFailures", QuviSettingDefaults.AGENT_MAX_REPEATED_FAILURES,
                        "noProgressWarnAfter", QuviSettingDefaults.AGENT_NO_PROGRESS_WARN_AFTER,
                        "sameToolWarnAfter", QuviSettingDefaults.AGENT_SAME_TOOL_WARN_AFTER)
                : Map.of();
    }

    /**
     * 헛도는 loop 의 횟수 칸(무진전·같은 tool 경고)이 틀렸으면 그 사유, 아니면 null. 빈 칸(null)은 끔이라 통과한다.
     * 런타임은 2 미만을 끔으로 읽는다 — 저장을 받으면 적은 값이 아무 일도 하지 않는데 화면에는 남는다.
     */
    public static String stallCountRefusal(NodeOverride o) {
        if (o.getNoProgressWarnAfter() != null && o.getNoProgressWarnAfter() < 2) {
            return "noProgressWarnAfter must be 2 or more: " + o.getNoProgressWarnAfter();
        }
        if (o.getSameToolWarnAfter() != null && o.getSameToolWarnAfter() < 2) {
            return "sameToolWarnAfter must be 2 or more: " + o.getSameToolWarnAfter();
        }
        return null;
    }

    /**
     * 루프 시간 칸이 틀렸으면 그 사유, 아니면 null. 빈 칸(null)은 기본값이라 통과한다. 천장보다 큰 값은 받는다 — 천장은 배포마다 달라
     * 저장하는 자리에서 알 수 없고, 실행이 천장까지만 쓴다.
     */
    public static String loopTimeRefusal(NodeOverride o) {
        if (o.getMaxLoopSeconds() != null && o.getMaxLoopSeconds() < 1) {
            return "maxLoopSeconds must be 1 or more: " + o.getMaxLoopSeconds();
        }
        return null;
    }

    /**
     * 판정 방식이 틀렸으면 그 사유, 아니면 null. 판정 방식은 Decision Node 만 정할 수 있고, Decision Head 로 판정하려면 쓸 head 를
     * 가리켜야 한다. 가리키는 head 가 실재하는지는 호출한 쪽이 본다(Universe 의 행이다). Provider Decision 은 provider 에 판정 API 가
     * 없어도 저장된다 — 그 호출이 생성으로 돈다(DN-I1).
     */
    public static String decisionRefusal(NodeType nodeType, NodeOverride o) {
        String mode = o.getDecisionMode();
        Double threshold = o.getDecisionThreshold();
        if (threshold != null) {
            if (DecisionNodes.of(nodeType).map(s -> s.kind() != DecisionNodeSpec.Kind.LINKING).orElse(true)) {
                return "decisionThreshold applies only to a Linking Decision Node: " + nodeType;
            }
            if (!(threshold > 0 && threshold <= 1)) {
                return "Threshold must be above 0 and at most 1: " + threshold;
            }
        }
        if (mode == null && o.getDecisionHeadId() == null) return null;
        if (DecisionNodes.of(nodeType).isEmpty()) {
            return "decisionMode applies only to a Decision Node: " + nodeType;
        }
        if (mode != null && !NodeOverride.DECISION_MODES.contains(mode)) {
            return "decisionMode must be one of " + NodeOverride.DECISION_MODES + ": " + mode;
        }
        if (NodeOverride.DECISION_MODE_HEAD.equals(mode) && o.getDecisionHeadId() == null) {
            return "decisionMode HEAD needs decisionHeadId";
        }
        return null;
    }

    /**
     * 판정 방식이 쓰지 않는 값을 지운다 — head id 는 Decision Head 일 때만, Threshold 는 Decision Head·Provider Decision 일 때만
     * 남는다. {@link #decisionRefusal} 이 통과시킨 뒤에 부른다.
     */
    public static void dropUnusedDecisionValues(NodeOverride o) {
        // 방식을 바꾼 화면은 숨긴 head 칸의 옛 id 를 그대로 보낸다. 남겨 두면 head 삭제는 이 Version 을 세지 않아(방식이 Decision Head
        // 가 아니다) 그 head 가 지워지고, 그 뒤 이 node 의 저장은 프롬프트만 고쳐도 없는 head 를 가리킨다고 거절된다.
        boolean head = NodeOverride.DECISION_MODE_HEAD.equals(o.getDecisionMode());
        if (!head) o.setDecisionHeadId(null);
        if (!head && !NodeOverride.DECISION_MODE_PROVIDER.equals(o.getDecisionMode())) o.setDecisionThreshold(null);
    }

    /**
     * Linking node 의 Threshold 가 가리킨 head 의 Training Run 이 잰 점이 아니면 그 사유, 아니면 null. 빈 칸은 그 run 의 기본이라
     * 통과하고, {@code stored} 에 이미 같은 head·같은 Threshold 로 저장돼 있으면 통과한다 — 거절하면 그 node 의 무관한 수정까지 막힌다.
     *
     * @param measured {@code o} 가 가리킨 head 의 Training Run 이 잰 Threshold — head 가 없거나 잰 것이 없으면 빈 목록
     * @param stored   지금 저장된 설정 — 없으면 null
     */
    public static String unmeasuredThresholdRefusal(NodeOverride o, NodeOverride stored, List<Double> measured) {
        // 잰 적 없는 점으로 고르면 그 점의 질문 Coverage·결과 크기를 아무도 모른 채 운영이 그 점에서 고른다
        Double threshold = o.getDecisionThreshold();
        if (threshold == null || measured.contains(threshold)) return null;
        // Provider Decision 은 학습하지 않아 잰 점이 없다 — 범위만 본다(decisionRefusal)
        if (NodeOverride.DECISION_MODE_PROVIDER.equals(o.getDecisionMode())) return null;
        if (stored != null && threshold.equals(stored.getDecisionThreshold())
                && Objects.equals(o.getDecisionHeadId(), stored.getDecisionHeadId())) {
            return null;
        }
        if (o.getDecisionHeadId() == null) {
            return "decisionThreshold needs decisionHeadId — it is one of the Thresholds that head's Training Run measured";
        }
        if (measured.isEmpty()) {
            return "decisionThreshold must be empty: Decision Head " + o.getDecisionHeadId()
                    + " has no Thresholds its Training Run measured: " + threshold;
        }
        return "decisionThreshold must be one of the Thresholds Decision Head " + o.getDecisionHeadId()
                + "'s Training Run measured " + measured + ", or empty for its default: " + threshold;
    }

    /**
     * node 의 Effort Preset 별 생각 수준이 틀렸으면 그 사유, 아니면 null. 모르는 Effort Preset 이름이나 공급자가 받지 않는 effort 가
     * 저장되면 그 Effort Preset 으로 도는 질문이 공급자에서 전부 거절된다.
     */
    public static String presetEffortsRefusal(NodeOverride o) {
        if (o.getPresetEfforts() == null) return null;
        for (Map.Entry<String, String> e : o.getPresetEfforts().entrySet()) {
            if (!EFFORT_PRESETS.contains(e.getKey())) {
                return "presetEfforts key must be one of " + String.join(", ", EFFORT_PRESETS) + ": " + e.getKey();
            }
            if (e.getValue() != null && !EFFORT.contains(e.getValue())) {
                return "presetEfforts." + e.getKey() + " must be one of " + String.join(", ", EFFORT) + ": " + e.getValue();
            }
        }
        return null;
    }

    private NodeOverrideChoices() {}
}
