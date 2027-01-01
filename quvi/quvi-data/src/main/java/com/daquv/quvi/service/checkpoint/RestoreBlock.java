package com.daquv.quvi.service.checkpoint;

/**
 * 그 건의 모습으로 되돌릴 수 없는 까닭. {@link #key()} 는 화면에 그대로 나가 화면의 {@code why.<key>} 문구를 고른다.
 */
public enum RestoreBlock {
    KIND("kind", "이 종류는 되돌리지 않습니다 — 그 화면에서 다시 고칩니다."),
    DELETED_ENTRY("deletedEntry", "지운 기록은 되돌릴 모습이 없습니다."),
    LATEST_UNREADABLE("latestUnreadable", "이 항목의 마지막 기록을 읽지 못해 지금 모습을 알 수 없습니다 — 그 화면에서 고칩니다."),
    ITEM_DELETED("itemDeleted", "지운 자원은 되살리지 않습니다."),
    CURRENT("current", "이미 지금 모습입니다."),
    SECRET_ONLY("secretOnly", "비밀값만 바뀐 기록입니다 — 비밀값은 되돌리지 않습니다."),
    RETYPE_PASSWORD("retypePassword", "접속 대상이 지금과 달라 비밀번호를 다시 입력해야 합니다 — DB Source 화면에서 고칩니다.");

    private final String key;
    private final String message;

    RestoreBlock(String key, String message) {
        this.key = key;
        this.message = message;
    }

    public String key() {
        return key;
    }

    public String message() {
        return message;
    }
}
