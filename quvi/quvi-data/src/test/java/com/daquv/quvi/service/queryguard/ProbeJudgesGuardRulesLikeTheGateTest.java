package com.daquv.quvi.service.queryguard;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.QueryGuardRule;
import com.daquv.quvi.entity.QueryGuardVerdict;
import com.daquv.quvi.fixture.ConnectionFixtures;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.repository.QueryGuardRuleRepository;
import com.daquv.quvi.service.queryguard.execute.QueryGuardExecuteService;
import com.daquv.quvi.service.queryguard.gate.QueryGuardGateService;
import com.daquv.quvi.service.queryguard.gate.similarity.SimilarityResult;
import com.daquv.quvi.service.queryguard.gate.similarity.SimilarityService;
import com.daquv.quvi.service.sql.PhysicalSqlGateways;
import com.daquv.quvi.service.sql.SqlExecutor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: incident — 2026-12-10, 게이트 판정 시험이 켜진 Guard Rule 을 건너뛰어, 게이트가 RULE_BLOCK 으로 막는 SQL 을
 * PASS_NO_BASELINE 으로 보였다(#9860). 프로브는 게이트처럼 유사도보다 먼저 규칙을 보고, 규칙을 못 읽으면 막는 판정을 보인다.
 */
class ProbeJudgesGuardRulesLikeTheGateTest {

    private static final String FULL_HINT = "SELECT /*+ FULL(t) */ id FROM t";
    private static final String PLAIN = "SELECT id FROM big_table";

    private final SimilarityService similarity = mock(SimilarityService.class);
    private final QueryGuardSqlLifecycleService lifecycle = mock(QueryGuardSqlLifecycleService.class);
    private final QueryGuardSettingsResolver settings = mock(QueryGuardSettingsResolver.class);
    private final QueryGuardRuleRepository ruleRows = mock(QueryGuardRuleRepository.class);
    private final DbSourceRepository dbSources = mock(DbSourceRepository.class);
    private final DbSource conn = ConnectionFixtures.createOracleConnection();
    private QueryGuardSimilarityProbeService probe;
    private QueryGuardGateService gate;

    @BeforeEach
    void setUp() {
        QueryGuardRuleService rules = new QueryGuardRuleService(ruleRows, dbSources);
        probe = new QueryGuardSimilarityProbeService(similarity, lifecycle, settings, dbSources, mock(SqlExecutor.class),
                PhysicalSqlGateways.passthrough(), mock(QueryGuardExecuteService.class),
                mock(QueryGuardTrialRunRegistry.class), mock(QueryGuardMeasurementOperator.class));
        probe.setGuardRules(rules);
        gate = new QueryGuardGateService(similarity, lifecycle, settings);
        // 게이트의 setter 는 그 package 안에서만 보인다.
        ReflectionTestUtils.setField(gate, "guardRules", rules);

        when(dbSources.findById(conn.getId())).thenReturn(Optional.of(conn));
        lenient().when(settings.enabledFor(any())).thenReturn(true);
        lenient().when(settings.similarityBlockThreshold(any())).thenReturn(0.5);
        lenient().when(settings.responseTopK(any())).thenReturn(3);
        lenient().when(similarity.searchTopK(any(), anyInt())).thenReturn(SimilarityResult.empty("wlknn-binary-v1"));
        lenient().when(lifecycle.recordVerdict(anyLong(), anyString(), any(), any(), any(), any(), any(), any()))
                .thenReturn(QueryGuardVerdict.builder().id(5L).build());
        when(ruleRows.findByDbConnectionIdOrderByIdAsc(conn.getId())).thenReturn(List.of(
                QueryGuardRule.builder().id(1L).dbConnectionId(conn.getId()).name("no-full")
                        .conditionText("forbid hint FULL").enabled(true).build()));
    }

    @Test
    @DisplayName("게이트가 규칙으로 막는 SQL 을 프로브도 RULE_BLOCK 으로, 어긴 규칙과 사유를 실어 보이고 이웃은 비운다")
    void aSqlTheGateRefusesByRuleIsShownAsRuleBlock() {
        assertThat(gate.evaluate(FULL_HINT, conn, "user1", "wf-1").getRuleViolation()).isNotNull();

        Map<String, Object> shown = probe.search(conn.getId(), FULL_HINT, null, null);

        assertThat(shown.get("verdict")).isEqualTo(QueryGuardSqlLifecycleService.VERDICT_RULE_BLOCK);
        assertThat(shown.get("rulesFired")).isEqualTo(List.of("no-full"));
        assertThat((List<?>) shown.get("ruleViolations")).singleElement().asString().contains("no-full");
        assertThat((List<?>) shown.get("neighbors")).isEmpty();
    }

    @Test
    @DisplayName("규칙이 켜진 DB Source 에서 읽지 못한 SQL 도 게이트처럼 RULE_BLOCK 이다")
    void unreadableSqlIsShownAsRuleBlock() {
        Map<String, Object> shown = probe.search(conn.getId(), "SELEC id FRM ((", null, null);

        assertThat(shown.get("verdict")).isEqualTo(QueryGuardSqlLifecycleService.VERDICT_RULE_BLOCK);
        assertThat((List<?>) shown.get("ruleViolations")).singleElement().asString().contains("cannot be read");
    }

    @Test
    @DisplayName("규칙을 지키는 SQL 은 지금처럼 유사도로 판정한다")
    void aSqlThatKeepsTheRulesIsJudgedBySimilarity() {
        Map<String, Object> shown = probe.search(conn.getId(), PLAIN, null, null);

        assertThat(shown.get("verdict")).isEqualTo(QueryGuardSqlLifecycleService.VERDICT_PASS_NO_BASELINE);
    }

    @Test
    @DisplayName("규칙을 읽지 못하면 게이트처럼 막는 판정(BLOCK_INFRA)을 보인다 — PASS 로 보이지 않는다")
    void unreadableRulesAreShownAsABlock() {
        when(ruleRows.findByDbConnectionIdOrderByIdAsc(conn.getId())).thenThrow(new IllegalStateException("db down"));

        assertThat(gate.evaluate(PLAIN, conn, "user1", "wf-1").isBlocked()).isTrue();
        assertThat(probe.search(conn.getId(), PLAIN, null, null).get("verdict"))
                .isEqualTo(QueryGuardSimilarityProbeService.VERDICT_BLOCK_INFRA);
    }

    @Test
    @DisplayName("켜진 규칙의 저장된 조건이 지금 문법으로 읽히지 않을 때도 게이트처럼 막는 판정(BLOCK_INFRA)을 보인다")
    void anEnabledRuleThatNoLongerReadsIsShownAsABlock() {
        when(ruleRows.findByDbConnectionIdOrderByIdAsc(conn.getId())).thenReturn(List.of(
                QueryGuardRule.builder().id(2L).dbConnectionId(conn.getId()).name("old-words")
                        .conditionText("forbidd hint FULL").enabled(true).build()));

        assertThat(gate.evaluate(PLAIN, conn, "user1", "wf-1").isBlocked()).isTrue();
        assertThat(probe.search(conn.getId(), PLAIN, null, null).get("verdict"))
                .isEqualTo(QueryGuardSimilarityProbeService.VERDICT_BLOCK_INFRA);
    }
}
