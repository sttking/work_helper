package com.daquv.quviagent.identity;

/**
 * 대화가 선 Universe — 그 대화의 일은 그 사람이 여기 아직 닿을 때만 시작한다. {@code id} 가 null 이면 어느 Universe 에도 서지 않은
 * 대화다.
 */
public record SessionUniverse(Long id) {

    public static final SessionUniverse NONE = new SessionUniverse(null);

    public static SessionUniverse of(Long id) {
        return id == null ? NONE : new SessionUniverse(id);
    }
}
