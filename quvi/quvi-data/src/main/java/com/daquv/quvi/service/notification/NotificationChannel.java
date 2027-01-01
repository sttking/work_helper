package com.daquv.quvi.service.notification;

import java.util.List;

/**
 * 알림을 내보내는 통로 하나의 어댑터. 통로마다 형식과 제약이 달라(메일 HTML, 채팅 웹훅, 승인된 템플릿) 표를 자기 형식으로
 * 바꾸는 것까지 어댑터가 진다.
 */
public interface NotificationChannel {

    /** {@link NotificationSender#sendNotification} 이 통로를 고르는 이름. */
    String id();

    /** 보낼 수 없는 이유(꺼짐·빠진 값). 보낼 수 있으면 {@code null}. */
    String notReady();

    /** 이 통로가 받지 않는 대상이 있으면 그 이유. 모두 받으면 {@code null}. */
    default String notAllowed(List<String> targets) {
        return null;
    }

    /**
     * 이 통로가 한 알림에 싣는 근거 행의 상한. 문이 근거 표 최대 행과 함께 걸어, 끊김 안내와 최근 알림의 실은 행 수가 통로로
     * 실제로 나간 행을 말하게 한다 — 통로 안에서 더 자르면 기록이 나간 것보다 많아진다.
     */
    default int maxRows() {
        return Integer.MAX_VALUE;
    }

    /** 받는 곳 전원에게 가거나 아무에게도 안 간다. 실패는 던진다 — 삼키면 보낸 것으로 기록된다. */
    void send(NotificationMessage message) throws Exception;
}
