package com.daquv.quvi.dto.notification;

import java.util.List;

/**
 * 메일 통로의 SMTP 설정. 비밀번호가 비어 있으면 지금 쓰는 비밀번호를 그대로 둔다. allowedDomains 가 null 이면 지금 값을 그대로
 * 두고, 빈 목록이면 제한을 푼다.
 */
public record NotificationMailRequest(Boolean enabled, String host, Integer port, String username, String password,
                                      Boolean starttls, String from, List<String> allowedDomains) {

    @Override
    public String toString() {
        return "NotificationMailRequest[host=" + host + ", port=" + port + ", username=" + username + "]";
    }
}
