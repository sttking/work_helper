package com.daquv.quviagent.mcp;

import java.util.Set;

public class McpClientException extends RuntimeException {

    private static final int INVALID_PARAMS = -32602;
    // JSON-RPC 가 요청을 돌리기 전의 거절에 정한 code. -32603 과 서버가 정하는 code 는 돌리다 난 실패일 수 있어 넣지 않는다.
    private static final Set<Integer> REQUEST_REJECTED = Set.of(-32700, -32600, -32601, INVALID_PARAMS);
    private static final Set<Integer> HTTP_REJECTED = Set.of(400, 401, 403);

    /** 서버가 도구 실행 오류({@code isError})로 답한 것 — 연결 실패와 구별한다. */
    private final boolean toolError;
    private final String toolText;
    private int httpStatus;
    private String errorCode;
    private int rpcCode;
    private String rpcMessage;

    public McpClientException(String message) {
        this(message, null, false);
    }

    public McpClientException(String message, Throwable cause) {
        this(message, cause, false);
    }

    public McpClientException(String message, Throwable cause, boolean toolError) {
        this(message, cause, toolError, null);
    }

    /** @param toolText 도구 실행 오류일 때 서버가 낸 글 그대로 */
    public McpClientException(String message, Throwable cause, boolean toolError, String toolText) {
        super(message, cause);
        this.toolError = toolError;
        this.toolText = toolText;
    }

    public boolean isToolError() {
        return toolError;
    }

    /** 서버가 HTTP status 로 거절한 것을 적는다 — 실패를 화면에 분류할 때 글이 아니라 이 값을 본다. */
    public McpClientException withHttpStatus(int status) {
        this.httpStatus = status;
        return this;
    }

    /** 서버가 준 2xx 밖의 HTTP status. 그런 응답이 아니면 0. */
    public int httpStatus() {
        return httpStatus;
    }

    /** 서버가 도구 실행 오류의 {@code structuredContent.errorCode} 로 댄 까닭을 적는다 — 글이 아니라 이 값으로 가른다. */
    public McpClientException withErrorCode(String code) {
        this.errorCode = code;
        return this;
    }

    /** 서버가 도구 실행 오류에 붙인 {@code structuredContent.errorCode}. 없으면 null. */
    public String errorCode() {
        return errorCode;
    }

    /** 서버가 도구 실행 오류로 낸 글. 다른 실패면 null. */
    public String toolText() {
        return toolText;
    }

    /** 서버가 JSON-RPC error 로 답한 것을 적는다 — 도구 실행 오류({@code isError})가 아니라 요청 자체를 거절한 경우다. */
    public McpClientException withRpcError(int code, String message) {
        this.rpcCode = code;
        this.rpcMessage = message;
        return this;
    }

    /** 서버가 낸 JSON-RPC error 의 code. 그런 응답이 아니면 0. */
    public int rpcCode() {
        return rpcCode;
    }

    /** 서버가 낸 JSON-RPC error 의 글. 그런 응답이 아니면 null. */
    public String rpcMessage() {
        return rpcMessage;
    }

    /**
     * 서버가 이 이름의 도구를 모른다고 답했다 — JSON-RPC {@code -32602} 에 {@code Unknown tool: <이름>}. 켜 둘 때만 내놓는 도구가
     * 꺼진 서버도 이렇게 답한다.
     */
    public boolean isUnknownTool() {
        return rpcCode == INVALID_PARAMS && rpcMessage != null && rpcMessage.startsWith("Unknown tool");
    }

    /** 서버가 답했고, 그 답이 요청을 돌리지 않고 거절했다는 뜻이다. 돌았는지 모르는 실패(끊김·시간 초과·서버 안의 오류·읽지 못한 답)면 false. */
    public boolean isRequestRejected() {
        return REQUEST_REJECTED.contains(rpcCode) || HTTP_REJECTED.contains(httpStatus);
    }

    /** {@link #isRequestRejected} 일 때 서버가 낸 글 — 글 없이 거절했으면 빈 글. 그런 거절이 아니면 null. */
    public String rejection() {
        return !isRequestRejected() ? null : rpcMessage == null ? "" : rpcMessage;
    }
}
