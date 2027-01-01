package com.daquv.quvi.dto.notification;

import com.daquv.quvi.service.notification.MailNotificationChannel;
import com.daquv.quvi.service.notification.NotificationMailStyle;
import com.daquv.quvi.service.notification.NotificationSettings;

import java.util.List;
import java.util.Map;

/**
 * 알림 설정 화면 한 벌 — 이 Universe 의 받는 곳·조건과 보내기 전 조건의 값(배포 기본값이 채운 뒤의 값).
 *
 * @param stored       이 Universe 가 저장한 적이 있는가 — 없으면 배포 기본값과 옛 받는 곳으로 선 것이다
 * @param mailNotReady 메일 통로를 쓸 수 없는 까닭(영어 문장). 쓸 수 있으면 null
 * @param mailNotReadyCode 그 까닭의 코드 — 화면은 이것을 언어별 문장으로 바꾼다. 쓸 수 있으면 null
 * @param mail         메일 통로의 SMTP 설정 — 배포 전체 한 벌이라 Universe 마다 같다
 * @param webhooks     받는 곳으로 고를 수 있는 Webhook — 승인된 정의가 있는 것
 * @param sources      이 Universe 의 DB binding 전부 — 비활성도 싣는다. 이미 있는 조건의 소스 이름을 그리는 데도 쓰여서다.
 *                     새로 고르는 칸은 active 인 것만(과 고치는 조건이 이미 가리키는 것) 싣는다
 * @param me           지금 보는 사람 — 자기가 올린 요청은 승인하지 못한다
 * @param outsideDomains 받는 곳 id → 허용 도메인 밖 주소의 도메인. 그런 메일 받는 곳만 실린다 — 그 받는 곳의 알림은 거절된다
 * @param mailStyle    이 Universe 가 저장한 메일 서식 — 비운 칸은 null. 저장한 적 없으면 칸이 전부 null 이다
 * @param mailStyleDefaults 칸마다의 기본 서식 — 저장한 선언은 이 뒤에 붙는다
 * @param mailStyleProperties 메일 서식에 쓸 수 있는 CSS 속성 — 메일 글의 style 허용 목록과 같다
 */
public record NotificationSettingsView(Long universeId, boolean stored, long duplicateWindowMinutes,
                                       int dailyCapPerRecipient, int maxEvidenceRows, String mailNotReady,
                                       MailNotificationChannel.NotReady mailNotReadyCode, NotificationMailView mail,
                                       List<NotificationSettings.Recipient> recipients,
                                       List<WebhookOption> webhooks, List<SourceOption> sources, String me,
                                       Map<String, List<String>> outsideDomains, NotificationMailStyle mailStyle,
                                       NotificationMailStyle mailStyleDefaults, List<String> mailStyleProperties) {

    public record WebhookOption(String alias, String name, boolean enabled) {
    }

    public record SourceOption(Long universeSourceId, String label, boolean isDefault, boolean active) {
    }
}
