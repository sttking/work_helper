package com.daquv.quvi.service.mcp.webhook;

/**
 * Webhook POST 한 번의 결과.
 *
 * @param status    받은 HTTP 상태. 응답을 받기 전에 끝났으면(보낼 Webhook 이 없다·연결 실패·시간 초과) null
 * @param latencyMs 보내기 시작부터 응답까지. 보내지 않았으면 0
 * @param responseHead 응답 본문의 앞 {@link WebhookSender#RESPONSE_HEAD_CHARS}자. 사람이 보는 진단 값이다
 * @param error     2xx 가 아니거나 보내지 못한 까닭. 성공이면 null
 */
public record WebhookSendResult(boolean ok, Integer status, long latencyMs, String responseHead, String error) {

    static WebhookSendResult notSent(String error) {
        return new WebhookSendResult(false, null, 0, null, error);
    }
}
