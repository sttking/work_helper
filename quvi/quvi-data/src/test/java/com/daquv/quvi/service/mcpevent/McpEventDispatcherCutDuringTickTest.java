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
import java.util.function.Predicate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — tick 이 Universe 의 구독 목록을 읽은 뒤 운영자가 구독을 끊으면, 그 구독은 확인도 발송도 받지 않는다. 끊긴
 * 표시가 오래돼 tick 이 지울 차례에 client 가 거절을 받고 같은 키로 다시 구독했으면, 그 새 구독은 지워지지 않는다.
 *
 * Rule: MEV-I9
 */
class McpEventDispatcherCutDuringTickTest {

    private static final long UNIVERSE = 7L;
    private static final Instant LAST_CHECK = Instant.parse("2026-11-10T00:00:00Z");
    private static final Instant NOW = Instant.parse("2026-11-10T01:00:00Z");

    @Test
    void aSubscriptionCutAfterTheTickReadItIsNotChecked() {
        McpEventSubscription listed = subscription(McpEventSubscription.Mode.POLL);
        McpEventSubscription latest = subscription(McpEventSubscription.Mode.POLL);
        latest.setCutAt(NOW);
        List<Long> sent = new ArrayList<>();
        List<String> checked = new ArrayList<>();

        dispatcher(new MemoryStore(enabledCondition(), listed, latest), sent, checked).runTick(NOW);

        assertThat(checked).isEmpty();
        assertThat(latest.getEvents()).hasSize(1);
    }

    @Test
    void anOccurrenceQueuedBeforeTheCutIsNotDelivered() {
        McpEventSubscription listed = subscription(McpEventSubscription.Mode.WEBHOOK);
        McpEventSubscription latest = subscription(McpEventSubscription.Mode.WEBHOOK);
        latest.setCutAt(NOW);
        List<Long> sent = new ArrayList<>();
        List<String> checked = new ArrayList<>();

        dispatcher(new MemoryStore(enabledCondition(), listed, latest), sent, checked).runTick(NOW);

        assertThat(sent).isEmpty();
        assertThat(checked).isEmpty();
        assertThat(latest.getDeliveredSeq()).isZero();
    }

    @Test
    void aSubscriptionMadeAgainAfterTheTickReadTheOldMarkIsKept() {
        McpEventSubscription listed = subscription(McpEventSubscription.Mode.WEBHOOK);
        listed.setCutAt(NOW.minus(McpEventDispatcher.CUT_MARK_TTL).minusSeconds(60));
        McpEventSubscription latest = subscription(McpEventSubscription.Mode.WEBHOOK);
        MemoryStore store = new MemoryStore(enabledCondition(), listed, latest);

        dispatcher(store, new ArrayList<>(), new ArrayList<>()).runTick(NOW);

        assertThat(store.deleted).isFalse();
    }

    @Test
    void aMarkStillLeftAfterItsRetentionIsCleared() {
        McpEventSubscription listed = subscription(McpEventSubscription.Mode.WEBHOOK);
        listed.setCutAt(NOW.minus(McpEventDispatcher.CUT_MARK_TTL).minusSeconds(60));
        McpEventSubscription latest = subscription(McpEventSubscription.Mode.WEBHOOK);
        latest.setCutAt(listed.getCutAt());
        MemoryStore store = new MemoryStore(enabledCondition(), listed, latest);

        dispatcher(store, new ArrayList<>(), new ArrayList<>()).runTick(NOW);

        assertThat(store.deleted).isTrue();
    }

    private static McpEventSubscription subscription(McpEventSubscription.Mode mode) {
        McpEventSubscription s = new McpEventSubscription();
        s.setId("sub_1");
        s.setUniverseId(UNIVERSE);
        s.setConditionId("c1");
        s.setUserId("user1");
        s.setMode(mode);
        s.setLastCheckAt(LAST_CHECK);
        s.setEvents(new ArrayList<>(List.of(new McpEventSubscription.Occurrence(1, "evt_1", LAST_CHECK,
                JsonNodeFactory.instance.objectNode().put("rowCount", 3)))));
        s.setLastSeq(1);
        return s;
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

    private static McpEventCondition enabledCondition() {
        McpEventCondition c = new McpEventCondition();
        c.setId("c1");
        c.setName("sales.drop");
        c.setSql("SELECT n FROM t");
        c.setEveryMinutes(5);
        c.setNotifyOn(McpEventCondition.Notify.BECOMES_MET);
        c.setPayload(McpEventCondition.Payload.COUNT);
        c.setEnabled(true);
        c.setUniverseSourceId(11L);
        return c;
    }

    /** event 조건 하나와 구독 칸 하나를 메모리에 둔 저장소. */
    private static final class MemoryStore extends McpEventStore {
        private final McpEventCondition condition;
        private final McpEventSubscription listed;
        private final McpEventSubscription subscription;
        boolean deleted;

        MemoryStore(McpEventCondition condition, McpEventSubscription listed, McpEventSubscription subscription) {
            super(null, null, null, null);
            this.condition = condition;
            this.listed = listed;
            this.subscription = subscription;
        }

        @Override
        public List<McpEventCondition> readableConditions(Long universeId) {
            return List.of(condition);
        }

        @Override
        public List<McpEventSubscription> subscriptions(Long universeId) {
            return List.of(listed);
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

        @Override
        public void delete(Long universeId, String id) {
            deleted = true;
        }

        @Override
        public boolean deleteIf(Long universeId, String id, Predicate<McpEventSubscription> condition) {
            deleted = condition.test(subscription);
            return deleted;
        }
    }
}
