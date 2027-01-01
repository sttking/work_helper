package com.daquv.quvi.service.notification;

import java.util.List;

/**
 * 메일 통로가 한 번 보낼 때 쓰는 SMTP 설정 한 벌.
 *
 * @param allowedDomains 받는 곳 주소가 들어야 하는 도메인(소문자·punycode). 비면 제한 없음
 */
public record NotificationMailRelay(boolean enabled, String host, int port, String username, String password,
                                    boolean starttls, String from, List<String> allowedDomains) {

    public NotificationMailRelay {
        allowedDomains = allowedDomains == null ? List.of() : List.copyOf(allowedDomains);
    }

    public NotificationMailRelay(boolean enabled, String host, int port, String username, String password,
                                 boolean starttls, String from) {
        this(enabled, host, port, username, password, starttls, from, List.of());
    }

    // 로그·예외 메시지에 record 기본 toString 이 비밀번호를 싣지 않게.
    @Override
    public String toString() {
        return "NotificationMailRelay[enabled=" + enabled + ", host=" + host + ", port=" + port
                + ", username=" + username + ", starttls=" + starttls + ", from=" + from
                + ", allowedDomains=" + allowedDomains + "]";
    }
}
