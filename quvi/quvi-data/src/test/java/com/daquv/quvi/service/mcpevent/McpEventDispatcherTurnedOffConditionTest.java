package com.daquv.quvi.service.mcpevent;

import com.daquv.quvi.config.InstanceIdProvider;
import com.daquv.quvi.dto.mcpevent.McpEventCondition;
import com.daquv.quvi.dto.mcpevent.McpEventSubscription;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.scheduler.SchedulerLockService;
import com.daquv.quvi.service.user.UserRoleService;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — event 조건을 끄면 확인만 멈춘다. 끄기 전에 쌓였지만 아직 나가지 않은 알림은 꺼진 동안에도 발송 통로로
 * 나가고, 다시 켤 때까지 붙잡혀 있다가 끝난 지 오래인 상태로 나가지 않는다.
 *
 * Rule: MEV-I9
 */
class McpEventDispatcherTurnedOffConditionTest {

    private static final long UNIVERSE = 7L;
    private static final Instant LAST_CHECK = Instant.parse("2026-11-10T00:00:00Z");
    private static final Instant NOW = Instant.parse("2026-11-10T01:00:00Z");

    @Test
    void anOccurrenceQueuedBeforeTurningOffIsStillDeliveredAndNoCheckRuns() {
        McpEventSubscription s = new McpEventSubscription();
        s.setId("sub_1");
        s.setUniverseId(UNIVERSE);
        s.setConditionId("c1");
        s.setUserId("user1");
        s.setMode(McpEventSubscription.Mode.WEBHOOK);
        s.setLastCheckAt(LAST_CHECK);
        s.setEvents(new ArrayList<>(List.of(new McpEventSubscription.Occurrence(1, "evt_1", LAST_CHECK,
                JsonNodeFactory.instance.objectNode().put("rowCount", 3)))));
        s.setLastSeq(1);
        List<Long> sent = new ArrayList<>();
        List<String> checked = new ArrayList<>();

        dispatcher(new MemoryStore(turnedOff(), s), sent, checked).runTick(NOW);

        assertThat(sent).containsExactly(1L);
        assertThat(s.getDeliveredSeq()).isEqualTo(1L);
        assertThat(checked).isEmpty();
        assertThat(s.getLastCheckAt()).isEqualTo(LAST_CHECK);
    }

    private static McpEventDispatcher dispatcher(McpEventStore store, List<Long> sent, List<String> checked) {
        UniverseRepository universes = mock(UniverseRepository.class);
        Universe universe = mock(Universe.class);
        when(universe.getUniverseId()).thenReturn(UNIVERSE);
        when(universes.findAll()).thenReturn(List.of(universe));
        SchedulerLockService locks = mock(SchedulerLockService.class);
        when(locks.tryAcquire(anyString(), anyString(), anyLong())).thenReturn(true);
        when(locks.tryRenew(anyString(), anyString(), anyLong())).thenReturn(true);
        InstanceIdProvider instance = mock(InstanceIdProvider.class);
        when(instance.get()).thenReturn("i-1");
        McpEventEvaluator evaluator = new McpEventEvaluator(null, null, null) {
            @Override
            public McpEventJudge.Outcome run(String userId, Long universeSourceId, String boundSql,
                                             Map<String, List<String>> attributes, String workflowId) {
                checked.add(boundSql);
                return new McpEventJudge.Outcome(List.of("n"), List.of(), false);
            }
        };
        McpEventDelivery webhook = new McpEventDelivery() {
            @Override
            public boolean handles(McpEventSubscription subscription) {
                return subscription.getMode() == McpEventSubscription.Mode.WEBHOOK;
            }

            @Override
            public Result deliver(McpEventSubscription subscription, McpEventSubscription.Occurrence occurrence,
                                  String cursor) {
                sent.add(occurrence.getSeq());
                return Result.ok(200);
            }
        };
        return new McpEventDispatcher(universes, locks, instance, store, evaluator, mock(McpEventStreams.class),
                List.of(webhook), mock(SettingService.class), mock(UserRoleService.class), true, 300);
    }

    private static McpEventCondition turnedOff() {
        McpEventCondition c = new McpEventCondition();
        c.setId("c1");
        c.setName("sales.drop");
        c.setSql("SELECT n FROM t");
        c.setEveryMinutes(5);
        c.setNotifyOn(McpEventCondition.Notify.BECOMES_MET);
        c.setPayload(McpEventCondition.Payload.COUNT);
        c.setEnabled(false);
        c.setUniverseSourceId(11L);
        return c;
    }

    /** event 조건 하나와 구독 칸 하나를 메모리에 둔 저장소. */
    private static final class MemoryStore extends McpEventStore {
        private final McpEventCondition condition;
        private final McpEventSubscription subscription;

        MemoryStore(McpEventCondition condition, McpEventSubscription subscription) {
            super(null, null, null, null);
            this.condition = condition;
            this.subscription = subscription;
        }

        @Override
        public List<McpEventCondition> readableConditions(Long universeId) {
            return List.of(condition);
        }

        @Override
        public List<McpEventSubscription> subscriptions(Long universeId) {
            return List.of(subscription);
        }

        @Override
        public Optional<McpEventSubscription> subscription(Long universeId, String id) {
            return Optional.of(subscription);
        }

        @Override
        public Optional<McpEventSubscription> change(Long universeId, String id, Consumer<McpEventSubscription> change) {
            change.accept(subscription);
            return Optional.of(subscription);
        }
    }
}
