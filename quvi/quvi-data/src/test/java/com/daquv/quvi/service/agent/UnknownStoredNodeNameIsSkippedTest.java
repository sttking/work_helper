package com.daquv.quvi.service.agent;

import com.daquv.quvi.repository.UserRoleRepository;
import com.daquv.quvi.BaseUniverseIntegrationTest;
import com.daquv.quvi.config.bootstrap.SeedLoader;
import com.daquv.quvi.entity.DecodingRule;
import com.daquv.quvi.entity.DecodingRuleKind;
import com.daquv.quvi.entity.DecodingSite;
import com.daquv.quvi.entity.NodeConfig;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.DecodingRuleRepository;
import com.daquv.quvi.repository.NodeConfigRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.dto.decoding.DecodingRuleDto;
import com.daquv.quvi.service.decoding.DecodingRuleService;
import com.daquv.quvi.service.universe.UniverseDeletionService;
import com.daquv.quvi.service.sl.SlVersionDeletionService;
import com.daquv.quvi.service.sl.SlVersionService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 2026-10-23, 재배포가 섰다: {@code quvi_node_config} 가 코드가 더는 정의하지 않는 node 이름을
 * 들고 있었다.
 *
 * <p>잠그는 주장: <b>저장된 node 이름 중 코드가 정의하지 않는 것은 읽을 때 건너뛴다</b> — 그 행이 있어도 기동의 배선
 * 맞추기, 실행 배선 해석, node 편집기, version fork 가 돌고, 그 행은 어디에도 node 없는 행으로 나가지 않는다. 범위가
 * 통째로 지워질 때(version 삭제·Universe 해체)는 그 행도 함께 지워진다.
 *
 * Rule: DL-V2, PL-I12
 */
class UnknownStoredNodeNameIsSkippedTest extends BaseUniverseIntegrationTest {

    // 코드가 걷은 node 이름 — 배포의 행이 이 문자열을 든다.
    private static final String GONE = "CUSTOM_REPORT_GENERATE";

    @Autowired private NodeConfigRepository nodeConfigRepository;
    @Autowired private DecodingRuleRepository decodingRuleRepository;
    @Autowired private DecodingRuleService decodingRuleService;
    @Autowired private UserRoleRepository userRoleRepository;
    @Autowired private NodeConfigResolver nodeConfigResolver;
    @Autowired private NodeEditorService nodeEditorService;
    @Autowired private SlVersionService versionService;
    @Autowired private SlVersionDeletionService versionDeletionService;
    @Autowired private SeedLoader seedLoader;
    @Autowired private UniverseDeletionService universeDeletionService;
    @Autowired private UniverseRepository universeRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private EntityManager entityManager;

    private Long universeId;
    private Long mainId;

    @BeforeEach
    void aRangeWhoseWiringHoldsAGoneNode() {
        universeId = universeIdFor(1);
        mainId = versionService.createVersionForUniverse(universeId, "init").getVersionId();
        nodeConfigResolver.resolve(universeId);
        storeGoneNode(universeId, mainId);
    }

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void bootTimeWiringSyncRuns_andLeavesTheGoneLegacyRowInPlace() {
        Long branchId = versionService.createBranchForUniverse(universeId, "gone-node-boot", "b", "tester")
                .getVersionId();
        storeGoneNode(universeId, branchId);
        storeGoneNode(universeId, null);

        seedLoader.repairUniverse(universeId);
        seedLoader.repairUniverse(universeId);

        assertThat(nodeConfigRepository.findAllRowsByUniverseIdAndVersionIdIsNull(universeId))
                .hasSize(1).extracting(NodeConfig::getNodeType).containsOnlyNulls();
        assertThat(nodeConfigRepository.findByVersionId(mainId)).extracting(NodeConfig::getNodeType)
                .doesNotContainNull()
                .contains(NodeType.SQL_AGENT);
    }

    @Test
    void agentConfigResolves_withoutTheGoneNode() {
        nodeConfigResolver.evictCache(universeId);

        List<AgentStepConfig> steps = nodeConfigResolver.resolve(universeId);

        assertThat(steps).extracting(AgentStepConfig::getNodeType)
                .doesNotContainNull()
                .contains(NodeType.SQL_AGENT);
    }

