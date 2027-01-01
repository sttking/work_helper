package com.daquv.quviagent.pccall;

/**
 * 앱이 대화에 넣는 알림 — 대화를 만든 사람의 다음 말로 들어가 그 사람의 턴을 열거나 도는 턴에 합류한다. 여러 사람의 대화에서도 에이전트를 부르지
 * 않아도 된다(RD-I12). 사람이 친 말이 아니라는 것은 글의 머리({@link OutcomeNotices#MARK})가 말한다.
 *
 * <p>계약: 부르는 스레드에 트랜잭션이 묶여 있으면 안 된다. 턴을 열지 못하면 던진다 — 부른 쪽이 다시 알린다.
 */
public interface AppNotices {

    void tell(String sessionId, String ownerId, String text);

    AppNotices NONE = (sessionId, ownerId, text) -> {
    };
}
