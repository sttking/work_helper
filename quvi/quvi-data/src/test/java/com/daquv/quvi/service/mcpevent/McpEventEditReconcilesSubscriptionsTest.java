package com.daquv.quvi.service.mcpevent;

import com.daquv.quvi.dto.mcpevent.McpEventCondition;
import com.daquv.quvi.dto.mcpevent.McpEventConditionRequest;
import com.daquv.quvi.dto.mcpevent.McpEventEntry;
import com.daquv.quvi.dto.mcpevent.McpEventSubscription;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.SqlServiceFactory;
import com.daquv.quvi.service.universe.UniverseSourceViewService;
import com.daquv.quvi.service.user.UserRoleService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 승인된 조건 고침은 이미 있는 구독에 맞춰진다. 새 인자 목록에 맞지 않는 구독은 사유와 함께 끝나고(그대로 두면
 * 매 확인이 영영 실패한다), 키 칸이나 알림 방식이 바뀐 구독은 마지막으로 성공한 확인에 행이 있었을 때만 다음 확인에서 지금 행을 본
 * 것으로 삼아 알리지 않는다. 본 행이 없는 구독은 그 행을 알린다 — 삼키면 끝내 알려지지 않는다. 확인이 도는 사이에 승인된 고침도 같다: 옛 정의로
 * 돈 결과는 버려지고, 새 정의가 저장되는 때 구독의 표시도 함께 선다.
 *
 * Rule: MEV-I3
 */
class McpEventEditReconcilesSubscriptionsTest {

    private final MemoryStore store = new MemoryStore();
    private final McpEventDispatcher dispatcher = mock(McpEventDispatcher.class);
    private McpEventConditionService service;

    @BeforeEach
    void setUp() {
        SettingService settings = mock(SettingService.class);
        when(settings.universeIdOf(anyString())).thenReturn(7L);
        DbSourceService connections = mock(DbSourceService.class);
        when(connections.savedCoordinateForTurn(anyString(), any())).thenReturn(11L);
        service = new McpEventConditionService(store, settings, connections, mock(UniverseSourceViewService.class), null,
                new PhysicalSqlGateway(new SqlServiceFactory(), null), dispatcher, null, List.of(), true, false);
    }

    @Test
    void aSubscriptionTheNewArgumentsCannotSatisfyIsEnded() {
        String id = approved(request("SELECT id FROM t", List.of(), "id"));
        McpEventSubscription s = subscribe(id, Map.of());

        service.requestUpdate(id, request("SELECT id FROM t WHERE region = :region",
                List.of(new McpEventCondition.Parameter("region", null, "region", null)), "id"), "kim");
        service.approve(id, 2, "lee");

        verify(dispatcher).end(eq(s), eq(McpEventException.INVALID_PARAMS), anyString());
    }

    @Test
    void aChangedKeyColumnRebaselinesInsteadOfAnnouncingEveryRow() {
        String id = approved(request("SELECT id, code FROM t", List.of(), "id"));
        McpEventSubscription s = subscribe(id, Map.of());
        s.setSeenKeys(new ArrayList<>(List.of("1", "2")));
        s.setLastMet(true);

        service.requestUpdate(id, request("SELECT id, code FROM t", List.of(), "code"), "kim");
        service.approve(id, 2, "lee");

        verify(dispatcher, never()).end(any(), any(Integer.class), anyString());
        assertThat(s.isRebaseline()).isTrue();
        McpEventCondition after = store.conditions(7L).get(0);
        Optional<?> payload = McpEventJudge.judge(after, s, new McpEventJudge.Outcome(List.of("id", "code"),
                List.of(new Object[] {1, "A"}, new Object[] {2, "B"}), false));
        assertThat(payload).as("본 행을 새 행으로 알리지 않는다").isEmpty();
        assertThat(s.getSeenKeys()).containsExactly("A", "B");
    }

