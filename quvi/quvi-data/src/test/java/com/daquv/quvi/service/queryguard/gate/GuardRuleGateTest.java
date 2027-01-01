package com.daquv.quvi.service.queryguard.gate;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.QueryGuardRule;
import com.daquv.quvi.entity.QueryGuardSql;
import com.daquv.quvi.entity.QueryGuardSqlState;
import com.daquv.quvi.entity.QueryGuardStateChangeReason;
import com.daquv.quvi.entity.QueryGuardVerdict;
import com.daquv.quvi.fixture.ConnectionFixtures;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.repository.QueryGuardRuleRepository;
import com.daquv.quvi.service.queryguard.QueryGuardRuleService;
import com.daquv.quvi.service.queryguard.QueryGuardSettingsResolver;
import com.daquv.quvi.service.queryguard.QueryGuardSqlLifecycleService;
import com.daquv.quvi.service.queryguard.gate.QueryGuardGateService.QueryGuardGateDecision;
import com.daquv.quvi.service.queryguard.gate.similarity.Neighbor;
import com.daquv.quvi.service.queryguard.gate.similarity.SimilarityQuery;
import com.daquv.quvi.service.queryguard.gate.similarity.SimilarityResult;
import com.daquv.quvi.service.queryguard.gate.similarity.SimilarityService;
import com.daquv.quvi.service.sql.ExecutableSqlFixtures;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 켜진 Guard Rule 을 어긴 SQL 은 유사도에 묻기 전에 막힌다: 그 DB Source 의 유사도 판정이 꺼져 있어도, federation
 * 의 관측 단계에서도. 막힌 SQL 은 RULE_BLOCK 판정과 REFUSED 로 남고(아직 실측되지 않은 행만 옮긴다), 규칙이 켜진 DB Source 에서 읽지
 * 못한 SQL 은 기록 없이 막히며, 규칙을 읽지 못하거나 켜진 규칙의 저장된 조건이 지금 문법으로 읽히지 않으면 막는다. 유사도로 막힌 SQL 에
 * 권하는 최근접 안전 SQL 도 규칙을 지킨다.
 *
 * Rule: YJ-Q047, YJ-Q049
 */
class GuardRuleGateTest {

    private static final String FULL_HINT = "SELECT /*+ FULL(t) */ id FROM t";
    private static final String PLAIN = "SELECT id FROM big_table";

    private final SimilarityService similarity = mock(SimilarityService.class);
    private final QueryGuardSqlLifecycleService lifecycle = mock(QueryGuardSqlLifecycleService.class);
    private final QueryGuardSettingsResolver settings = mock(QueryGuardSettingsResolver.class);
    private final QueryGuardRuleRepository ruleRows = mock(QueryGuardRuleRepository.class);
    private final DbSource conn = ConnectionFixtures.createOracleConnection();
    private QueryGuardGateService gate;

    @BeforeEach
    void setUp() {
        gate = new QueryGuardGateService(similarity, lifecycle, settings);
        gate.setGuardRules(new QueryGuardRuleService(ruleRows, mock(DbSourceRepository.class)));
        lenient().when(settings.enabledFor(any())).thenReturn(true);
        lenient().when(settings.similarityBlockThreshold(any())).thenReturn(0.5);
        lenient().when(settings.responseTopK(any())).thenReturn(3);
        lenient().when(lifecycle.recordVerdict(anyLong(), anyString(), any(), any(), any(), any(), any(), any()))
                .thenReturn(QueryGuardVerdict.builder().id(5L).build());
        lenient().when(lifecycle.shownNeighbors(anyList())).thenAnswer(inv -> inv.getArgument(0));
        rows(rule("no-full", "forbid hint FULL"));
    }

    private QueryGuardRule rule(String name, String condition) {
        return QueryGuardRule.builder().id(1L).dbConnectionId(conn.getId()).name(name).conditionText(condition)
                .enabled(true).build();
    }

    private void rows(QueryGuardRule... rules) {
        when(ruleRows.findByDbConnectionIdOrderByIdAsc(conn.getId())).thenReturn(List.of(rules));
    }

    private void knownAs(QueryGuardSqlState state, boolean created) {
        when(lifecycle.findOrCreate(anyLong(), anyString(), anyString(), any(), any())).thenAnswer(inv ->
                new QueryGuardSqlLifecycleService.Resolved(QueryGuardSql.builder().id(9L).dbConnectionId(conn.getId())
                        .state(created ? inv.getArgument(3) : state).build(), created));
    }

    private void similarityMustNotBeAsked() {
        when(similarity.searchTopK(any(), anyInt())).thenThrow(new AssertionError("similarity was consulted"));
    }

