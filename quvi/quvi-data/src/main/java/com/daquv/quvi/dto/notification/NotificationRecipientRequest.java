package com.daquv.quvi.dto.notification;

import java.util.List;

/**
 * 받는 곳 하나의 저장 — 조건은 여기 싣지 않는다(승인 요청이 따로 있다).
 *
 * @param channel      {@code mail} 이면 {@code addresses}, {@code webhook} 이면 {@code webhookAlias} 를 쓴다
 * @param ccAddresses  메일 참조(Cc). null 이면 없다. Webhook 이면 쓰지 않는다
 * @param bccAddresses 메일 숨은 참조(Bcc). null 이면 없다. Webhook 이면 쓰지 않는다
 * @param files        agent 가 만든 파일의 링크를 받는가 — null 이면 받지 않는다. 메일 통로만 싣는다
 */
public record NotificationRecipientRequest(String name, String description, String channel, List<String> addresses,
                                           List<String> ccAddresses, List<String> bccAddresses, String webhookAlias,
                                           Boolean files) {

    public NotificationRecipientRequest(String name, String description, String channel, List<String> addresses,
                                        String webhookAlias, Boolean files) {
        this(name, description, channel, addresses, null, null, webhookAlias, files);
    }

    public NotificationRecipientRequest(String name, String description, String channel, List<String> addresses,
                                        String webhookAlias) {
        this(name, description, channel, addresses, webhookAlias, null);
    }
}
