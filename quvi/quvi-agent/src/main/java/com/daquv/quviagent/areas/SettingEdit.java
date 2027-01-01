package com.daquv.quviagent.areas;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import com.daquv.quviagent.relay.CardValue;
import com.daquv.quviagent.relay.ToolGate;

/**
 * 모델이 올린 편집 한 건 — 어느 쓰기인가({@code op})·대상({@code id})·칸의 값.
 *
 * <p>{@code sessionId} 는 편집을 올린 대화 — 대화 밖이면 null 이다. {@code gate} 는 편집을 올린 사람의 도구 문 — 한 확인으로 다른 서버의 것까지
 * 바꾸는 영역이 쓴다. 없으면 null 이다.
 *
 * <p>계약: 비밀 칸의 값은 {@link #SECRET_MARKER} 표지로만 온다. 값 자체는 이 객체에 없다. {@code readOn} 은 사람이 치지 않고 원격 서버의 명령이
 * 암호화해 낸 비밀 칸과 그 서버의 이름이다.
 */
public record SettingEdit(String op, String id, Map<String, Object> values, AreaFiles files, String sessionId,
                          ToolGate gate, Map<String, String> readOn) {

    public SettingEdit(String op, String id, Map<String, Object> values, AreaFiles files, String sessionId, ToolGate gate) {
        this(op, id, values, files, sessionId, gate, Map.of());
    }

    public SettingEdit(String op, String id, Map<String, Object> values, AreaFiles files, String sessionId) {
        this(op, id, values, files, sessionId, null);
    }

    public SettingEdit(String op, String id, Map<String, Object> values, AreaFiles files) {
        this(op, id, values, files, null);
    }

    public SettingEdit(String op, String id, Map<String, Object> values) {
        this(op, id, values, null);
    }

    /** 쓸 수 있는 쓰기 종류 전부 — 영역은 이 가운데 자기 것만 {@link SettingArea#ops()} 로 선언한다. */
    public static final Set<String> OPS = Set.of("set", "add", "update", "delete", "enable", "disable", "run", "test",
            "revoke", "restore", "reset", "approve", "reject", "cancel");

    public static final Map<String, Object> SECRET_MARKER = Map.of("secret", true);

    /** 그림 칸의 값을 사람이 카드에서 고르게 한다. */
    public static final Map<String, Object> UPLOAD_MARKER = Map.of("upload", true);

    private static final Pattern SEALED_ID = Pattern.compile("[0-9a-f]{20}");

    public SettingEdit {
        values = values == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(values));
        readOn = readOn == null ? Map.of() : Map.copyOf(readOn);
    }

    public static boolean isSecretMarker(Object value) {
        return value instanceof Map<?, ?> m && m.size() == 1 && Boolean.TRUE.equals(m.get("secret"));
    }

    /** {@code {"sealed": "<id>"}} 의 id — 그 모양이 아니면 null. */
    static String sealedId(Object value) {
        return value instanceof Map<?, ?> m && m.size() == 1 && m.get("sealed") instanceof String id
                && SEALED_ID.matcher(id).matches() ? id : null;
    }

    public static boolean isUploadMarker(Object value) {
        return value instanceof Map<?, ?> m && m.size() == 1 && Boolean.TRUE.equals(m.get("upload"));
    }

    /** 카드에 적을, 비밀 칸의 값이 오는 곳 — 값은 싣지 않는다. */
    public CardValue secretFrom(String field) {
        String host = readOn.get(field);
        return host == null ? CardValue.word("typedOnCard") : CardValue.word("readOnServer", "host", host);
    }

    public Object value(String name) {
        return values.get(name);
    }

    public String text(String name) {
        Object v = values.get(name);
        return v == null ? null : String.valueOf(v);
    }
}
