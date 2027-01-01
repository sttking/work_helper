package com.daquv.quvi.service.mcpevent;

import java.time.Instant;

/**
 * 한 구독 안의 알림 자리 — 그 구독에서 몇 번째 알림까지 받았는가와, 그 구독이 언제 만들어진 것인가. client 에게는 뜻 없는 문자열이다.
 * 구독 id 는 (사람, 조건, 인자, 받는 방식)에서 나와 만료 뒤 다시 만들어도 같으므로, 자리 번호만으로는 앞선 구독의 cursor 를 가리지
 * 못한다 — 만든 시각을 함께 싣는다.
 */
public final class McpEventCursor {

    private static final String PREFIX = "e.";

    private McpEventCursor() {}

    /** @param createdAt 구독을 만든 시각. null 이면 자리만 싣는다 */
    public static String of(Instant createdAt, long seq) {
        return createdAt == null ? PREFIX + seq : PREFIX + seq + "." + lifetimeOf(createdAt);
    }

    /** @param lifetime 구독을 만든 시각의 표지 — 자리만 실린(옛 모양) cursor 면 null */
    public record Position(long seq, String lifetime) {

        /** 이 cursor 가 그 시각에 만든 구독의 것인가. 옛 모양 cursor 는 가릴 수 없어 그렇다고 본다. */
        public boolean isOf(Instant createdAt) {
            return lifetime == null || (createdAt != null && lifetime.equals(lifetimeOf(createdAt)));
        }
    }

    /** @throws IllegalArgumentException 이 서버가 낸 cursor 가 아니면 */
    public static Position parse(String cursor) {
        if (cursor == null || !cursor.startsWith(PREFIX)) {
            throw new IllegalArgumentException("cursor is not one this server issued");
        }
        String body = cursor.substring(PREFIX.length());
        int dot = body.indexOf('.');
        String lifetime = dot < 0 ? null : body.substring(dot + 1);
        try {
            long seq = Long.parseLong(dot < 0 ? body : body.substring(0, dot));
            if (seq < 0) throw new NumberFormatException();
            if (lifetime != null) Long.parseLong(lifetime, Character.MAX_RADIX);
            return new Position(seq, lifetime);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("cursor is not one this server issued");
        }
    }

    private static String lifetimeOf(Instant createdAt) {
        return Long.toString(createdAt.toEpochMilli(), Character.MAX_RADIX);
    }
}
