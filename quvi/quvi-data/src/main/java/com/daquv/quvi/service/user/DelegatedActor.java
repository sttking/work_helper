package com.daquv.quvi.service.user;

import com.daquv.quvi.config.security.QuviUserDetails;

/**
 * 앞단이 인증한 신원(API key + 헤더)이 대는 행위자가 설 수 있는지의 판정 — {@link UserRoleService#actorFor}.
 *
 * <p>{@code details} 는 {@link Kind#LIVE}·{@link Kind#VIRTUAL} 일 때만 있고, 거절이면 {@code null} 이다.
 */
public record DelegatedActor(Kind kind, QuviUserDetails details) {

    public enum Kind {
        /** 저장소에 있고 지금 들어올 수 있는 계정. */
        LIVE,
        /** 저장소에 없는 id 를 기본 Universe 의 역할 없는 비영속 사용자로 세운다. */
        VIRTUAL,
        /** 행은 있으나 만료·회수됐다. */
        STOPPED,
        /** 지워진 id. */
        DELETED_ID,
        /** 행이 없고 기본 Universe 도 없어 설 자리가 없다. */
        NOT_REGISTERED
    }

    static DelegatedActor stands(Kind kind, QuviUserDetails details) {
        return new DelegatedActor(kind, details);
    }

    public static DelegatedActor refused(Kind kind) {
        return new DelegatedActor(kind, null);
    }

    public boolean stands() {
        return details != null;
    }

    /** 거절 로그에 쓰는 사유. */
    public String refusalReason() {
        return switch (kind) {
            case STOPPED -> "만료·회수된 계정";
            case DELETED_ID -> "삭제된 사용자 ID";
            default -> "사용자 없음";
        };
    }
}
