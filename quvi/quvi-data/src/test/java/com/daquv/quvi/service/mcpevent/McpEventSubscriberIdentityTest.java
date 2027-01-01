package com.daquv.quvi.service.mcpevent;

import com.daquv.quvi.config.InstanceIdProvider;
import com.daquv.quvi.dto.mcpevent.McpEventCondition;
import com.daquv.quvi.dto.mcpevent.McpEventSubscription;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.scheduler.SchedulerLockService;
import com.daquv.quvi.service.user.UserRoleService;
import com.daquv.quvi.service.report.MaskedHeadRunner;
import com.daquv.quvi.service.report.ReportDatasetMasker;
import com.daquv.quvi.service.federation.FederationQueryExecutor;
import com.daquv.quvi.service.sql.access.RequestAttributeContext;
import com.daquv.quvi.service.sql.access.RequestAttributes;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — event 조건 SQL 은 구독마다 <b>구독할 때 남긴 그 사람의 신원으로</b> 돈다. 확인 tick 은 구독의 사람과 그 사람의
 * token 이 실어 온 Request Attribute, 조건이 고른 DB Source 자리를 넘기고, 실행 자리는 Data Endpoint 와 같은 길(그 사람의 DB Source
 * 자리 해석 → Semantic Layer 를 지나는 실행 → 그 사람에게 가린 결과)에 그 사람의 userId·SecurityContext·Request Attribute 를 세운다.
 * 부르던 쪽(운영자·tick 스레드)의 신원은 그동안 쓰이지 않고 끝나면 되돌아온다. 그 사람이 Universe 를 떠났거나 계정·역할을 잃었으면
 * 돌리지 않고 사유를 남긴다 — 구독은 남는다. tick 이 구독 목록을 읽은 뒤 poll·stream 이 새 Request Attribute 를 남겼으면 확인은 새 것으로 돈다.
 *
 * Rule: MEV-I1, MEV-I2
 */
