package com.daquv.quvi.dto.notification;

/** @param error 보내지 못한 까닭 — 릴레이가 돌려준 말 그대로. 보냈으면 null */
public record NotificationMailTestResult(boolean sent, String error) {
}
