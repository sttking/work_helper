package com.daquv.quvi.service.mcp.oauth;

import com.daquv.quvi.service.mcp.McpToolClient;

/**
 * AS 가 token 요청을 <b>거절</b>했다(4xx) — 재시도로 복구되지 않는다. 일시 장애(5xx·타임아웃·연결 실패)와
 * 갈라놓기 위해서만 존재한다: 호출자는 이 타입을 보고서만 저장된 grant 를 폐기해도 안전하다.
 *
 * <p><b>함정</b>: 거절 판정을 응답 body 의 {@code error=invalid_grant} 로 하면 안 된다 — 표준 OAuth error
 * body 를 주지 않는 AS 가 실재한다(q-play 는 {@code {"detail": "invalid refresh_token: ..."}}). 판정은
 * HTTP status 로만 한다.
 */
public class OAuthGrantRejectedException extends McpToolClient.McpClientException {

    private final int statusCode;
    private final String error;

    /**
     * {@code message} 에 응답 body 를 싣지 않는다 — 이 메시지는 log 에 그대로 찍히는데, AS 의 error body 가
     * 보낸 refresh_token 을 되풀어 적는 일이 있다. body 는 {@code cause} 에만 남는다.
     */
    public OAuthGrantRejectedException(String message, int statusCode, String error, Throwable cause) {
        super(message, cause);
        this.statusCode = statusCode;
        this.error = error;
    }

    public int statusCode() {
        return statusCode;
    }

    /** body 의 표준 OAuth {@code error} 코드 — 표준 body 가 아니면 null. */
    public String error() {
        return error;
    }
}
