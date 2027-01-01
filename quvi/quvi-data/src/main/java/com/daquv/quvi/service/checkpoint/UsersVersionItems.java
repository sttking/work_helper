package com.daquv.quvi.service.checkpoint;

import com.daquv.quvi.entity.User;

import java.util.Map;

/** Users Version 의 계정 항목 — quvi-data 가 계정에서 바꾸는 것은 Universe 배정뿐이다. */
public final class UsersVersionItems {

    private UsersVersionItems() {
    }

    // 항목 키는 쌓인 이력의 키다 — 바꾸면 이미 쌓인 이력과 끊긴다.
    public static VersionItem account(String userId) {
        return VersionItem.of(VersionItemKind.USER_ACCOUNT, "user:" + userId, userId);
    }

    // 비밀번호는 싣지 않는다 — 바뀌었는지만 따로 남는다. 화면 언어·테마처럼 본인이 고르는 값은 계정의 정의가 아니다.
    public static Map<String, Object> accountState(User u) {
        return VersionState.of("userNm", u.getUserNm(), "universeId", u.getUniverseId(),
                "expiresAt", u.getExpiresAt() == null ? null : u.getExpiresAt().toString(),
                "revoked", u.isRevoked(),
                "issueReason", u.getIssueReason());
    }
}
