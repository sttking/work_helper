package com.daquv.quvi.service.agent;

import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.NodeConfig;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.repository.NodeConfigRepository;
import com.daquv.quvi.service.sl.BaseSlIntegrationTest;
import com.daquv.quvi.service.sl.branch.SlMergeService;
import com.daquv.quvi.service.sl.SlVersionService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — Universe 단위였던 옛 node 배선은 그 Universe 의 모든 version(active main·Branch·지난 main 커밋)에
 * 같은 값으로 옮겨진 뒤 지워진다. 이미 그 node 를 든 version 은 자기 값을 지키고, 다시 돌려도 아무것도 바뀌지 않는다.
 * 읽기 전용 트랜잭션의 배선 읽기는 옮긴 뒤의 배선을 보되 아무것도 쓰지 않는다 — 그 쓰기를 PostgreSQL·Oracle 이 거절한다.
 */
class WiringLegacyNodeMigrationTest extends BaseSlIntegrationTest {

    private static final Integer DB_CONN_ID = 1;
    private static final String LEGACY_SQL = "legacy-sql-agent";
    private static final String LEGACY_LABEL = "legacy-respondent";
    private static final String BRANCH_OWN = "branch-own";

    @Autowired private WiringVersioning wiringVersioning;
    @Autowired private NodeConfigRepository nodeConfigRepository;
    @Autowired private SlVersionService versionService;
    @Autowired private SlMergeService mergeService;
    @Autowired private NodeConfigEditService nodeConfigEditService;

    @Test
    void legacyNodesReachEveryVersionThenDisappear_andAVersionsOwnNodeStays() {
        Long universeId = universeIdFor(DB_CONN_ID);
        Long pastMain = versionService.createVersionForUniverse(universeId, "v1").getVersionId();
        Long advance = versionService.createBranchForUniverse(universeId, "legacy-node-advance", "a", "tester")
                .getVersionId();
        Long main = mergeService.merge("tester", advance).getVersionId();
        Long branch = versionService.createBranchForUniverse(universeId, "legacy-node-b", "b", "tester")
                .getVersionId();
        nodeConfigRepository.saveAndFlush(node(universeId, branch, NodeType.SQL_AGENT, BRANCH_OWN));
        nodeConfigRepository.saveAndFlush(node(universeId, null, NodeType.SQL_AGENT, LEGACY_SQL));
        nodeConfigRepository.saveAndFlush(node(universeId, null, NodeType.LABEL, LEGACY_LABEL));

        wiringVersioning.migrateLegacyNodes(universeId);

        assertThat(contexts(main)).containsEntry(NodeType.SQL_AGENT, LEGACY_SQL)
                .containsEntry(NodeType.LABEL, LEGACY_LABEL);
        assertThat(contexts(pastMain)).containsEntry(NodeType.SQL_AGENT, LEGACY_SQL)
                .containsEntry(NodeType.LABEL, LEGACY_LABEL);
        assertThat(contexts(branch)).containsEntry(NodeType.SQL_AGENT, BRANCH_OWN)
                .containsEntry(NodeType.LABEL, LEGACY_LABEL);
        for (LayerVersion v : versionService.listVersionsForUniverse(universeId)) {
            assertThat(contexts(v.getVersionId())).containsKeys(NodeType.SQL_AGENT, NodeType.LABEL);
        }
        assertThat(nodeConfigRepository.findAllRowsByUniverseIdAndVersionIdIsNull(universeId)).isEmpty();

        List<Long> before = nodeIds(universeId);
        wiringVersioning.migrateLegacyNodes(universeId);
        assertThat(nodeIds(universeId)).isEqualTo(before);
    }

    @Test
    void aReadOnlyReadSeesTheLegacyNodeWithoutMigratingIt() {
        Long universeId = universeIdFor(DB_CONN_ID);
        Long main = versionService.createVersionForUniverse(universeId, "v1").getVersionId();
        nodeConfigRepository.saveAndFlush(node(universeId, null, NodeType.SQL_AGENT, LEGACY_SQL));

        // H2 는 읽기 전용 connection 에서도 쓰기를 받아 주므로, 쓰기가 일어났는지를 남은 행으로 본다.
        NodeConfig read;
        TransactionSynchronizationManager.setCurrentTransactionReadOnly(true);
        try {
            read = nodeConfigEditService.draftOf(universeId, main, NodeType.SQL_AGENT);
        } finally {
            TransactionSynchronizationManager.setCurrentTransactionReadOnly(false);
        }

        assertThat(read.getContextName()).isEqualTo(LEGACY_SQL);
        assertThat(read.getVersionId()).isEqualTo(main);
        assertThat(nodeConfigRepository.findAllRowsByUniverseIdAndVersionIdIsNull(universeId)).hasSize(1);
        assertThat(contexts(main)).doesNotContainKey(NodeType.SQL_AGENT);
    }

    private Map<NodeType, String> contexts(Long versionId) {
        return nodeConfigRepository.findByVersionId(versionId).stream()
                .collect(Collectors.toMap(NodeConfig::getNodeType, NodeConfig::getContextName));
    }

    private List<Long> nodeIds(Long universeId) {
        return versionService.listVersionsForUniverse(universeId).stream()
                .flatMap(v -> nodeConfigRepository.findByVersionId(v.getVersionId()).stream())
                .map(NodeConfig::getId).sorted().toList();
    }

    private static NodeConfig node(Long universeId, Long versionId, NodeType type, String contextName) {
        return NodeConfig.builder().universeId(universeId).versionId(versionId).nodeType(type)
                .contextName(contextName).build();
    }
}
