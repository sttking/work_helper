package com.daquv.quvi.service.notification;

import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 알림을 통로에 넘기는 하나의 자리.
 *
 * <p>알림 내용의 가림은 여기서 하지 않는다. 표를 만드는 쪽이 이미 가린 값으로 만든 것을 넘긴다.
 */
@Service
public class NotificationSender {

    private final List<NotificationChannel> channels;

    public NotificationSender(List<NotificationChannel> channels) {
        this.channels = channels;
    }

    /** @throws IllegalArgumentException 없는 통로 */
    public void sendNotification(String channelId, NotificationMessage message) throws Exception {
        channel(channelId).send(message);
    }

    /** 보낼 수 없는 이유 — 없는 통로도 이유로 돌려주고 던지지 않는다. 보낼 수 있으면 {@code null}. */
    public String notReady(String channelId) {
        // Optional.map 으로 쓰면 준비된 통로의 null 이 "없는 통로"로 바뀐다.
        NotificationChannel channel = find(channelId);
        return channel == null ? unknownChannel(channelId) : channel.notReady();
    }

    /** 이 통로가 받지 않는 대상이 있으면 그 이유. 모두 받으면 {@code null}. */
    public String notAllowed(String channelId, List<String> targets) {
        return channel(channelId).notAllowed(targets);
    }

    /** @throws IllegalArgumentException 없는 통로 */
    public int maxRows(String channelId) {
        return channel(channelId).maxRows();
    }

    private NotificationChannel channel(String channelId) {
        NotificationChannel channel = find(channelId);
        if (channel == null) throw new IllegalArgumentException(unknownChannel(channelId));
        return channel;
    }

    private NotificationChannel find(String channelId) {
        return channels.stream().filter(c -> c.id().equals(channelId)).findFirst().orElse(null);
    }

    private static String unknownChannel(String channelId) {
        return "unknown notification channel: " + channelId;
    }
}
