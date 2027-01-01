package com.daquv.quvi.service.mcpevent;

import com.daquv.quvi.dto.mcpevent.McpEventCondition;
import com.daquv.quvi.dto.mcpevent.McpEventSubscription;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.atrest.SecretCipher;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: property — 읽기만 하는 poll 은 구독 문서를 다시 쓰지 않는다(쓰기는 Universe 행 락 아래 문서 전체를 쓴다). 기한이
 * 하루 밑으로 줄었거나 Request Attribute 가 바뀐 poll 만 쓰고, 그래도 마지막으로 읽힌 지 24시간 안에는 구독이 지워지지 않는다.
 */
class McpEventPollRefreshWriteTest {

    private static final long UNIVERSE = 7L;
    private static final String EVENT = "sales.drop";
    private static final Instant T0 = Instant.parse("2026-11-10T00:00:00Z");

    private final CountingStore store = new CountingStore();

    @Test
    void pollsWithinTheRefreshStepWriteNothingAfterTheFirst() {
        poll(T0, Map.of());
        assertThat(store.changes).isZero();

        poll(T0.plusSeconds(60), Map.of());
        poll(T0.plus(McpEventSubscriptions.IDLE_REFRESH_STEP).minusSeconds(60), Map.of());

        assertThat(store.changes).isZero();
    }

    @Test
    void aPollAfterTheRefreshStepMovesTheExpiryAndKeepsAFullIdleTtl() {
        poll(T0, Map.of());
        Instant later = T0.plus(McpEventSubscriptions.IDLE_REFRESH_STEP).plusSeconds(60);

        poll(later, Map.of());

        assertThat(store.changes).isEqualTo(1);
        McpEventSubscription s = store.subs.values().iterator().next();
        assertThat(s.getLastSeenAt()).isEqualTo(later);
        assertThat(s.getExpiresAt()).isAfterOrEqualTo(later.plus(McpEventSubscriptions.IDLE_TTL));
    }

    @Test
    void aSubscriptionIsNotLapsedBeforeIdleTtlOfSilence() {
        poll(T0, Map.of());
        Instant lastRead = T0.plus(McpEventSubscriptions.IDLE_REFRESH_STEP).minusSeconds(1);
        poll(lastRead, Map.of());

        McpEventSubscription s = store.subs.values().iterator().next();
        assertThat(s.getExpiresAt()).isAfter(lastRead.plus(Duration.ofHours(24)).minusSeconds(1));
    }

    @Test
    void aChangedRequestAttributeIsWrittenAtOnce() {
        poll(T0, Map.of());

        poll(T0.plusSeconds(60), Map.of("dept", List.of("sales")));

        assertThat(store.changes).isEqualTo(1);
        assertThat(store.subs.values().iterator().next().getRequestAttributes()).containsKey("dept");
    }

    private void poll(Instant now, Map<String, List<String>> attributes) {
        SettingService settings = mock(SettingService.class);
        when(settings.universeIdOf("kim")).thenReturn(UNIVERSE);
        @SuppressWarnings("unchecked")
        ObjectProvider<McpEventClientWebhook> webhooks = mock(ObjectProvider.class);
        new McpEventSubscriptions(store, settings, mock(McpEventStreams.class), webhooks, mock(SecretCipher.class),
                Clock.fixed(now, ZoneOffset.UTC)).poll("kim", EVENT, null, null, null, attributes);
    }

    private static McpEventCondition condition() {
        McpEventCondition c = new McpEventCondition();
        c.setId("c1");
        c.setName(EVENT);
        c.setEveryMinutes(5);
        c.setEnabled(true);
        return c;
    }

    private static final class CountingStore extends McpEventStore {
        final Map<String, McpEventSubscription> subs = new LinkedHashMap<>();
        int changes;

        CountingStore() {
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
            return List.copyOf(subs.values());
        }

        @Override
        public void put(McpEventSubscription subscription) {
            subs.put(subscription.getId(), subscription);
        }

        @Override
        public Optional<McpEventSubscription> change(Long universeId, String id, Consumer<McpEventSubscription> change) {
            changes++;
            McpEventSubscription s = subs.get(id);
            if (s != null) change.accept(s);
            return Optional.ofNullable(s);
        }
    }
}
