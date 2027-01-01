package com.daquv.quviagent.settings;

import java.util.List;

/**
 * quring 에 화면이 있는 대화 화면의 자리 — quvi-data 의 {@code ChatSurface} 가운데 셋을 받는다(나머지는 quring 에 화면이 없다).
 * {@code key} 는 quvi-data 가 Universe 마다 적던 하한선 JSON 의 키와 같다.
 *
 * <p>계약: {@code requires} 의 자리가 닫힌 사람에게는 이 자리도 닫힌다 — 부모 없이는 뜻이 없는 자리다.
 */
public enum ChatSurface {

    SQL_EDITOR("sqlEditor", ChatUiFloor.UNIVERSE_ADMIN, null),
    SQL_STEPS("sqlSteps", ChatUiFloor.UNIVERSE_ADMIN, "sqlEditor"),
    RESULT_EXPORT("resultExport", ChatUiFloor.UNIVERSE_ADMIN, null),
    IMAGE_ATTACHMENT("imageAttachment", ChatUiFloor.EVERYONE, null);

    private final String key;
    private final ChatUiFloor defaultFloor;
    private final String requires;

    ChatSurface(String key, ChatUiFloor defaultFloor, String requires) {
        this.key = key;
        this.defaultFloor = defaultFloor;
        this.requires = requires;
    }

    public String key() {
        return key;
    }

    /** 운영자가 고르지 않은 Universe 의 하한선 — quvi-data 의 기본값, 곧 지금 화면이다. */
    public ChatUiFloor defaultFloor() {
        return defaultFloor;
    }

    /** 이 자리가 얹힌 자리의 키. 없으면 null. */
    public String requires() {
        return requires;
    }

    public static ChatSurface byKey(String key) {
        if (key == null) {
            return null;
        }
        for (ChatSurface surface : values()) {
            if (surface.key.equals(key.strip())) {
                return surface;
            }
        }
        return null;
    }

    public static List<String> keys() {
        return List.of(values()).stream().map(ChatSurface::key).toList();
    }
}
