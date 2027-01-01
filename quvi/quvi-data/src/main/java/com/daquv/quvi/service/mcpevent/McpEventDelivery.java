package com.daquv.quvi.service.mcpevent;

import com.daquv.quvi.dto.mcpevent.McpEventSubscription;

/**
 * 구독 밖으로 알림을 내보내는 통로 하나 — 확인 tick 이 쌓인 알림을 차례로 넘긴다. poll·push 는 client 가 가져가므로 여기
 * 없다. client 가 준 https 주소({@link McpEventClientWebhook})와, 운영자가 고른 Notification 받는 곳
 * ({@link McpEventRecipientDelivery}) 둘이다.
 *
 * <p>계약: 실패는 예외가 아니라 {@link Result} 다. 다시 보낼지는 tick 이 정한다(정해진 횟수와 간격 안에서만).
 */
public interface McpEventDelivery {

    boolean handles(McpEventSubscription subscription);

    /** @param cursor 이 알림까지 받았다고 보아도 되는 자리 — client 가 다시 붙을 때 넘긴다 */
    Result deliver(McpEventSubscription subscription, McpEventSubscription.Occurrence occurrence, String cursor);

    /** 구독이 끝났음을 받는 쪽에 알린다 — 할 수 없으면 아무것도 하지 않는다. 실패해도 구독은 끝난다. */
    default void terminated(McpEventSubscription subscription, int code, String message) {
    }

    /**
     * @param category 화면과 {@code deliveryStatus.lastError} 에 서는 분류 — 성공이면 HTTP 상태 숫자
     * @param retryable false 면 이 알림은 다시 보내지 않는다
     * @param gone 받는 쪽이 이 구독을 더 받지 않겠다고 했다(410) — 구독을 끝낸다
     * @param detail 화면에 분류와 함께 서는 사유. 값·행은 싣지 않는다. null 허용
     */
    record Result(boolean delivered, boolean retryable, boolean gone, String category, String detail) {
        public Result(boolean delivered, boolean retryable, boolean gone, String category) {
            this(delivered, retryable, gone, category, null);
        }

        public static Result ok(int status) {
            return new Result(true, false, false, String.valueOf(status));
        }
    }
}
