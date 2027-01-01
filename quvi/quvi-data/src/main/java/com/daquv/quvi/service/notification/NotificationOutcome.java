package com.daquv.quvi.service.notification;

import java.time.Instant;
import java.util.Map;

/**
 * {@link NotificationGate#send} 한 번의 결과 — 받는 곳 하나에 대한 것이다.
 *
 * @param reason       보내지 않은 까닭. 보냈으면 null
 * @param detail       부른 쪽이 읽는 덧말(어느 조건인지·어느 통로가 보내지 못했는지). 값·행과 통로가 낸 오류 문구(내부 host·주소가
 *                     실린다)는 싣지 않는다. null 허용
 * @param rows         실은 근거 행 수. 보내지 않았으면 0
 * @param lastSentAt   {@link Reason#DUPLICATE} 일 때 같은 근거를 보낸 시각. 아니면 null
 * @param heldReported 보냈으면 이번 알림이 보고한 보류 건수, 보류했으면 이번 것까지 센 보류 건수(사유 → 건수). 없으면 빈 map
 */
public record NotificationOutcome(Status status, Reason reason, String detail, String recipient, int rows,
                                  boolean truncated, Instant lastSentAt, Map<Reason, Integer> heldReported) {

    public enum Status { SENT, HELD, REFUSED }

    /**
     * 보내지 않은 까닭. {@link #held} 인 것은 보류 건수로 세고 다음에 나가는 알림이 보고한다 — 거절은 세지 않는다(설정이나
     * 인자가 틀린 것이라 반복해도 같은 답이다).
     */
    public enum Reason {
        UNKNOWN_RECIPIENT(false, "unknownRecipient"),
        CALLER_OUTSIDE_UNIVERSE(false, "callerOutsideUniverse"),
        NO_EVIDENCE(false, "noEvidence"),
        CHANNEL_NOT_READY(false, "channelNotReady"),
        ADDRESS_NOT_ALLOWED(false, "addressNotAllowed"),
        DELIVERY_FAILED(false, "deliveryFailed"),
        CONDITION_AWAITING_APPROVAL(true, "conditionAwaitingApproval"),
        CONDITION_NOT_MET(true, "conditionNotMet"),
        CONDITION_CHECK_FAILED(true, "conditionCheckFailed"),
        DUPLICATE(true, "duplicate"),
        DAILY_CAP(true, "dailyCap");

        private final boolean held;
        private final String code;

        Reason(boolean held, String code) {
            this.held = held;
            this.code = code;
        }

        public boolean held() {
            return held;
        }

        /** 도구 응답·최근 알림에 싣는 이름. */
        public String code() {
            return code;
        }
    }

    static NotificationOutcome refused(String recipient, Reason reason, String detail) {
        return new NotificationOutcome(Status.REFUSED, reason, detail, recipient, 0, false, null, Map.of());
    }

    static NotificationOutcome held(String recipient, Reason reason, String detail, Instant lastSentAt,
                                    Map<Reason, Integer> heldCounts) {
        return new NotificationOutcome(Status.HELD, reason, detail, recipient, 0, false, lastSentAt, heldCounts);
    }
}
