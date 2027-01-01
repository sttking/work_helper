package com.daquv.quviagent.account;

/** 비밀번호가 바뀌었거나 남이 로그인을 끊은 계정에 매달린 것을 끊는 자리 — 옛 비밀번호를 쥔 사람이 승인한 클라이언트가 남지 않게. */
public interface PasswordChanges {

    /** 그 사람이 스스로 바꿨다. */
    void passwordChanged(String userId);

    /**
     * 그 사람이 아닌 누군가가 끊었다.
     *
     * @param actor 끊은 관리자의 id, 사람이 아니면 그것의 이름({@code scim}) — 감사 줄의 행위자가 된다
     * @param why   감사 줄에 남을 까닭의 짧은 코드. 자유 글이 아니다
     */
    void accessEnded(String userId, String actor, String why);
}
