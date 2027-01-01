package com.daquv.quvi.agent.common;

import com.daquv.quvi.config.QuviSettingDefaults;
import com.daquv.quvi.service.agent.NodeOverride;

/**
 * agent 루프가 헛돌거나 tool 대신 글로 끝나는 것을 다루는 node 별 선택지 — node override 에서 해석한 값. 상한에서의 마지막 답만 기본 켬이고 나머지는
 * 기본 끔이라 켜는 모델만 켠다.
 *
 * <p>경고(1·2)는 tool 결과에 글을 이을 뿐 막거나 멈추지 않는다 — 멈추는 것은 상한(최대 반복 횟수·같은 호출 반복 상한)뿐이다.
 * 마지막 답 강제(3·4)는 다음 LLM 호출을 tool 없이 하게 해 모델이 가진 것으로 답하게 한다. 횟수 칸은 0 이거나 2 미만이면 끈 것이다.
 *
 * @param noProgressWarnAfter 같은 tool 이 인자와 상관없이 같은 꼴의 결과를 잇달아 이만큼 돌려주면 경고한다
 * @param sameToolWarnAfter 한 loop 진입에서 같은 tool 을 이만큼 부를 때마다 경고한다 — 결과가 매번 달라도 센다
 * @param finalOnLimit 같은 호출 반복 상한이나 반복 상한에 닿았을 때 끝내기 전에 마지막 답을 한 번 강제한다
 * @param finalAfterDataResponse {@code MakeDataResponse} 가 성공하면 다음 호출에서 마지막 답을 강제한다
 * @param textToolCallGuard tool 호출 없이 끝난 응답이 호출을 글로 쓴 꼴이면 최종 답으로 확정하지 않고 다시 받는다
 * @param lengthRetryNudge 길이 한도로 끊긴 응답을 다시 받을 때 같은 요청이 아니라 짧게 답하라는 말을 더한다
 * @param toolCallRequired 마지막 답 강제가 아닌 모든 호출을 {@code tool_choice: required} 로 보낸다
 * @param executeSqlFromText tool 호출 없이 SELECT 문을 글로 쓰고 끝난 응답의 그 문장을 {@code ExecuteSql} 의 같은 길로 실행한다
 */
public record LoopGuard(int noProgressWarnAfter, int sameToolWarnAfter, boolean finalOnLimit,
                        boolean finalAfterDataResponse, boolean textToolCallGuard, boolean lengthRetryNudge,
                        boolean toolCallRequired, boolean executeSqlFromText) {

    /** 모든 선택지를 끈 값 — 제품 기본값이 아니다(상한에서의 마지막 답이 기본 켬). 기본값은 {@code of(null)}. */
    public static final LoopGuard OFF = new LoopGuard(0, 0, false, false, false, false, false, false);

    public LoopGuard {
        noProgressWarnAfter = noProgressWarnAfter >= 2 ? noProgressWarnAfter : 0;
        sameToolWarnAfter = sameToolWarnAfter >= 2 ? sameToolWarnAfter : 0;
    }

    /** @param o null 이면 모든 칸이 빈 것으로 읽는다 — 빈 칸은 제품 기본값이다. */
    public static LoopGuard of(NodeOverride o) {
        if (o == null) {
            o = new NodeOverride();
        }
        // 빈 칸은 화면(NodeOverrideChoices)이 그리는 것과 같은 상수로 푼다 — 여기서 따로 정하면 상수를 바꿀 때 화면만 바뀐다.
        return new LoopGuard(
                orDefault(o.getNoProgressWarnAfter(), QuviSettingDefaults.AGENT_NO_PROGRESS_WARN_AFTER),
                orDefault(o.getSameToolWarnAfter(), QuviSettingDefaults.AGENT_SAME_TOOL_WARN_AFTER),
                orDefault(o.getFinalOnLimit(), QuviSettingDefaults.AGENT_FINAL_ON_LIMIT),
                orDefault(o.getFinalAfterDataResponse(), QuviSettingDefaults.AGENT_FINAL_AFTER_DATA_RESPONSE),
                orDefault(o.getTextToolCallGuard(), QuviSettingDefaults.AGENT_TEXT_TOOL_CALL_GUARD),
                orDefault(o.getLengthRetryNudge(), QuviSettingDefaults.AGENT_LENGTH_RETRY_NUDGE),
                orDefault(o.getToolCallRequired(), QuviSettingDefaults.AGENT_TOOL_CALL_REQUIRED),
                orDefault(o.getExecuteSqlFromText(), QuviSettingDefaults.AGENT_EXECUTE_SQL_FROM_TEXT));
    }

    private static <T> T orDefault(T value, T fallback) {
        return value != null ? value : fallback;
    }
}
