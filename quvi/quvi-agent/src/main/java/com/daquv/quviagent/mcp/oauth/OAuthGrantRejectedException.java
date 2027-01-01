package com.daquv.quviagent.mcp.oauth;

import com.daquv.quviagent.mcp.McpClientException;

/**
 * 인가 서버가 이 사람의 grant 를 거절했다 — 다시 해도 살아나지 않는다. 일시 장애(5xx·429·408·연결 실패)와 가르려고만 있다: 부르는
 * 쪽은 이 타입을 보고서만 저장한 grant 를 지운다.
 *
 * <p>함정: 표준 OAuth 오류 본문({@code error=invalid_grant})을 주지 않는 인가 서버가 있다 — 본문이 없으면 HTTP status 로 가른다.
 */
class OAuthGrantRejectedException extends McpClientException {

    private final int statusCode;
    private final String error;

    // 글에 응답 본문을 싣지 않는다 — 보낸 refresh token 을 되풀어 적는 인가 서버가 있다. 본문은 cause 에만 있다.
    OAuthGrantRejectedException(String message, int statusCode, String error, Throwable cause) {
        super(message, cause);
        this.statusCode = statusCode;
        this.error = error;
    }

    int statusCode() {
        return statusCode;
    }

    /** 본문의 표준 {@code error} — 표준 본문이 아니면 null. */
    String error() {
        return error;
    }
}