class McpEventSubscriberIdentityTest {

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
        RequestAttributeContext.clear();
    }

    @Test
    void theStatementRunsAsTheSubscriberAndTheCallersIdentityComesBack() {
        DbSourceService connections = mock(DbSourceService.class);
        FederationQueryExecutor executor = mock(FederationQueryExecutor.class);
        ReportDatasetMasker masker = mock(ReportDatasetMasker.class);
        UserRoleService roles = mock(UserRoleService.class);
        DbSource conn = mock(DbSource.class);
        when(roles.authenticationOf("kim")).thenReturn(Optional.of(person("kim")));
        Map<String, Object> seen = new HashMap<>();
        when(connections.dbSourceForTurn(eq("kim"), eq(11L))).thenAnswer(inv -> {
            seen.put("sourceAskedAs", SecurityContextHolder.getContext().getAuthentication().getName());
            return Optional.of(conn);
        });
        when(executor.executeShapedStreaming(anyString(), eq(conn), anyString(), anyString(), anyInt(), any()))
                .thenAnswer(inv -> {
                    seen.put("userId", inv.getArgument(3));
                    seen.put("principal", SecurityContextHolder.getContext().getAuthentication().getName());
                    seen.put("dept", RequestAttributeContext.current().values("dept"));
                    return new FederationQueryExecutor.ShapedStream(List.of(), false, Set.of(), null, null, null);
                });
        when(masker.forAgent(any(), any())).thenAnswer(inv -> inv.getArgument(0));

        SecurityContextHolder.getContext().setAuthentication(person("operator"));
        RequestAttributeContext.set(RequestAttributes.of(Map.of("dept", List.of("ops"))));

        new McpEventEvaluator(connections, new MaskedHeadRunner(executor, masker), roles)
                .run("kim", 11L, "SELECT 1", Map.of("dept", List.of("sales")), "mcp-event-x");

        assertThat(seen).containsEntry("sourceAskedAs", "kim").containsEntry("userId", "kim")
                .containsEntry("principal", "kim").containsEntry("dept", List.of("sales"));
        assertThat(SecurityContextHolder.getContext().getAuthentication().getName()).isEqualTo("operator");
        assertThat(RequestAttributeContext.current().values("dept")).containsExactly("ops");
    }

    @Test
    void theTickHandsTheSubscribersIdentityNotAnyoneElses() {
        List<Object[]> calls = new ArrayList<>();
        McpEventEvaluator evaluator = new McpEventEvaluator(null, null, null) {
            @Override
            public McpEventJudge.Outcome run(String userId, Long universeSourceId, String boundSql,
                                             Map<String, List<String>> attributes, String workflowId) {
                calls.add(new Object[]{userId, universeSourceId, boundSql, attributes});
                return new McpEventJudge.Outcome(List.of("n"), List.of(), false);
            }
        };
        UserRoleService roles = mock(UserRoleService.class);
        when(roles.authenticationOf("kim")).thenReturn(Optional.of(person("kim")));
        SettingService settings = mock(SettingService.class);
        when(settings.universeIdOf("kim")).thenReturn(7L);
        McpEventSubscription s = new McpEventSubscription();
        s.setId("sub_1");
        s.setUniverseId(7L);
        s.setUserId("kim");
        s.setArguments(Map.of("threshold", "15"));
        s.setRequestAttributes(Map.of("dept", List.of("sales")));
        McpEventDispatcher dispatcher = new McpEventDispatcher(null, null, null, new MemoryStore(s), evaluator,
                mock(McpEventStreams.class), List.of(), settings, roles, true, 300);

        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("operator", null, List.of()));
        dispatcher.check(condition(), s, Instant.parse("2026-10-29T00:00:00Z"));

        assertThat(calls).hasSize(1);
        assertThat(calls.get(0)[0]).isEqualTo("kim");
        assertThat(calls.get(0)[1]).isEqualTo(11L);
        assertThat((String) calls.get(0)[2]).contains("> 15");
        assertThat(calls.get(0)[3]).isEqualTo(Map.of("dept", List.of("sales")));
    }

    @Test
    void theTickChecksWithTheRequestAttributesStoredWhenTheCheckRunsNotWhenTheListWasRead() {
        List<Map<String, List<String>>> seen = new ArrayList<>();
        McpEventEvaluator evaluator = new McpEventEvaluator(null, null, null) {
            @Override
            public McpEventJudge.Outcome run(String userId, Long universeSourceId, String boundSql,
                                             Map<String, List<String>> attributes, String workflowId) {
                seen.add(attributes);
                return new McpEventJudge.Outcome(List.of("n"), List.of(), false);
            }
        };
        UserRoleService roles = mock(UserRoleService.class);
        when(roles.authenticationOf("kim")).thenReturn(Optional.of(person("kim")));
        SettingService settings = mock(SettingService.class);
        when(settings.universeIdOf("kim")).thenReturn(7L);
        UniverseRepository universes = mock(UniverseRepository.class);
        Universe universe = mock(Universe.class);
        when(universe.getUniverseId()).thenReturn(7L);
        when(universes.findAll()).thenReturn(List.of(universe));
        SchedulerLockService locks = mock(SchedulerLockService.class);
        when(locks.tryAcquire(anyString(), anyString(), anyLong())).thenReturn(true);
        when(locks.tryRenew(anyString(), anyString(), anyLong())).thenReturn(true);
        InstanceIdProvider instance = mock(InstanceIdProvider.class);
        when(instance.get()).thenReturn("i-1");
        McpEventCondition c = condition();
        c.setId("c1");
        McpEventSubscription listed = pollSubscription(Map.of("dept", List.of("sales", "finance")));
        McpEventSubscription stored = pollSubscription(Map.of("dept", List.of("sales")));

        new McpEventDispatcher(universes, locks, instance, new MemoryStore(stored, listed, c), evaluator,
                mock(McpEventStreams.class), List.of(), settings, roles, true, 300)
                .runTick(Instant.parse("2026-10-29T00:00:00Z"));

        assertThat(seen).containsExactly(Map.of("dept", List.of("sales")));
    }

    @Test
    void aSubscriberWhoLeftTheUniverseIsSkippedWithAReasonAndKept() {
        List<String> calls = new ArrayList<>();
        McpEventEvaluator evaluator = new McpEventEvaluator(null, null, null) {
            @Override
            public McpEventJudge.Outcome run(String userId, Long universeSourceId, String boundSql,
                                             Map<String, List<String>> attributes, String workflowId) {
                calls.add(userId);
                return new McpEventJudge.Outcome(List.of(), List.of(), false);
            }
        };
        UserRoleService roles = mock(UserRoleService.class);
        when(roles.authenticationOf("kim")).thenReturn(Optional.of(person("kim")));
        SettingService settings = mock(SettingService.class);
        when(settings.universeIdOf("kim")).thenReturn(8L);
        McpEventSubscription s = new McpEventSubscription();
        s.setId("sub_2");
        s.setUniverseId(7L);
        s.setUserId("kim");
        MemoryStore store = new MemoryStore(s);
        new McpEventDispatcher(null, null, null, store, evaluator, mock(McpEventStreams.class), List.of(), settings,
                roles, true, 300).check(condition(), s, Instant.now());
        assertThat(calls).isEmpty();
        McpEventSubscription kept = store.subscription(7L, "sub_2").orElseThrow();
        assertThat(kept.getLastCheckError()).contains("no longer belongs");
        assertThat(kept.getLastMet()).isNull();
    }

    private static McpEventSubscription pollSubscription(Map<String, List<String>> attributes) {
        McpEventSubscription s = new McpEventSubscription();
        s.setId("sub_3");
        s.setUniverseId(7L);
        s.setConditionId("c1");
        s.setUserId("kim");
        s.setMode(McpEventSubscription.Mode.POLL);
        s.setRequestAttributes(attributes);
        return s;
    }

    private static McpEventCondition condition() {
        McpEventCondition c = new McpEventCondition();
        c.setName("sales.drop");
        c.setSql("SELECT n FROM t WHERE drop_pct > :threshold");
        c.setParameters(List.of(new McpEventCondition.Parameter("threshold", McpEventCondition.ParameterType.NUMBER, null, "20")));
        c.setEveryMinutes(5);
        c.setNotifyOn(McpEventCondition.Notify.BECOMES_MET);
        c.setPayload(McpEventCondition.Payload.COUNT);
        c.setEnabled(true);
        c.setUniverseSourceId(11L);
        return c;
    }

    private static UsernamePasswordAuthenticationToken person(String userId) {
        return new UsernamePasswordAuthenticationToken(userId, null, List.of(new SimpleGrantedAuthority("ROLE_SIGNED_IN")));
    }

    /** 구독 칸 하나를 메모리에 둔 저장소. tick 이 읽는 목록에는 그 칸의 옛 사본({@code listed})을 줄 수 있다. */
    private static final class MemoryStore extends McpEventStore {
        private final Map<String, McpEventSubscription> subs = new HashMap<>();
        private final McpEventSubscription listed;
        private final McpEventCondition condition;

        MemoryStore(McpEventSubscription s) {
            this(s, s, null);
        }

        MemoryStore(McpEventSubscription s, McpEventSubscription listed, McpEventCondition condition) {
            super(null, null, null, null);
            subs.put(s.getId(), s);
            this.listed = listed;
            this.condition = condition;
        }

        @Override
        public List<McpEventCondition> readableConditions(Long universeId) {
            return condition == null ? List.of() : List.of(condition);
        }

        @Override
        public List<McpEventSubscription> subscriptions(Long universeId) {
            return List.of(listed);
        }

        @Override
        public Optional<McpEventSubscription> subscription(Long universeId, String id) {
            return Optional.ofNullable(subs.get(id));
        }

        @Override
        public Optional<McpEventSubscription> change(Long universeId, String id, Consumer<McpEventSubscription> change) {
            McpEventSubscription s = subs.get(id);
            if (s != null) change.accept(s);
            return Optional.ofNullable(s);
        }

        @Override
        public void delete(Long universeId, String id) {
            subs.remove(id);
        }
    }
}
