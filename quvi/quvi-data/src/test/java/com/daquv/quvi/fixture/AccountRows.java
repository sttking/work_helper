package com.daquv.quvi.fixture;

import com.daquv.quvi.entity.UiProbeMode;
import com.daquv.quvi.entity.User;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;

/** quring 이 쓰는 계정 칸을 채운 행 — quvi-data 에는 이 칸을 쓰는 길이 없어 entity 의 칸에 바로 적는다. */
public final class AccountRows {

    private AccountRows() {
    }

    public static User expireAt(User user, LocalDateTime at) {
        return set(user, "expiresAt", at);
    }

    public static User revokeAt(User user, LocalDateTime at) {
        return set(user, "revokedAt", at);
    }

    public static User uiProbe(User user, UiProbeMode mode) {
        return set(user, "uiProbeAllowed", mode.code());
    }

    /** 운영자가 정한 비밀번호 — 본인이 갈아 끼울 때까지 표시가 서 있다. */
    public static User issuePassword(User user, String hash, LocalDateTime at) {
        changePassword(user, hash, at);
        return set(user, "mustChangePassword", Boolean.TRUE);
    }

    public static User changePassword(User user, String hash, LocalDateTime at) {
        set(user, "userPwd", hash);
        set(user, "mustChangePassword", Boolean.FALSE);
        return set(user, "passwordChangedAt", at);
    }

    /** 지운 계정의 행 — id 만 남고 회수도 함께 선다. */
    public static User tombstone(User user, LocalDateTime at) {
        set(user, "userNm", "-");
        set(user, "userPwd", "");
        set(user, "universeId", null);
        set(user, "expiresAt", null);
        set(user, "revokedAt", at);
        return set(user, "deletedAt", at);
    }

    private static User set(User user, String field, Object value) {
        ReflectionTestUtils.setField(user, field, value);
        return user;
    }
}