    @Test
    void theNodeEditorListsOnlyKnownNodes() {
        Long branchId = versionService.createBranchForUniverse(universeId, "gone-node-editor", "e", "tester")
                .getVersionId();
        storeGoneNode(universeId, branchId);

        List<NodeAgentGroup> groups = nodeEditorService.groups(universeId, branchId);

        assertThat(groups).flatExtracting(NodeAgentGroup::nodes)
                .extracting(NodeRowView::nodeType)
                .doesNotContainNull()
                .contains(NodeType.SQL_AGENT);
    }

    @Test
    void forkingAVersionDoesNotCarryTheGoneRow() {
        Long branchId = versionService.createBranchForUniverse(universeId, "gone-node-fork", "f", "tester")
                .getVersionId();

        assertThat(nodeConfigRepository.findAllRowsByVersionId(branchId))
                .isNotEmpty()
                .extracting(NodeConfig::getNodeType)
                .doesNotContainNull();
    }

    @Test
    void theDecodingRuleListSkipsARuleOfAGoneNode() {
        Long branchId = versionService.createBranchForUniverse(universeId, "gone-node-rules", "r", "tester")
                .getVersionId();
        DecodingRule row = decodingRuleRepository.saveAndFlush(DecodingRule.builder()
                .universeId(universeId).versionId(branchId).nodeType(NodeType.LABEL)
                .kind(DecodingRuleKind.VALUE_PENALTY).site(DecodingSite.VALUE)
                .targetKey(DecodingRule.ANY_TARGET).enabled(true).build());
        entityManager.createNativeQuery("UPDATE quvi_decoding_rule SET node_type = ?1 WHERE id = ?2")
                .setParameter(1, GONE)
                .setParameter(2, row.getId())
                .executeUpdate();
        entityManager.clear();

        assertThat(decodingRuleService.list(branchId)).extracting(DecodingRuleDto::getNodeType)
                .doesNotContainNull();
        assertThat(decodingRuleService.list(branchId)).isEmpty();
    }

    @Test
    void deletingAVersionTakesTheGoneRowAlong() {
        Long branchId = versionService.createBranchForUniverse(universeId, "gone-node-delete", "d", "tester")
                .getVersionId();
        storeGoneNode(universeId, branchId);

        versionDeletionService.deleteVersion(branchId);

        assertThat(nodeConfigRepository.findAllRowsByVersionId(branchId)).isEmpty();
    }

    @Test
    void tearingDownAUniverseTakesTheGoneRowAlong() {
        Long doomed = universeRepository.save(Universe.builder().name("gone-node-doomed").build()).getUniverseId();
        Long survivor = universeRepository.save(Universe.builder().name("gone-node-survivor").build())
                .getUniverseId();
        User master = userRepository.save(UserFixtures.createUser("gone-node-master"));
        UserFixtures.grant(userRoleRepository, master.getUserId(), UserFixtures.DEPLOYMENT_ADMIN_ROLES);
        master.assignUniverse(survivor);
        userRepository.save(master);
        UserFixtures.setAuthentication(master, UserFixtures.DEPLOYMENT_ADMIN_ROLES);
        storeGoneNode(doomed, null);

        universeDeletionService.delete(doomed);

        assertThat(nodeConfigRepository.findAllRowsByUniverseId(doomed)).isEmpty();
    }

    /** 아는 이름으로 행을 만든 뒤 저장된 문자열만 바꾼다 — 코드가 그 이름을 걷기 전에 쓰인 행과 같은 모양이다. */
    private void storeGoneNode(Long universe, Long versionId) {
        NodeConfig row = nodeConfigRepository.saveAndFlush(NodeConfig.builder()
                .universeId(universe).versionId(versionId).nodeType(NodeType.LABEL)
                .contextName("custom_report_generate").build());
        entityManager.createNativeQuery("UPDATE quvi_node_config SET node_type = ?1 WHERE id = ?2")
                .setParameter(1, GONE)
                .setParameter(2, row.getId())
                .executeUpdate();
        entityManager.clear();
    }
}
