package com.daquv.quvi.service.mcp.server;

import java.util.Map;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 화면만 부르는 데이터 표면의 도구 하나 — quring 의 화면이 보는 사람으로 부르고 모델에는 내지 않는다.
 *
 * <p>계약: 사람은 인자가 아니라 {@code userId} 로만 받는다(인자 스키마에 사람·권한을 두지 않는다). 거절은 {@code BusinessException}
 * 처럼 사람이 읽도록 쓴 예외로 던진다 — {@link McpScreenToolService} 가 결과 문장과 Audit Log 줄로 바꾼다.
 *
 * <p>쓰는 도구({@link #writes})는 {@link #call} 이 첫 호출에서 돌지 않는다 — 서비스가 {@link #question} 의 글로 사람에게
 * elicitation 으로 묻고, 사람이 승인한 같은 호출의 재시도에서만 {@link #call} 이 돈다(MSF-C8). 화면의 클릭은 그 승인이 아니다.
 */
public interface McpScreenTool {

    /** {@code tools/list} 의 {@code _meta} 에서 {@link #role} 을 싣는 키 — MCP 표준에 자리가 없어 이 서버의 이름 공간으로 온다. */
    String META_ROLE = "com.daquv.quvi/role";

    /** 정책 이름이자 {@code tools/call} 이름 — 대소문자까지 그대로 맞춘다. */
    String name();

    /** {@code tools/list} 의 설명 — 화면이 아닌 쪽(client)이 이 도구가 무엇인지 알아보는 글이다. */
    String description();

    /**
     * 이 도구가 quring 의 화면 흐름에서 맡는 자리 — 이름이 아니라 이 값으로 도구를 찾는 client 가 있다. 맡은 자리가 없으면 null.
     * 값은 한번 내놓으면 client 가 읽으니 바꾸지 않는다.
     */
    default String role() {
        return null;
    }

    /**
     * 이 도구의 결과를 그리는 MCP Apps 화면의 주소({@code _meta.ui.resourceUri}) — {@link McpUiResources} 에 있어야 한다. 화면이 없으면 null.
     */
    default String uiResourceUri() {
        return null;
    }

    /**
     * 모델이 읽을 이 결과의 요약 — 있으면 {@code content} 는 이 요약이고 결과 전체는 {@code structuredContent} 로 화면에만 간다. 행처럼 화면이
     * 그리는 데이터가 모델에게 가지 않게 하는 자리다. 없으면 null — 결과 전체가 {@code content} 다.
     *
     * @param data 성공 봉투의 {@code data}
     */
    default JsonNode summary(JsonNode data) {
        return null;
    }

    /** {@code properties} 에 없는 인자는 {@link McpScreenToolService} 가 돌기 전에 거절한다. */
    ObjectNode inputSchema();

    /** {@code tools/list} 가 이 사람에게 내는 인자 — 그 사람의 Universe 설정에 따라 더 받는 인자가 있는 도구만 달리 낸다. */
    default ObjectNode inputSchema(String userId) {
        return inputSchema();
    }

    /** @return 성공 봉투의 {@code data} */
    JsonNode call(String userId, Map<String, Object> arguments);

    /**
     * 이 사람에게 이 도구의 화면이 서는가 — 거짓이면 목록에서 빠지고 호출은 거절된다. 요청 thread 에서 부른다(신원·역할을
     * {@code AuthContext} 에서 읽어도 된다).
     */
    default boolean openTo(String userId) {
        return true;
    }

    /** 무엇을 쓰는 도구인가 — 참이면 {@link #question} 을 함께 둔다. 이름이 {@link McpScreenToolCatalog#writes} 에 있어야 한다. */
    default boolean writes() {
        return false;
    }

    /**
     * 쓰기 전에 사람에게 보일 물음 — 그 사람의 화면 언어로, 쓸 대상과 값을 적는다. 아무것도 쓰지 않는다. 그 호출이 승인돼도
     * {@link #call} 이 거절할 것(남의 것·없는 것)은 여기서 같은 거절로 먼저 던진다 — 답해도 쓰이지 않을 물음을 사람에게 내지 않는다.
     */
    default McpCard question(String userId, Map<String, Object> arguments, McpPersonDecision.Words words) {
        throw new UnsupportedOperationException(name() + " does not write");
    }
}
