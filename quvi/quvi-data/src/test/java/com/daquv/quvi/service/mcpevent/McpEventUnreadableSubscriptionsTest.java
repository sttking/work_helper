package com.daquv.quvi.service.mcpevent;

import com.daquv.quvi.config.InstanceIdProvider;
import com.daquv.quvi.dto.mcpevent.McpEventCondition;
import com.daquv.quvi.dto.mcpevent.McpEventEntry;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.atrest.SecretCipher;
import com.daquv.quvi.service.notification.NotificationGate;
import com.daquv.quvi.service.notification.NotificationSettings;
import com.daquv.quvi.service.scheduler.SchedulerLockService;
import com.daquv.quvi.service.user.UserRoleService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 한 Universe 의 구독 목록을 읽지 못한 것은 "구독이 없다" 가 아니다. 그 목록으로 판단하는 쪽(한 사람의 구독
 * 상한)은 0개로 세어 통과시키지 않고 요청을 실패시키며, 확인 tick 은 그 Universe 만 건너뛰고 다른 Universe 는 확인한다.
 */
class McpEventUnreadableSubscriptionsTest {

    private static final Instant NOW = Instant.parse("2026-11-15T00:00:00Z");

    @Test
    void aFailedReadIsNotCountedAsNoSubscriptionsUnderThePerPersonCap() throws Exception {
        TextStoreService text = mock(TextStoreService.class);
        when(text.read(TextStoreEntityType.MCP_EVENT, "7", McpEventStore.FIELD_CONDITIONS))
                .thenReturn(JsonMappers.DATE_AS_STRING.writeValueAsString(List.of(entry())));
        SubscriptionRowsInMemory rows = new SubscriptionRowsInMemory();
        when(rows.repository.findByUniverseIdOrderBySubscriptionIdAsc(7L))
                .thenThrow(new IllegalStateException("store down"));
        SettingService settings = mock(SettingService.class);
        when(settings.universeIdOf("kim")).thenReturn(7L);
        NotificationGate gate = mock(NotificationGate.class);
        NotificationSettings.Recipient recipient = new NotificationSettings.Recipient();
        recipient.setName("ops");
        when(gate.recipients(7L)).thenReturn(List.of(recipient));
        McpEventRecipientSubscriptions subscriptions =
                new McpEventRecipientSubscriptions(new McpEventStore(text, mock(UniverseRepository.class),
                        SecretCipher.disabled(), rows.repository), settings, gate);

        assertThatThrownBy(() -> subscriptions.subscribe("kim", "c-1", JsonNodeFactory.instance.objectNode(), "ops"))
                .hasMessageContaining("store down");
        verify(text, never()).write(eq(TextStoreEntityType.MCP_EVENT_SUB), anyString(), anyString(), anyString());
    }

    @Test
    void theTickSkipsOnlyTheUniverseWhoseSubscriptionsCannotBeRead() {
        TextStoreService text = mock(TextStoreService.class);
        when(text.read(eq(TextStoreEntityType.MCP_EVENT), anyString(), eq(McpEventStore.FIELD_CONDITIONS)))
                .thenReturn("[]");
        SubscriptionRowsInMemory rows = new SubscriptionRowsInMemory().with(8L, "sub_1", null);
        when(rows.repository.findByUniverseIdOrderBySubscriptionIdAsc(7L))
                .thenThrow(new IllegalStateException("store down"));
        when(text.readBatch(eq(TextStoreEntityType.MCP_EVENT_SUB), eq(List.of("8:sub_1")), eq(McpEventStore.FIELD_BODY)))
                .thenReturn(Map.of("8:sub_1", "{\"id\":\"sub_1\",\"universeId\":8,\"conditionId\":\"gone\"}"));
        UniverseRepository universes = mock(UniverseRepository.class);
        List<Universe> both = List.of(universe(7L), universe(8L));
        when(universes.findAll()).thenReturn(both);
        SchedulerLockService locks = mock(SchedulerLockService.class);
        when(locks.tryAcquire(anyString(), anyString(), anyLong())).thenReturn(true);
        when(locks.tryRenew(anyString(), anyString(), anyLong())).thenReturn(true);
        InstanceIdProvider instance = mock(InstanceIdProvider.class);
        when(instance.get()).thenReturn("i-1");
        McpEventDispatcher dispatcher = new McpEventDispatcher(universes, locks, instance,
                new McpEventStore(text, universes, SecretCipher.disabled(), rows.repository), mock(McpEventEvaluator.class),
                mock(McpEventStreams.class),
                List.of(), mock(SettingService.class), mock(UserRoleService.class), true, 300);

        dispatcher.runTick(NOW);

        // 8 의 구독은 조건이 사라져 끝난다 — 7 의 읽기 실패가 tick 을 멈추지 않았다.
        verify(text).deleteByEntity(TextStoreEntityType.MCP_EVENT_SUB, "8:sub_1");
    }

    private static Universe universe(long id) {
        Universe u = mock(Universe.class);
        when(u.getUniverseId()).thenReturn(id);
        return u;
    }

    private static McpEventEntry entry() {
        McpEventCondition c = new McpEventCondition();
        c.setName("sales.drop");
        c.setSql("SELECT company FROM t");
        c.setParameters(List.of());
        c.setEveryMinutes(5);
        c.setNotifyOn(McpEventCondition.Notify.BECOMES_MET);
        c.setPayload(McpEventCondition.Payload.ROWS);
        c.setUniverseSourceId(11L);
        McpEventEntry e = new McpEventEntry();
        e.setId("c-1");
        e.setName("sales.drop");
        e.setEnabled(true);
        e.setActive(c);
        return e;
    }
}
