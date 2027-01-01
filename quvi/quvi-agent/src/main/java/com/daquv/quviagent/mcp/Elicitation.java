package com.daquv.quviagent.mcp;

import java.util.Map;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * 서버가 사람에게 묻는 것 하나.
 *
 * <p>계약: {@code mode} 가 {@code url} 인 물음의 링크는 담지 않는다 — 모르는 주소를 사람에게 열라고 하지 않는다. 데이터 서버의 비밀 카드
 * 링크만 {@code secretCard} 로 그 카드의 표를 든다: 페이지는 그 주소가 아니라 quring 자신의 것이 그린다. 표는 서버가 서명했고 그 사람으로
 * 로그인해야 열리며, 비밀은 실려 있지 않다.
 *
 * @param mode            {@code form} · {@code url} · 그 밖은 {@code other}
 * @param message         사람에게 보일 글. 서버가 쓴 것이다
 * @param requestedSchema form 이면 서버가 낸 입력 틀(JSON Schema). 아니면 빈 맵
 * @param secretCard      비밀 카드 링크의 표와 그 카드를 낸 서버. 그런 링크가 아니면 null
 * @param screen          form 과 함께 사람에게 보일 MCP Apps 화면({@code _meta.ui.resourceUri})의 {@code ui://} 주소. 없으면 null
 * @param besideScreen    그 화면이 서 있는 동안 {@code message} 대신 보일 글 — 나머지는 화면이 말한다고 서버가 밝힌 것이다. 없으면 null
 * @param card            {@code message} 를 표로 그릴 수 있게 나눈 것({@code _meta}) — 서버가 쓴 그대로다. 없으면 null
 */
public record Elicitation(String mode, String message, Map<String, Object> requestedSchema,
                          SecretCardLink.Card secretCard, String screen, String besideScreen, JsonNode card) {

    /** 물음의 {@code _meta} 에서, 표를 그릴 수 있는 클라이언트가 {@code message} 대신 그릴 카드의 자리. */
    public static final String META_CARD = "com.daquv.quring/card";

    /** 호출의 {@code _meta} 에서, 카드가 설 화면의 언어. */
    public static final String META_UI_LANGUAGE = "com.daquv.quring/ui-language";

    public static final String FORM = "form";
    public static final String URL = "url";
    public static final String OTHER = "other";

    public Elicitation {
        message = message == null ? "" : message;
        requestedSchema = requestedSchema == null ? Map.of() : requestedSchema;
    }

    public Elicitation(String mode, String message, Map<String, Object> requestedSchema) {
        this(mode, message, requestedSchema, null, null, null, null);
    }
}
