package com.daquv.quvi.dto.notification;

import java.time.Instant;
import java.util.List;

/**
 * 메일 통로의 SMTP 설정 — 배포 전체 한 벌. 비밀번호는 싣지 않고 어디서 온 것인지만 싣는다.
 *
 * @param source       {@code screen}(화면에서 저장한 값) 또는 {@code env}(저장한 적 없어 env 로 선 값)
 * @param passwordFrom {@code screen}·{@code env}, 비밀번호가 없으면 null
 * @param editable     지금 보는 사람이 고칠 수 있는가 — System Admin 만
 * @param allowedDomains 메일 받는 곳 주소가 들어야 하는 도메인. 비면 제한 없음
 * @param allowedDomainsUnreadable 저장된 허용 도메인을 읽지 못했다 — allowedDomains 의 빈 목록은 "제한 없음"이 아니다
 */
public record NotificationMailView(String source, boolean enabled, String host, int port, String username,
                                   String passwordFrom, boolean starttls, String from, String updatedBy,
                                   Instant updatedAt, boolean editable, List<String> allowedDomains,
                                   boolean allowedDomainsUnreadable) {
}
