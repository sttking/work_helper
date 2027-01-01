package com.daquv.quviagent.adapter;

/** 말이 오케스트레이터에 닿기 전에 실패했다 — 턴은 서지 않았으니 같은 말을 다시 보내도 두 번 돌지 않는다. 까닭은 {@link #getCause()} 다. */
public final class TurnNotStarted extends RuntimeException {

    public TurnNotStarted(RuntimeException cause) {
        super(cause.getMessage(), cause);
    }

    public static TurnNotStarted of(RuntimeException e) {
        return e instanceof TurnNotStarted already ? already : new TurnNotStarted(e);
    }
}
