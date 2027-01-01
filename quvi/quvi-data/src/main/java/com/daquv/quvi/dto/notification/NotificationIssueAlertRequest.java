package com.daquv.quvi.dto.notification;

import java.util.List;

/** 받는 곳이 받을 Issue 종류. 비어 있으면 Issue 알림을 끈다. */
public record NotificationIssueAlertRequest(List<String> kinds) {
}
