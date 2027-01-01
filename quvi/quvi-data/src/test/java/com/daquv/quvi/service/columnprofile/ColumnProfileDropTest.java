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
import com.daquv.quvi.repository.ColumnProfileValueRepository;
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
 * Purpose: invariant — 수집 pass 는 active main 이나 살아 있는 branch(쓸 수 있거나 PR 로 얼어 있는)의 규칙이 켜짐과 상관없이
 * 지목하는 profile 을 남기고, 아무 규칙도 지목하지 않는 profile 만 그 값과 함께 지운다. 닫히거나 merge 된 branch 와 run 의 설정
 * 스냅샷의 규칙은 profile 을 붙잡지 않는다. 다른 Universe 의 profile 은 건드리지 않는다.
 *
 * Rule: CP-I2
 */
class ColumnProfileDropTest extends BaseIntegrationTest {

    private static final Long MAIN_VERSION_ID = 96_020L;
    private static final String OPERATOR = "operator1";
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 10, 16, 4, 0, 30);

    @Autowired private ColumnProfileTargets targets;
    @Autowired private ColumnProfileStore store;
    @Autowired private ColumnProfileRepository profileRepository;
    @Autowired private ColumnProfileValueRepository valueRepository;
    @Autowired private DecodingRuleRepository ruleRepository;
    @Autowired private DecodingRuleParamRepository paramRepository;
    @Autowired private LayerVersionRepository versionRepository;
    @Autowired private UniverseRepository savedUniverses;

    private final UniverseRepository universeRepository = mock(UniverseRepository.class);
    private final SlVersionService slVersionService = mock(SlVersionService.class);
    private final ColumnProfileCollectionService collectionService = mock(ColumnProfileCollectionService.class);

    private ColumnProfileAutoCollector collector;
    private Long universeId;
    private Long otherUniverseId;

    @BeforeEach
    void wire() {
        Universe universe = savedUniverses.save(Universe.builder().name("u").build());
        universeId = universe.getUniverseId();
        otherUniverseId = savedUniverses.save(Universe.builder().name("other").build()).getUniverseId();
        when(universeRepository.findAll()).thenReturn(List.of(universe));
        when(universeRepository.findById(universeId)).thenReturn(Optional.of(universe));
        LayerVersion main = LayerVersion.builder().universeId(universeId).build();
        ReflectionTestUtils.setField(main, "versionId", MAIN_VERSION_ID);
        when(slVersionService.findMainVersionForUniverse(universeId)).thenReturn(Optional.of(main));
        collector = new ColumnProfileAutoCollector(universeRepository, slVersionService, versionRepository, targets,
                profileRepository, store, collectionService);
    }

    private Long version(String branchName, LayerVersionStatus status) {
        return versionRepository.save(LayerVersion.builder().universeId(universeId).version(1)
                .branchName(branchName).status(status).build()).getVersionId();
    }

    private static Location column(String name) {
        return Location.of(7L, null, "sales", "orders", name);
    }

    // schedule 은 manual — 이 테스트는 지우기만 본다.
    private void rule(Long versionId, Location target, boolean enabled) {
        DecodingRule rule = ruleRepository.save(DecodingRule.builder()
                .universeId(universeId).versionId(versionId)
                .nodeType(NodeType.SQL_AGENT).kind(DecodingRuleKind.VALUE_PENALTY).site(DecodingSite.VALUE)
                .targetSourceId(target.universeSourceId()).targetSchemaName(target.schemaName())
                .targetTableName(target.tableName()).targetColumnName(target.columnName())
                .targetKey(target.digest()).enabled(enabled)
                .build());
        paramRepository.save(DecodingRuleParam.builder().ruleId(rule.getId()).paramKey("operator").paramValue(OPERATOR)
                .build());
        paramRepository.save(DecodingRuleParam.builder().ruleId(rule.getId()).paramKey("schedule").paramValue("manual")
                .build());
    }

    // 기본은 유예가 지난 profile 이다 — 지우기를 보는 테스트가 방금 모은 profile 의 유예에 걸리지 않게.
    private Long collected(Long universeId, Location location) {
        return collectedAt(universeId, location, NOW.minusDays(2));
    }

    private Long collectedAt(Long universeId, Location location, LocalDateTime at) {
        Long id = store.ensure(universeId, location, OPERATOR).getId();
        store.recordSuccess(id, new ColumnProfileStore.Measured(2L, 0L,
                List.of(new Object[]{"A", 1L}, new Object[]{"B", 1L}), false));
        ColumnProfile profile = profileRepository.findById(id).orElseThrow();
        profile.setCreatedAt(at);
        profile.setLastCollectedAt(at);
        profileRepository.saveAndFlush(profile);
        return id;
    }

    @Test
    @DisplayName("규칙을 저장하기 전에 값을 보려고 모은 profile 은 지목이 없어도 하루 동안 남는다")
    void recentlyCollectedUnnamedProfile_isKeptWithinGrace() {
        Long draft = collectedAt(universeId, column("region"), NOW.minusHours(3));
        Long stale = collectedAt(universeId, column("channel"), NOW.minusHours(25));

        collector.runTick(NOW);

        assertThat(profileRepository.findById(draft)).isPresent();
        assertThat(profileRepository.findById(stale)).isEmpty();
    }

    @Test
    @DisplayName("main 의 켜진 규칙이 요구하는 profile 은 값과 함께 남는다")
    void requiredProfile_isKept() {
        rule(MAIN_VERSION_ID, column("status"), true);
        Long kept = collected(universeId, column("status"));

        collector.runTick(NOW);

        assertThat(profileRepository.findById(kept)).isPresent();
        assertThat(valueRepository.countByProfileId(kept)).isEqualTo(2);
    }

    @Test
    @DisplayName("지목하는 규칙이 없는 profile 은 값과 함께 지워진다")
    void unrequiredProfile_isDroppedWithItsValues() {
        rule(MAIN_VERSION_ID, column("status"), true);
        Long orphan = collected(universeId, column("region"));

        collector.runTick(NOW);

        assertThat(profileRepository.findById(orphan)).isEmpty();
        assertThat(valueRepository.countByProfileId(orphan)).isZero();
    }

    @Test
    @DisplayName("main 의 꺼진 규칙이 지목하는 profile 도 남는다")
    void disabledMainRule_keeps() {
        rule(MAIN_VERSION_ID, column("status"), false);
        Long profile = collected(universeId, column("status"));

        collector.runTick(NOW);

        assertThat(profileRepository.findById(profile)).isPresent();
        assertThat(valueRepository.countByProfileId(profile)).isEqualTo(2);
    }

    @Test
    @DisplayName("쓸 수 있는 branch 의 규칙만 지목하는 profile 도 남는다")
    void writableBranchOnlyRule_keeps() {
        rule(version("draft-1", LayerVersionStatus.ACTIVE), column("status"), false);
        Long collectedOnBranch = collected(universeId, column("status"));

        collector.runTick(NOW);

        assertThat(profileRepository.findById(collectedOnBranch)).isPresent();
    }

    @Test
    @DisplayName("PR 로 얼어 있는 branch 의 규칙만 지목하는 profile 도 남는다")
    void frozenBranchOnlyRule_keeps() {
        rule(version("draft-1", LayerVersionStatus.PR_OPEN), column("status"), true);
        Long collectedOnBranch = collected(universeId, column("status"));

        collector.runTick(NOW);

        assertThat(profileRepository.findById(collectedOnBranch)).isPresent();
    }

    @Test
    @DisplayName("닫히거나 merge 된 branch 의 규칙은 profile 을 붙잡지 않는다")
    void closedOrMergedBranchRule_doesNotKeep() {
        rule(version("closed-1", LayerVersionStatus.CLOSED), column("status"), true);
        rule(version("merged-1", LayerVersionStatus.MERGED), column("region"), true);
        Long onClosed = collected(universeId, column("status"));
        Long onMerged = collected(universeId, column("region"));

        collector.runTick(NOW);

        assertThat(profileRepository.findById(onClosed)).isEmpty();
        assertThat(profileRepository.findById(onMerged)).isEmpty();
    }

    @Test
    @DisplayName("run 의 설정 스냅샷의 규칙은 profile 을 붙잡지 않는다")
    void snapshotRule_doesNotKeep() {
        rule(version("run-snapshot", LayerVersionStatus.SNAPSHOT), column("status"), true);
        Long profile = collected(universeId, column("status"));

        collector.runTick(NOW);

        assertThat(profileRepository.findById(profile)).isEmpty();
    }

    @Test
    @DisplayName("다른 Universe 의 profile 은 건드리지 않는다")
    void otherUniverse_isUntouched() {
        Long elsewhere = collected(otherUniverseId, column("status"));

        collector.runTick(NOW);

        assertThat(profileRepository.findById(elsewhere)).isPresent();
    }
}
