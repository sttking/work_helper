package com.daquv.quvi.service.mcpevent;

import com.daquv.quvi.config.InstanceIdProvider;
import com.daquv.quvi.dto.mcpevent.McpEventCondition;
import com.daquv.quvi.dto.mcpevent.McpEventSubscription;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.scheduler.SchedulerLockService;
import com.daquv.quvi.service.user.UserRoleService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TimeZone;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — event 조건의 cron 은 호스트 시간대와 상관없이 KST 벽시계로 읽힌다. 화면이 KST 로 받은 {@code 0 0 6 * * *} 은
 * 시계가 UTC 인 서버에서도 06:00 KST 에 확인되고, 그 전에는 확인되지 않는다.
 * 기본 시간대를 바꾸므로 다른 테스트와 겹치지 않게 격리한다.
 */
@Isolated
class McpEventDispatcherCronZoneTest {

    private static final long UNIVERSE = 7L;
    // 2026-11-10 05:00 KST
    private static final Instant LAST_CHECK = Instant.parse("2026-11-09T20:00:00Z");

    private final TimeZone originalZone = TimeZone.getDefault();

    @BeforeEach
    void useUtcHost() {
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
    }

    @AfterEach
    void restoreDefaultZone() {
        TimeZone.setDefault(originalZone);
    }

    @Test
    void aDailySixOClockCronIsCheckedAtSixKstOnAUtcHost() {
        Instant sixKst = Instant.parse("2026-11-09T21:00:00Z");

        assertThat(lastCheckAfterTick(sixKst)).isEqualTo(sixKst);
    }

    @Test
    void itIsNotCheckedBeforeSixKst() {
        assertThat(lastCheckAfterTick(Instant.parse("2026-11-09T20:59:00Z"))).isEqualTo(LAST_CHECK);
    }

    private static Instant lastCheckAfterTick(Instant now) {
        McpEventSubscription s = new McpEventSubscription();
        s.setId("sub_1");
        s.setUniverseId(UNIVERSE);
        s.setConditionId("c1");
        s.setUserId("user1");
        s.setMode(McpEventSubscription.Mode.POLL);
        s.setLastCheckAt(LAST_CHECK);
        MemoryStore store = new MemoryStore(condition(), s);

        UniverseRepository universes = mock(UniverseRepository.class);
        Universe universe = mock(Universe.class);
        when(universe.getUniverseId()).thenReturn(UNIVERSE);
        when(universes.findAll()).thenReturn(List.of(universe));
        SchedulerLockService locks = mock(SchedulerLockService.class);
        when(locks.tryAcquire(anyString(), anyString(), anyLong())).thenReturn(true);
        when(locks.tryRenew(anyString(), anyString(), anyLong())).thenReturn(true);
        InstanceIdProvider instance = mock(InstanceIdProvider.class);
        when(instance.get()).thenReturn("i-1");
        UserRoleService roles = mock(UserRoleService.class);
        when(roles.authenticationOf("user1")).thenReturn(Optional.of(new UsernamePasswordAuthenticationToken(
                "user1", null, List.of(new SimpleGrantedAuthority("ROLE_SIGNED_IN")))));
        SettingService settings = mock(SettingService.class);
        when(settings.universeIdOf("user1")).thenReturn(UNIVERSE);
        McpEventEvaluator evaluator = new McpEventEvaluator(null, null, null) {
            @Override
            public McpEventJudge.Outcome run(String userId, Long universeSourceId, String boundSql,
                                             Map<String, List<String>> attributes, String workflowId) {
                return new McpEventJudge.Outcome(List.of("n"), List.of(), false);
            }
        };

        new McpEventDispatcher(universes, locks, instance, store, evaluator, mock(McpEventStreams.class), List.of(),
                settings, roles, true, 300).runTick(now);

        return store.subscription(UNIVERSE, "sub_1").orElseThrow().getLastCheckAt();
    }

    private static McpEventCondition condition() {
        McpEventCondition c = new McpEventCondition();
        c.setId("c1");
        c.setName("sales.drop");
        c.setSql("SELECT n FROM t");
        c.setCron("0 0 6 * * *");
        c.setNotifyOn(McpEventCondition.Notify.BECOMES_MET);
        c.setPayload(McpEventCondition.Payload.COUNT);
        c.setEnabled(true);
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
