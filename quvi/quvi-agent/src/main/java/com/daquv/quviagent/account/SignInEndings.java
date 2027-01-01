package com.daquv.quviagent.account;

/** 로그인에 매어 둔 것을 함께 거두는 쪽. 쉬다 끝난({@code timeout}) 로그인은 알리지 않는다 — 사람이 끝낸 것이 아니다. */
public interface SignInEndings {

    void ended(String loginSessionId);

    /** 그 사람의 모든 로그인이 끝났다(비밀번호 변경). */
    void allEnded(String userId);
}