    @Test
    void aRebaselineRemembersNewKeysThatHappenToEqualOldOnes() {
        String id = approved(request("SELECT id, code FROM t", List.of(), "id"));
        McpEventSubscription s = subscribe(id, Map.of());
        s.setSeenKeys(new ArrayList<>(List.of("1", "2")));
        s.setLastMet(true);

        service.requestUpdate(id, request("SELECT id, code FROM t", List.of(), "code"), "kim");
        service.approve(id, 2, "lee");

        McpEventCondition after = store.conditions(7L).get(0);
        McpEventJudge.Outcome rows = new McpEventJudge.Outcome(List.of("id", "code"),
                List.of(new Object[] {10, "2"}, new Object[] {11, "3"}), false);
        assertThat(McpEventJudge.judge(after, s, rows)).isEmpty();
        assertThat(McpEventJudge.judge(after, s, rows)).as("옛 키와 값이 같은 행도 본 행이다").isEmpty();
        assertThat(s.getSeenKeys()).containsExactly("2", "3");
    }

    @Test
    void correctingAMistypedKeyColumnNotifiesTheRowsNoCheckHasSeen() {
        String id = approved(request("SELECT id FROM t", List.of(), "idd"));
        McpEventSubscription s = subscribe(id, Map.of());
        McpEventJudge.Outcome rows = ids(1, 2);
        assertThatThrownBy(() -> McpEventJudge.judge(store.conditions(7L).get(0), s, rows))
                .isInstanceOf(IllegalArgumentException.class);

        service.requestUpdate(id, request("SELECT id FROM t", List.of(), "id"), "kim");
        service.approve(id, 2, "lee");

        McpEventCondition after = store.conditions(7L).get(0);
        assertThat(McpEventJudge.judge(after, s, rows).orElseThrow().path("rowCount").asInt()).isEqualTo(2);
        assertThat(McpEventJudge.judge(after, s, rows)).isEmpty();
    }

    @Test
    void rowsAfterAnEmptyCheckAreNewEvenWhenTheyEqualOldKeys() {
        String id = approved(request("SELECT id, code FROM t", List.of(), "id"));
        McpEventSubscription s = subscribe(id, Map.of());
        s.setSeenKeys(new ArrayList<>(List.of("1", "2")));
        s.setLastMet(false);

        service.requestUpdate(id, request("SELECT id, code FROM t", List.of(), "code"), "kim");
        service.approve(id, 2, "lee");

        McpEventJudge.Outcome rows = new McpEventJudge.Outcome(List.of("id", "code"),
                List.<Object[]>of(new Object[] {10, "2"}), false);
        assertThat(McpEventJudge.judge(store.conditions(7L).get(0), s, rows)).isPresent();
        assertThat(s.getSeenKeys()).containsExactly("2");
    }

    @Test
    void anEditToBecomesMetNotifiesOnlyASubscriptionLastJudgedNotMet() {
        String id = approved(request("SELECT id FROM t", List.of(), "id"));
        McpEventSubscription s = subscribe(id, Map.of());
        s.setSeenKeys(new ArrayList<>(List.of("1")));

        service.requestUpdate(id, new McpEventConditionRequest("sales.new", "New sales rows", "SELECT id FROM t",
                List.of(), 10, null, "BECOMES_MET", null, "COUNT", true, null, null, null), "kim");
        s.setLastMet(false);
        service.approve(id, 2, "lee");
        McpEventCondition after = store.conditions(7L).get(0);
        assertThat(McpEventJudge.judge(after, s, ids(5))).as("안 맞음 → 맞음").isPresent();

        s.setRebaseline(true);
        assertThat(McpEventJudge.judge(after, s, ids(5))).as("이미 맞은 채로 고쳐졌다").isEmpty();
    }

    @Test
    void anEditApprovedWhileACheckRunsDiscardsThatCheckAndTheNextOneAnnouncesNothing() {
        String id = approved(request("SELECT id, code FROM t", List.of(), "id"));
        McpEventSubscription s = subscribe(id, Map.of());
        s.setUserId("kim");
        s.setSeenKeys(new ArrayList<>(List.of("1", "2")));
        s.setLastMet(true);
        service.requestUpdate(id, request("SELECT id, code FROM t", List.of(), "code"), "kim");
        Runnable[] whileRunning = {() -> service.approve(id, 2, "lee")};
        McpEventDispatcher checking = checkingDispatcher(() -> {
            whileRunning[0].run();
            whileRunning[0] = () -> { };
        });
        Instant now = Instant.parse("2026-12-30T00:00:00Z");

        assertThat(checking.check(store.conditions(7L).get(0), s, now)).isEmpty();
        assertThat(s.isRebaseline()).as("표시는 다음 확인의 몫이다").isTrue();
        assertThat(s.getLastCheckAt()).as("다음 tick 이 바로 다시 확인한다").isNull();

        assertThat(checking.check(store.conditions(7L).get(0), s, now.plusSeconds(60))).isEmpty();
        assertThat(s.isRebaseline()).isFalse();
        assertThat(s.getSeenKeys()).containsExactly("A", "B");
    }

