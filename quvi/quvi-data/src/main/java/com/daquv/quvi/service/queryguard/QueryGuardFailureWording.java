package com.daquv.quvi.service.queryguard;

import com.daquv.quvi.exception.agent.AgentExceptions;

import java.util.Optional;

/**
 * Query Guard 의 Schedule·회차 실패가 화면(step·cycle 의 오류 칸, 단계 실행 응답)에 싣는 문구.
 * 원문이 그대로 나가는 것은 DB 가 문장을 거부한 사유와 사람에게 쓴 거절뿐이고, 그 밖의 원문은 같은 오류 ID 를 단
 * 오류 로그 줄에만 남는다 — 호출자는 {@link #errorId()} 로 ID 를 받아 로그 줄에 싣고 {@link #shown} 에 같은 ID 를 넘긴다.
 */
public final class QueryGuardFailureWording {

    public static final String STEP_FAILED = "단계를 실행하지 못했습니다";
    public static final String DISPATCH_FAILED = "회차를 시작하지 못했습니다";

    private QueryGuardFailureWording() {
    }

    public static String errorId() {
        return Optional.ofNullable(AgentExceptions.currentReferenceId()).orElseGet(AgentExceptions::newReferenceId);
    }

    public static String shown(Throwable e, String incident, String errorId) {
        if (QueryGuardSimilarityProbeService.rejectedByDb(e)) {
            return QueryGuardSimilarityProbeService.rootMessage(e);
        }
        if (AgentExceptions.isWrittenForUser(e)) {
            return AgentExceptions.userMessage(e, null);
        }
        return incident + " (오류 ID: " + errorId + ")";
    }
}