    @Test
    @DisplayName("규칙을 어긴 SQL 은 유사도 판정이 꺼진 DB Source 에서도 유사도에 묻지 않고 막히며, RULE_BLOCK 과 REFUSED 로 남는다")
    void violationBlocksBeforeSimilarityEvenWithTheGateOff() {
        when(settings.enabledFor(any())).thenReturn(false);
        similarityMustNotBeAsked();
        knownAs(null, true);

        QueryGuardGateDecision decision = gate.evaluate(FULL_HINT, conn, "user1", "wf-1");

        assertThat(decision.isBlocked()).isTrue();
        assertThat(decision.getErrorMessageText()).contains("no-full").contains("FULL");
        assertThat(decision.isSimilarityBlock()).isFalse();
        verify(lifecycle).findOrCreate(eq(conn.getId()), eq(FULL_HINT), anyString(), eq(QueryGuardSqlState.REFUSED),
                eq(QueryGuardStateChangeReason.GATE_RULE_REFUSE));
        verify(lifecycle).recordVerdict(eq(9L), eq(QueryGuardSqlLifecycleService.VERDICT_RULE_BLOCK), eq(null), eq(null),
                eq(null), eq("user1"), eq("wf-1"), anyString());
    }

    @Test
    @DisplayName("아직 실측되지 않은 행은 REFUSED 로 옮기고, SAFE 는 야간 재검증에 맡겨 게이트가 건드리지 않는다")
    void onlyUnmeasuredRowsMoveAtTheGate() {
        similarityMustNotBeAsked();
        knownAs(QueryGuardSqlState.CANDIDATE, false);
        gate.evaluate(FULL_HINT, conn, "user1", "wf-1");
        verify(lifecycle).transition(any(), eq(QueryGuardSqlState.REFUSED), eq(QueryGuardStateChangeReason.GATE_RULE_REFUSE),
                eq(null), eq(null));

        QueryGuardSqlLifecycleService safeKept = mock(QueryGuardSqlLifecycleService.class);
        when(safeKept.findOrCreate(anyLong(), anyString(), anyString(), any(), any())).thenReturn(
                new QueryGuardSqlLifecycleService.Resolved(QueryGuardSql.builder().id(9L)
                        .state(QueryGuardSqlState.SAFE).build(), false));
        when(safeKept.recordVerdict(anyLong(), anyString(), any(), any(), any(), any(), any(), any()))
                .thenReturn(QueryGuardVerdict.builder().id(5L).build());
        QueryGuardGateService other = new QueryGuardGateService(similarity, safeKept, settings);
        other.setGuardRules(new QueryGuardRuleService(ruleRows, mock(DbSourceRepository.class)));
        assertThat(other.evaluate(FULL_HINT, conn, "user1", "wf-1").isBlocked()).isTrue();
        verify(safeKept, never()).transition(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("federation 의 관측 단계에서도 규칙 위반은 막는다 — 유사도 BLOCK 은 관측 단계에서 실행된다")
    void ruleBlocksInTheObservingStageWhereSimilarityOnlyObserves() {
        similarityMustNotBeAsked();
        knownAs(null, true);
        QueryGuardGateService.Admission refused = QueryGuardGateService.admit(gate, ExecutableSqlFixtures.of(FULL_HINT),
                conn, "user1", "wf-1", QueryGuardGateService.Stage.OBSERVE);
        assertThat(refused.blocked()).isTrue();

        rows();
        QueryGuardGateService noRules = new QueryGuardGateService(similarity(blockWith(new Neighbor(45L, PLAIN, 0.9))),
                lifecycle, settings);
        knownAs(null, true);
        QueryGuardGateService.Admission observed = QueryGuardGateService.admit(noRules, ExecutableSqlFixtures.of(PLAIN),
                conn, "user1", "wf-1", QueryGuardGateService.Stage.OBSERVE);
        assertThat(observed.judgedBlock()).isTrue();
        assertThat(observed.blocked()).isFalse();
    }

    @Test
    @DisplayName("규칙이 켜진 DB Source 에서 파서가 읽지 못한 SQL 은 막히고, 같은 글인지 가를 수 없어 기록을 남기지 않는다")
    void unreadableSqlIsBlockedWithoutARecord() {
        similarityMustNotBeAsked();

        QueryGuardGateDecision decision = gate.evaluate("SELEC id FRM ((", conn, "user1", "wf-1");

        assertThat(decision.isBlocked()).isTrue();
        assertThat(decision.getErrorMessageText()).contains("cannot be read");
        verify(lifecycle, never()).findOrCreate(anyLong(), anyString(), anyString(), any(), any());
    }

    @Test
    @DisplayName("규칙을 읽지 못하면 이 SQL 이 규칙을 지키는지 모른다 — 막는다")
    void unreadableRulesFailClosed() {
        similarityMustNotBeAsked();
        when(ruleRows.findByDbConnectionIdOrderByIdAsc(conn.getId())).thenThrow(new IllegalStateException("db down"));

        QueryGuardGateDecision decision = gate.evaluate(PLAIN, conn, "user1", "wf-1");

        assertThat(decision.isBlocked()).isTrue();
        assertThat(decision.getFailClosedReason()).isEqualTo(QueryGuardGateDecision.BLOCK_RULES_UNAVAILABLE);
    }

    @Test
    @DisplayName("켜진 규칙의 저장된 조건이 지금 문법으로 읽히지 않으면 그 규칙을 빼고 통과시키지 않고 막는다 — 꺼진 규칙은 상관없다")
    void anEnabledRuleThatNoLongerReadsFailsClosed() {
        similarityMustNotBeAsked();
        QueryGuardRule broken = QueryGuardRule.builder().id(2L).dbConnectionId(conn.getId()).name("old-words")
                .conditionText("forbidd hint FULL").enabled(true).build();
        rows(broken);

        QueryGuardGateDecision decision = gate.evaluate(PLAIN, conn, "user1", "wf-1");

        assertThat(decision.isBlocked()).isTrue();
        assertThat(decision.getFailClosedReason()).isEqualTo(QueryGuardGateDecision.BLOCK_RULES_UNAVAILABLE);
        assertThat(QueryGuardGateService.admit(gate, ExecutableSqlFixtures.of(PLAIN), conn, "user1", "wf-1",
                QueryGuardGateService.Stage.OBSERVE).blocked()).isTrue();

        broken.setEnabled(false);
        rows(broken);
        when(settings.enabledFor(any())).thenReturn(false);
        assertThat(gate.evaluate(PLAIN, conn, "user1", "wf-1").isBlocked()).isFalse();
    }

    @Test
    @DisplayName("규칙을 읽지 못하면 federation 의 관측 단계에서도 실행하지 않는다")
    void unreadableRulesBlockInTheObservingStage() {
        similarityMustNotBeAsked();
        when(ruleRows.findByDbConnectionIdOrderByIdAsc(conn.getId())).thenThrow(new IllegalStateException("db down"));

        QueryGuardGateService.Admission admission = QueryGuardGateService.admit(gate, ExecutableSqlFixtures.of(PLAIN),
                conn, "user1", "wf-1", QueryGuardGateService.Stage.OBSERVE);

        assertThat(admission.blocked()).isTrue();
    }

    @Test
    @DisplayName("유사도로 막힌 SQL 에 권하는 최근접 안전 SQL 가운데 규칙을 어기는 것은 빠진다")
    void nearestSafeFormsThatBreakARuleAreNotOffered() {
        rows(rule("no-audit", "forbid table AUDIT_LOG"));
        Neighbor breaks = new Neighbor(41L, "SELECT id FROM audit_log", 0.95);
        Neighbor keeps = new Neighbor(42L, "SELECT id FROM big_table WHERE dt = 1", 0.9);
        gate = new QueryGuardGateService(similarity(blockWith(breaks, keeps)), lifecycle, settings);
        gate.setGuardRules(new QueryGuardRuleService(ruleRows, mock(DbSourceRepository.class)));
        knownAs(null, true);

        QueryGuardGateDecision decision = gate.evaluate(PLAIN, conn, "user1", "wf-1");

        assertThat(decision.isSimilarityBlock()).isTrue();
        assertThat(decision.getNeighbors()).extracting(Neighbor::sqlId).containsExactly(42L);
    }

    // 막힌 것은 판정한 SQL 뿐이다 — 이웃은 그 자신으로 판정하면 통과한다.
    private SimilarityService similarity(SimilarityResult result) {
        SimilarityService service = mock(SimilarityService.class);
        when(service.searchTopK(any(), anyInt())).thenAnswer(inv -> PLAIN.equals(
                inv.<SimilarityQuery>getArgument(0).physicalSql()) ? result
                : new SimilarityResult(result.neighbors(), result.modelVersion(), "PASS", "PASS", null));
        return service;
    }

    private static SimilarityResult blockWith(Neighbor... neighbors) {
        return new SimilarityResult(List.of(neighbors), "wlknn-binary-v1", "BLOCK", "BLOCK",
                new SimilarityResult.Evidence(neighbors[0].sqlId(), 0.9, 123L, 0.95, "BLOCK", null,
                        List.of("agg"), List.of(), List.of()));
    }
}
