package com.daquv.quvi.service.mcpevent;

import com.daquv.quvi.dto.mcpevent.McpEventEntry;
import com.daquv.quvi.dto.mcpevent.McpEventSubscription;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.SqlServiceFactory;
import com.daquv.quvi.service.universe.UniverseSourceViewService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 운영자가 보는 구독 목록은 push 구독에도 마지막 알림을 보인다. 스트림은 보낸 것을 구독에 적지 않으므로 그
 * 시각은 구독에 쌓인 가장 새 알림의 시각이고, 알림이 없으면 비어 있다.
 */
class McpEventSubscriptionLastNotificationTest {

    private final List<McpEventSubscription> subscriptions = new ArrayList<>();
    private McpEventConditionService service;

    @BeforeEach
    void setUp() {
        SettingService settings = mock(SettingService.class);
        when(settings.universeIdOf(anyString())).thenReturn(7L);
        McpEventStore store = new McpEventStore(null, null, null, null) {
            @Override
            public List<McpEventEntry> entries(Long universeId) {
                return List.of();
            }

            @Override
            public List<McpEventSubscription> subscriptions(Long universeId) {
                return subscriptions;
            }
        };
        service = new McpEventConditionService(store, settings, mock(DbSourceService.class),
                mock(UniverseSourceViewService.class), null, new PhysicalSqlGateway(new SqlServiceFactory(), null), null,
                null, List.of(), true, false);
    }

    @Test
    void aNotifiedPushSubscriptionShowsItsNewestOccurrence() {
        McpEventSubscription s = push("sub-1");
        McpEventDispatcher.append(s, JsonMappers.DATE_AS_STRING.createObjectNode(), Instant.parse("2026-11-01T09:00:00Z"));
        McpEventDispatcher.append(s, JsonMappers.DATE_AS_STRING.createObjectNode(), Instant.parse("2026-11-02T09:00:00Z"));

        JsonNode row = service.subscriptions("kim").get(0);

        assertThat(row.path("lastNotifiedAt").asText()).isEqualTo("2026-11-02T09:00:00Z");
    }

    @Test
    void aPushSubscriptionNeverNotifiedShowsNoLastNotification() {
        push("sub-2");

        JsonNode row = service.subscriptions("kim").get(0);

        assertThat(row.path("lastNotifiedAt").isNull()).isTrue();
    }

    private McpEventSubscription push(String id) {
        McpEventSubscription s = new McpEventSubscription();
        s.setId(id);
        s.setUniverseId(7L);
        s.setEventName("sales.drop");
        s.setUserId("kim");
        s.setMode(McpEventSubscription.Mode.PUSH);
        subscriptions.add(s);
        return s;
    }
}
