package com.daquv.quvi.agent.tool.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * ReadQuFeed area notificationRecipients view recent 의 filters — Notifications 화면의 최근 알림 탭과 같은 거르기.
 *
 * @param skip 앞에서 건너뛸 시도 수 — ReadQuFeed 의 offset 은 잘린 본문을 이어 읽는 글자 자리라 이름을 가른다
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record RecentNotificationsArgs(String outcome, Integer limit, Integer skip) {}
