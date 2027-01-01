package com.daquv.quviagent.adapter;

/** 임대를 돌려주는 까닭. */
public enum LeaseOutcome {
    /** 대화가 자격을 다 쓰고 놓았다. */
    DONE,
    /** 한도·인증으로 이 자격을 더 못 쓴다 — 다음 임대는 다른 것이어야 한다. */
    LIMITED
}
