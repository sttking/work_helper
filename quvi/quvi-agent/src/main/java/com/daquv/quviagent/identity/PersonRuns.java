package com.daquv.quviagent.identity;

/**
 * 한 사람의 일(턴·화면의 읽기·사람 없이 도는 실행)을 그 사람의 이름으로 시작해도 되는가 — quring 의 발급자가 채운다. 일이 부르는
 * 서버의 토큰은 여기서 나오지 않는다({@link PersonMcpTokens}).
 *
 * <p>계약: {@link #startRun} 은 일마다 그 사람의 지금 계정을 다시 보고, 쓸 수 없는 계정이면 거짓이며 그 거절을 남긴다 — 그때 일은
 * 시작하지 않는다.
 */
public interface PersonRuns {

    boolean startRun(String userId);

    /** 대화에 매인 일의 시작 — 그 사람이 그 대화의 Universe 에 더는 닿지 않아도 거짓이다. */
    default boolean startRun(String userId, SessionUniverse universe) {
        return startRun(userId);
    }

    /** 대화에 더할 수 있는 사람인가 — 쓸 수 있는 계정이 있는가. */
    boolean isUsable(String userId);
}
