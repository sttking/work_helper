package com.daquv.quvi.service.mcpevent;

import com.daquv.quvi.config.InstanceIdProvider;
import com.daquv.quvi.entity.McpEventSubscriptionRow;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.atrest.SecretCipher;
import com.daquv.quvi.service.scheduler.SchedulerLockService;
import com.daquv.quvi.service.user.UserRoleService;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — poll·push 구독은 아무도 읽지 않은 채 기한이 지났을 때만 지워진다. 확인 tick 이 구독 목록을 읽은 뒤 그 구독의
 * 차례가 오기 전에 client 가 읽어 기한을 늘렸으면 남는다.
 *
 * Rule: MEV-T3
 */
class McpEventDispatcherExpiryTest {

    private static final long UNIVERSE = 7L;
    private static final Instant NOW = Instant.parse("2026-11-10T00:00:00Z");
    private static final String BODY = "{\"id\":\"sub_1\",\"universeId\":7,\"conditionId\":\"c1\",\"mode\":\"POLL\"}";
    private static final Instant EXPIRED = Instant.parse("2026-11-09T23:59:00Z");
    private static final Instant REFRESHED = Instant.parse("2026-11-11T00:00:30Z");

    @Test
    void aSubscriptionReadAfterTheTicksSnapshotIsKept() {
        Fixture f = new Fixture(EXPIRED);
        Optional<McpEventSubscriptionRow> refreshed = new SubscriptionRowsInMemory().with(UNIVERSE, "sub_1", REFRESHED)
                .repository.findByUniverseIdAndSubscriptionId(UNIVERSE, "sub_1");
        when(f.rows.repository.findByUniverseIdAndSubscriptionId(UNIVERSE, "sub_1")).thenReturn(refreshed);

        f.dispatcher.runTick(NOW);

        verify(f.text, never()).deleteByEntity(eq(TextStoreEntityType.MCP_EVENT_SUB), anyString());
        verify(f.streams, never()).terminate(anyString(), anyInt(), anyString());
    }

    @Test
    void aSubscriptionStillUnreadIsDeleted() {
        Fixture f = new Fixture(EXPIRED);

        f.dispatcher.runTick(NOW);

        verify(f.text).deleteByEntity(TextStoreEntityType.MCP_EVENT_SUB, "7:sub_1");
    }

    private static final class Fixture {
        final TextStoreService text = mock(TextStoreService.class);
        final McpEventStreams streams = mock(McpEventStreams.class);
        final SubscriptionRowsInMemory rows = new SubscriptionRowsInMemory();
        final McpEventDispatcher dispatcher;

        // 확인 tick 이 목록으로 읽는 기한은 snapshot 이다 — 지우기 전에 다시 읽는 행은 테스트가 바꿀 수 있다.
        Fixture(Instant snapshot) {
            UniverseRepository universes = mock(UniverseRepository.class);
            Universe universe = mock(Universe.class);
            when(universe.getUniverseId()).thenReturn(UNIVERSE);
            when(universes.findAll()).thenReturn(List.of(universe));
            SchedulerLockService locks = mock(SchedulerLockService.class);
            when(locks.tryAcquire(anyString(), anyString(), anyLong())).thenReturn(true);
            when(locks.tryRenew(anyString(), anyString(), anyLong())).thenReturn(true);
            InstanceIdProvider instance = mock(InstanceIdProvider.class);
            when(instance.get()).thenReturn("i-1");
            when(text.read(TextStoreEntityType.MCP_EVENT, "7", McpEventStore.FIELD_CONDITIONS)).thenReturn("[]");
            rows.with(UNIVERSE, "sub_1", snapshot);
            when(text.readBatch(eq(TextStoreEntityType.MCP_EVENT_SUB), any(), eq(McpEventStore.FIELD_BODY)))
                    .thenReturn(Map.of("7:sub_1", BODY));
            when(text.read(TextStoreEntityType.MCP_EVENT_SUB, "7:sub_1", McpEventStore.FIELD_BODY)).thenReturn(BODY);
            McpEventStore store = new McpEventStore(text, universes, SecretCipher.disabled(), rows.repository);
            dispatcher = new McpEventDispatcher(universes, locks, instance, store, mock(McpEventEvaluator.class), streams,
                    List.of(), mock(SettingService.class), mock(UserRoleService.class), true, 300);
        }
    }
}
