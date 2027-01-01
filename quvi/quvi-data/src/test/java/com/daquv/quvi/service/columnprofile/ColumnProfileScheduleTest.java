package com.daquv.quvi.service.columnprofile;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.util.ReflectionTestUtils;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.ColumnProfile;
import com.daquv.quvi.entity.DecodingRule;
import com.daquv.quvi.entity.DecodingRuleKind;
import com.daquv.quvi.entity.DecodingRuleParam;
import com.daquv.quvi.entity.DecodingSite;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.repository.ColumnProfileRepository;
import com.daquv.quvi.repository.DecodingRuleParamRepository;
import com.daquv.quvi.repository.DecodingRuleRepository;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.service.columnprofile.ColumnProfileTargets.Location;
import com.daquv.quvi.service.sl.SlVersionService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 요구되는 profile 은 active main 에서 그것을 요구하는 규칙의 schedule 로만 돈다: manual 이면 돌지 않고, cron 이면
 * 마지막 수집 뒤의 첫 예약 시점이 지났을 때(한 번도 모으지 않았으면 곧바로) 돈다. 여러 규칙이 요구하면 가장 잦은 schedule 이 이긴다.
 * 한 회차는 여러 instance 중 한 곳만 잡아 profile 하나가 회차마다 한 번 돈다.
 *
 * Rule: CP-I6
 */
class ColumnProfileScheduleTest extends BaseIntegrationTest {

