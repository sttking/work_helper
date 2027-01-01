package com.daquv.quvi.service.mcpevent;

import com.daquv.quvi.config.InstanceIdProvider;
import com.daquv.quvi.dto.mcpevent.McpEventSubscription;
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
 * Purpose: invariant — event 조건 목록을 읽지 못한(저장소 오류, 깨진 문서) 확인 tick 은 그 Universe 의 구독을 하나도 끝내지 않는다.
 * 구독이 NotFound 로 끝나는 것은 목록을 읽었고 그 조건이 정말 없을 때뿐이다.
 *
 * Rule: MEV-I9
 */
class McpEventDispatcherUnreadableConditionsTest {

    private static final long UNIVERSE = 7L;
    private static final Instant NOW = Instant.parse("2026-11-10T00:00:00Z");

    @Test
    void anUnparseableConditionListEndsNoSubscription() {
        Fixture f = new Fixture();
        when(f.text.read(TextStoreEntityType.MCP_EVENT, "7", McpEventStore.FIELD_CONDITIONS)).thenReturn("{not json");

        f.dispatcher.runTick(NOW);

        verify(f.streams, never()).terminate(anyString(), anyInt(), anyString());
        verify(f.text, never()).deleteByEntity(eq(TextStoreEntityType.MCP_EVENT_SUB), anyString());
    }

    @Test
    void aStoreErrorWhileReadingTheConditionListEndsNoSubscription() {
        Fixture f = new Fixture();
        when(f.text.read(TextStoreEntityType.MCP_EVENT, "7", McpEventStore.FIELD_CONDITIONS))
                .thenThrow(new IllegalStateException("store down"));

        f.dispatcher.runTick(NOW);

        verify(f.text, never()).deleteByEntity(eq(TextStoreEntityType.MCP_EVENT_SUB), anyString());
    }

    @Test
    void aReadableListWithoutTheConditionStillEndsTheSubscription() {
        Fixture f = new Fixture();
        when(f.text.read(TextStoreEntityType.MCP_EVENT, "7", McpEventStore.FIELD_CONDITIONS)).thenReturn("[]");

        f.dispatcher.runTick(NOW);

        verify(f.text).deleteByEntity(TextStoreEntityType.MCP_EVENT_SUB, "7:sub_1");
    }

    private static final class Fixture {
        final TextStoreService text = mock(TextStoreService.class);
        final McpEventStreams streams = mock(McpEventStreams.class);
        final McpEventDispatcher dispatcher;

        Fixture() {
            UniverseRepository universes = mock(UniverseRepository.class);
            Universe universe = mock(Universe.class);
            when(universe.getUniverseId()).thenReturn(UNIVERSE);
            when(universes.findAll()).thenReturn(List.of(universe));
            SchedulerLockService locks = mock(SchedulerLockService.class);
            when(locks.tryAcquire(anyString(), anyString(), anyLong())).thenReturn(true);
            when(locks.tryRenew(anyString(), anyString(), anyLong())).thenReturn(true);
            InstanceIdProvider instance = mock(InstanceIdProvider.class);
            when(instance.get()).thenReturn("i-1");
            when(text.readBatch(eq(TextStoreEntityType.MCP_EVENT_SUB), any(), eq(McpEventStore.FIELD_BODY)))
                    .thenReturn(Map.of("7:sub_1", "{\"id\":\"sub_1\",\"universeId\":7,\"conditionId\":\"gone\"}"));
            McpEventStore store = new McpEventStore(text, universes, SecretCipher.disabled(),
                    new SubscriptionRowsInMemory().with(UNIVERSE, "sub_1", null).repository);
            dispatcher = new McpEventDispatcher(universes, locks, instance, store, mock(McpEventEvaluator.class), streams,
                    List.of(), mock(SettingService.class), mock(UserRoleService.class), true, 300);
        }
    }
}
