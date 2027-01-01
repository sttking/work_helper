package com.daquv.quvi.service.mcpevent;

import com.daquv.quvi.dto.mcpevent.McpEventCondition;
import com.daquv.quvi.dto.mcpevent.McpEventSubscription;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.atrest.SecretCipher;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — poll 구독이 아무도 읽지 않아 지워졌다가 다시 만들어지면, 앞선 구독에서 받은 cursor 로 읽는 client 는 언제나
 * {@code truncated: true} 를 받는다. 그 client 의 요청이 다시 만들었든, 같은 사람의 다른 client 가 먼저 다시 만들어 자리가 더
 * 나아갔든 같다 — 그 사이의 알림은 돌려줄 수 없다. 다시 만든 구독의 알림은 처음부터 받고, 거기서 받은 cursor 는 이어진다.
 *
 * Rule: MEV-T3
 */
class McpEventLapsedSubscriptionCursorTest {

    private static final long UNIVERSE = 7L;
    private static final String EVENT = "sales.drop";
    private static final Instant T0 = Instant.parse("2026-11-10T00:00:00Z");
    private static final Instant T1 = T0.plusSeconds(25 * 3600);
    private static final Instant T2 = T1.plusSeconds(600);

    private final MemoryStore store = new MemoryStore();

    @Test
    void theReturningClientsRequestThatMakesItAgainIsTruncated() {
        String cursor = poll(T0, null).get("cursor").asText();
        lapse();

        ObjectNode back = poll(T1, cursor);

        assertThat(back.get("truncated").asBoolean()).isTrue();
        assertThat(back.get("events")).isEmpty();
    }

    @Test
    void aCursorOfTheOldShapeIsTruncatedWhenItsRequestMakesItAgain() {
        poll(T0, null);
        lapse();

        assertThat(poll(T1, "e.0").get("truncated").asBoolean()).isTrue();
    }

    @Test
    void aCursorFromBeforeItWasMadeAgainByAnotherClientIsTruncatedAndCatchesUpFromTheStart() {
        String cursor = poll(T0, null).get("cursor").asText();
        lapse();
        poll(T1, null);
        occur(1, 2);

        ObjectNode back = poll(T2, cursor);

        assertThat(back.get("truncated").asBoolean()).isTrue();
        assertThat(back.get("events")).hasSize(2);
        assertThat(back.get("events").get(0).get("eventId").asText()).isEqualTo("ev-1");

        occur(3);
        ObjectNode next = poll(T2.plusSeconds(60), back.get("cursor").asText());
        assertThat(next.get("truncated").asBoolean()).isFalse();
        assertThat(next.get("events")).hasSize(1);
        assertThat(next.get("events").get(0).get("eventId").asText()).isEqualTo("ev-3");
    }

    private ObjectNode poll(Instant now, String cursor) {
        SettingService settings = mock(SettingService.class);
        when(settings.universeIdOf("kim")).thenReturn(UNIVERSE);
        @SuppressWarnings("unchecked")
        ObjectProvider<McpEventClientWebhook> webhooks = mock(ObjectProvider.class);
        McpEventSubscriptions subscriptions = new McpEventSubscriptions(store, settings, mock(McpEventStreams.class),
                webhooks, mock(SecretCipher.class), Clock.fixed(now, ZoneOffset.UTC));
        return subscriptions.poll("kim", EVENT, null, cursor, null, Map.of());
    }

    private void lapse() {
        store.subs.clear();
    }

    private void occur(long... seqs) {
        McpEventSubscription s = store.subs.values().iterator().next();
        for (long seq : seqs) {
            s.getEvents().add(new McpEventSubscription.Occurrence(seq, "ev-" + seq, T1, TextNode.valueOf("x")));
            s.setLastSeq(seq);
        }
    }

    private static McpEventCondition condition() {
        McpEventCondition c = new McpEventCondition();
        c.setId("c1");
        c.setName(EVENT);
        c.setEveryMinutes(5);
        c.setEnabled(true);
        return c;
    }

    /** 구독 칸을 메모리에 둔 저장소. */
    private static final class MemoryStore extends McpEventStore {
        final Map<String, McpEventSubscription> subs = new LinkedHashMap<>();

        MemoryStore() {
            super(null, null, null, null);
        }

        @Override
        public List<McpEventCondition> readableConditions(Long universeId) {
            return List.of(condition());
        }

        @Override
        public Optional<McpEventSubscription> subscription(Long universeId, String id) {
            return Optional.ofNullable(subs.get(id));
        }

        @Override
        public List<McpEventSubscription> subscriptions(Long universeId) {
            return new ArrayList<>(subs.values());
        }

        @Override
        public void put(McpEventSubscription subscription) {
            subs.put(subscription.getId(), subscription);
        }

        @Override
        public Optional<McpEventSubscription> change(Long universeId, String id, Consumer<McpEventSubscription> change) {
            McpEventSubscription s = subs.get(id);
            if (s != null) change.accept(s);
            return Optional.ofNullable(s);
        }
    }
}