    private static final Long MAIN_VERSION_ID = 96_010L;
    private static final String OPERATOR = "operator1";
    private static final String DAILY = "0 0 3 * * *";
    private static final String HOURLY = "0 0 * * * *";
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 10, 16, 4, 0, 30);
    private static final Location LOCATION = Location.of(7L, null, "sales", "orders", "status");

    @Autowired private ColumnProfileTargets targets;
    @Autowired private ColumnProfileStore store;
    @Autowired private ColumnProfileRepository profileRepository;
    @Autowired private DecodingRuleRepository ruleRepository;
    @Autowired private DecodingRuleParamRepository paramRepository;
    @Autowired private LayerVersionRepository versionRepository;
    @Autowired private UniverseRepository savedUniverses;

    private final UniverseRepository universeRepository = mock(UniverseRepository.class);
    private final SlVersionService slVersionService = mock(SlVersionService.class);
    // 고객 DB 에 닿는 부분만 갈음한다 — 회차 판정과 잡기는 실제 profile 행 위에서 돈다.
    private final ColumnProfileCollectionService collectionService = mock(ColumnProfileCollectionService.class);

    private Long universeId;

    @BeforeEach
    void wire() {
        Universe universe = savedUniverses.save(Universe.builder().name("u").build());
        universeId = universe.getUniverseId();
        when(universeRepository.findAll()).thenReturn(List.of(universe));
        when(universeRepository.findById(universeId)).thenReturn(Optional.of(universe));
        LayerVersion main = LayerVersion.builder().universeId(universeId).build();
        ReflectionTestUtils.setField(main, "versionId", MAIN_VERSION_ID);
        when(slVersionService.findMainVersionForUniverse(universeId)).thenReturn(Optional.of(main));
    }

    private ColumnProfileAutoCollector instance() {
        return new ColumnProfileAutoCollector(universeRepository, slVersionService, versionRepository, targets,
                profileRepository, store, collectionService);
    }

    private void rule(Long versionId, NodeType node, String schedule) {
        DecodingRule rule = ruleRepository.save(DecodingRule.builder()
                .universeId(universeId).versionId(versionId)
                .nodeType(node).kind(DecodingRuleKind.VALUE_PENALTY).site(DecodingSite.VALUE)
                .targetSourceId(LOCATION.universeSourceId()).targetSchemaName(LOCATION.schemaName())
                .targetTableName(LOCATION.tableName()).targetColumnName(LOCATION.columnName())
                .targetKey(LOCATION.digest()).enabled(true)
                .build());
        paramRepository.save(DecodingRuleParam.builder().ruleId(rule.getId()).paramKey("operator").paramValue(OPERATOR)
                .build());
        paramRepository.save(DecodingRuleParam.builder().ruleId(rule.getId()).paramKey("schedule").paramValue(schedule)
                .build());
    }

    private void collectedAt(LocalDateTime at) {
        ColumnProfile profile = store.ensure(universeId, LOCATION, OPERATOR);
        profile.setLastCollectedAt(at);
        profileRepository.saveAndFlush(profile);
    }

    private Optional<ColumnProfile> profile() {
        return profileRepository.findByUniverseIdAndProfileKey(universeId,
                ColumnProfileTargets.profileKey(LOCATION, OPERATOR));
    }

    @Test
    @DisplayName("한 번도 모으지 않은 cron 규칙의 profile 은 곧바로 한 번 돈다")
    void neverCollected_runsAtOnce() {
        rule(MAIN_VERSION_ID, NodeType.SQL_AGENT, DAILY);

        assertThat(instance().runTick(NOW)).isEqualTo(1);
        assertThat(profile()).get().extracting(ColumnProfile::getLastCollectedAt).isEqualTo(NOW);
    }

    @Test
    @DisplayName("예약 시점 전이면 돌지 않는다")
    void notYetDue_doesNotRun() {
        rule(MAIN_VERSION_ID, NodeType.SQL_AGENT, DAILY);
        collectedAt(LocalDateTime.of(2026, 10, 16, 3, 0, 5));

        assertThat(instance().runTick(NOW)).isZero();
    }

    @Test
    @DisplayName("마지막 수집 뒤 예약 시점이 지났으면 돈다")
    void due_runs() {
        rule(MAIN_VERSION_ID, NodeType.SQL_AGENT, DAILY);
        collectedAt(LocalDateTime.of(2026, 10, 15, 3, 0, 5));

        assertThat(instance().runTick(NOW)).isEqualTo(1);
    }

    @Test
    @DisplayName("manual 규칙만 요구하면 돌지 않고 빈 profile 도 만들지 않는다")
    void manual_doesNotRun() {
        rule(MAIN_VERSION_ID, NodeType.SQL_AGENT, "manual");

        assertThat(instance().runTick(NOW)).isZero();
        assertThat(profile()).isEmpty();
    }

    @Test
    @DisplayName("살아 있는 branch 의 규칙이 붙잡은 profile 은 남지만 그 schedule 로 돌지 않는다")
    void branchSchedule_keepsButDoesNotRun() {
        Long branch = versionRepository.save(LayerVersion.builder().universeId(universeId).version(1)
                .branchName("draft-1").status(LayerVersionStatus.ACTIVE).build()).getVersionId();
        rule(branch, NodeType.SQL_AGENT, HOURLY);
        LocalDateTime lastByHand = LocalDateTime.of(2026, 10, 15, 3, 0, 5);
        collectedAt(lastByHand);

        assertThat(instance().runTick(NOW)).isZero();
        assertThat(profile()).get().extracting(ColumnProfile::getLastCollectedAt).isEqualTo(lastByHand);
    }

    @Test
    @DisplayName("두 규칙이 같은 profile 을 요구하면 더 잦은 schedule 이 이긴다")
    void mostFrequentScheduleWins() {
        rule(MAIN_VERSION_ID, NodeType.SQL_AGENT, DAILY);
        rule(MAIN_VERSION_ID, NodeType.QUVI_BOT, HOURLY);
        // 매일 03:00 으로는 다음 회차가 내일이지만, 매시 정각으로는 04:00 이 지났다.
        collectedAt(LocalDateTime.of(2026, 10, 16, 3, 0, 5));

        assertThat(instance().runTick(NOW)).isEqualTo(1);
    }

    @Test
    @DisplayName("덜 잦은 규칙의 회차가 와도 더 잦은 규칙의 회차가 아니면 돌지 않는다")
    void lessFrequentDueTime_doesNotRun() {
        rule(MAIN_VERSION_ID, NodeType.SQL_AGENT, DAILY);
        rule(MAIN_VERSION_ID, NodeType.QUVI_BOT, "0 30 * * * *");
        // 매일 03:00 회차는 지났지만 이기는 매시 30분으로는 다음 회차가 03:30 이다.
        collectedAt(LocalDateTime.of(2026, 10, 16, 2, 30, 5));

        assertThat(instance().runTick(LocalDateTime.of(2026, 10, 16, 3, 0, 30))).isZero();
    }

    @Test
    @DisplayName("잦기가 같은 두 schedule 이 요구해도 하루 한 번만 돈다")
    void equallyFrequentSchedules_oneWins() {
        rule(MAIN_VERSION_ID, NodeType.SQL_AGENT, DAILY);
        rule(MAIN_VERSION_ID, NodeType.QUVI_BOT, "0 0 15 * * *");
        collectedAt(LocalDateTime.of(2026, 10, 16, 3, 0, 5));

        int ran = instance().runTick(LocalDateTime.of(2026, 10, 16, 15, 0, 30))
                + instance().runTick(LocalDateTime.of(2026, 10, 17, 3, 0, 30));

        assertThat(ran).isEqualTo(1);
    }

    @Test
    @DisplayName("두 instance 가 같은 회차를 보면 한 곳만 돈다")
    void twoInstances_oneRunPerDueTime() {
        rule(MAIN_VERSION_ID, NodeType.SQL_AGENT, DAILY);
        rule(MAIN_VERSION_ID, NodeType.QUVI_BOT, DAILY);
        collectedAt(LocalDateTime.of(2026, 10, 15, 3, 0, 5));

        int ran = instance().runTick(NOW) + instance().runTick(NOW.plusSeconds(1));

        assertThat(ran).isEqualTo(1);
    }

    @Test
    @DisplayName("한 번도 모으지 않은 profile 의 첫 회차도 한 claim 만 이긴다")
    void firstClaimWinsOnce() {
        Long id = store.ensure(universeId, LOCATION, OPERATOR).getId();

        assertThat(profileRepository.claimFirst(id, NOW)).isEqualTo(1);
        assertThat(profileRepository.claimFirst(id, NOW)).isZero();
    }

    @Test
    @DisplayName("같은 마지막 수집 시각을 본 두 claim 중 하나만 이긴다")
    void claimIsCompareAndSet() {
        rule(MAIN_VERSION_ID, NodeType.SQL_AGENT, DAILY);
        LocalDateTime seen = LocalDateTime.of(2026, 10, 15, 3, 0, 5);
        collectedAt(seen);
        Long id = profile().orElseThrow().getId();

        assertThat(profileRepository.claimAfter(id, seen, NOW)).isEqualTo(1);
        assertThat(profileRepository.claimAfter(id, seen, NOW.plusSeconds(1))).isZero();
        assertThat(profile()).get().extracting(ColumnProfile::getLastCollectedAt).isEqualTo(NOW);
    }
}