    @Test
    void theNewDefinitionIsNeverStoredBeforeItsSubscriptionsAreMarked() {
        String id = approved(request("SELECT id, code FROM t", List.of(), "id"));
        McpEventSubscription s = subscribe(id, Map.of());
        service.requestUpdate(id, request("SELECT id, code FROM t", List.of(), "code"), "kim");
        List<Boolean> markedWhenStored = new ArrayList<>();
        store.onStored = () -> markedWhenStored.add(s.isRebaseline());

        service.approve(id, 2, "lee");

        assertThat(markedWhenStored).containsExactly(true);
    }

    private McpEventDispatcher checkingDispatcher(Runnable whileRunning) {
        McpEventEvaluator evaluator = new McpEventEvaluator(null, null, null) {
            @Override
            public McpEventJudge.Outcome run(String userId, Long universeSourceId, String boundSql,
                                             Map<String, List<String>> attributes, String workflowId) {
                whileRunning.run();
                return new McpEventJudge.Outcome(List.of("id", "code"),
                        List.of(new Object[] {1, "A"}, new Object[] {2, "B"}), false);
            }
        };
        UserRoleService roles = mock(UserRoleService.class);
        when(roles.authenticationOf("kim")).thenReturn(Optional.of(new UsernamePasswordAuthenticationToken("kim", null,
                List.of(new SimpleGrantedAuthority("ROLE_SIGNED_IN")))));
        SettingService settings = mock(SettingService.class);
        when(settings.universeIdOf("kim")).thenReturn(7L);
        return new McpEventDispatcher(null, null, null, store, evaluator, mock(McpEventStreams.class), List.of(), settings,
                roles, true, 300);
    }

    private static McpEventJudge.Outcome ids(int... ids) {
        List<Object[]> rows = new ArrayList<>();
        for (int id : ids) rows.add(new Object[] {id});
        return new McpEventJudge.Outcome(List.of("id"), rows, false);
    }

    private String approved(McpEventConditionRequest request) {
        String id = service.requestRegister(request, "kim").path("id").asText();
        service.approve(id, 1, "lee");
        return id;
    }

    private McpEventSubscription subscribe(String conditionId, Map<String, Object> arguments) {
        McpEventSubscription s = new McpEventSubscription();
        s.setId("sub-1");
        s.setUniverseId(7L);
        s.setConditionId(conditionId);
        s.setArguments(new LinkedHashMap<>(arguments));
        store.subscriptions.add(s);
        return s;
    }

    private static McpEventConditionRequest request(String sql, List<McpEventCondition.Parameter> parameters, String key) {
        return new McpEventConditionRequest("sales.new", "New sales rows", sql, parameters, 10, null, "NEW_ROWS",
                key, "COUNT", true, null, null, null);
    }

    private static final class MemoryStore extends McpEventStore {
        private List<McpEventEntry> entries = new ArrayList<>();
        private final List<McpEventSubscription> subscriptions = new ArrayList<>();
        private Runnable onStored = () -> { };

        MemoryStore() {
            super(null, null, null, null);
        }

        @Override
        public List<McpEventEntry> entries(Long universeId) {
            return entries;
        }

        @Override
        public List<McpEventCondition> readableConditions(Long universeId) {
            return conditions(universeId);
        }

        @Override
        public List<McpEventEntry> changeEntries(Long universeId, Consumer<List<McpEventEntry>> change) {
            List<McpEventEntry> copy = new ArrayList<>(entries);
            change.accept(copy);
            entries = copy;
            onStored.run();
            return copy;
        }

        @Override
        public List<McpEventSubscription> subscriptions(Long universeId) {
            return subscriptions;
        }

        @Override
        public Optional<McpEventSubscription> change(Long universeId, String id, Consumer<McpEventSubscription> change) {
            Optional<McpEventSubscription> found = subscriptions.stream().filter(s -> s.getId().equals(id)).findFirst();
            found.ifPresent(change);
            return found;
        }
    }
}
