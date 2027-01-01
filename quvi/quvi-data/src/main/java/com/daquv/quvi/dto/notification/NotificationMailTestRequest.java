package com.daquv.quvi.dto.notification;

import java.util.List;

/**
 * [시험 발송] — 화면에 입력 중인 SMTP 설정과 시험 글을 받을 주소 하나. 허용 도메인은 칸 값이 맞는지만 보고 시험 주소에는 걸지
 * 않는다.
 */
public record NotificationMailTestRequest(Boolean enabled, String host, Integer port, String username, String password,
                                          Boolean starttls, String from, List<String> allowedDomains, String to) {

    public NotificationMailRequest relay() {
        return new NotificationMailRequest(enabled, host, port, username, password, starttls, from, allowedDomains);
    }

    @Override
    public String toString() {
        return "NotificationMailTestRequest[host=" + host + ", port=" + port + ", username=" + username + ", to=" + to + "]";
    }
}
