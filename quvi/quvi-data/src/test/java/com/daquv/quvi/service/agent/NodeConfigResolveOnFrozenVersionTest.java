package com.daquv.quvi.service.agent;

import com.daquv.quvi.BaseUniverseIntegrationTest;
import com.daquv.quvi.config.bootstrap.SeedLoader;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.NodeConfig;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.NodeConfigRepository;
import com.daquv.quvi.service.sl.SlVersionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 2026-10-14, Node 설정을 읽던 resolve 가 빠진 배선을 복구하면서 PR 이 열린 Branch 에
 *          {@code node_config} 행을 써, 승인자가 검토하던 Branch 의 내용이 읽기만으로 바뀌었다.
 *
 *          잠그는 주장: 쓰기가 막힌 version(PR 이 열림·병합됨·닫힘)을 resolve 하면 {@code node_config} 행은 생기지도
 *          바뀌지도 않고, 결과는 같은 상태의 살아 있는 Branch 가 복구해 저장한 배선과 같다.
 *
 * Rule: PL-I6, PL-I6b
 */
class NodeConfigResolveOnFrozenVersionTest extends BaseUniverseIntegrationTest {

    @Autowired private NodeConfigResolver resolver;
    @Autowired private NodeConfigRepository nodeConfigRepository;
    @Autowired private LayerVersionRepository versionRepository;
    @Autowired private SlVersionService versionService;
    @Autowired private SeedLoader seedLoader;

    private Long universeId;

    @BeforeEach
    void mainWithStandardContext() {
        universeId = universeIdFor(1);
        Long main = versionService.createVersionForUniverse(universeId, "init").getVersionId();
        seedLoader.seedInto(main);
    }

    @ParameterizedTest
    @EnumSource(value = LayerVersionStatus.class, names = {"PR_OPEN", "MERGED", "CLOSED"})
    void aVersionWithNoWiringIsRecoveredInMemoryOnly(LayerVersionStatus status) {
        Long frozen = branchWithoutWiring("frozen", status);
        Long live = branchWithoutWiring("live", LayerVersionStatus.ACTIVE);

        List<AgentStepConfig> recovered = resolver.resolve(universeId, frozen);

        assertThat(nodeConfigRepository.findByVersionId(frozen)).as("고정된 version 에 배선이 써졌다").isEmpty();
        assertThat(recovered).isNotEmpty();
        // NodeOverride 는 값 동등을 갖지 않는다 — 필드로 비교한다.
        assertThat(recovered).usingRecursiveComparison().isEqualTo(resolver.resolve(universeId, frozen));
        assertThat(recovered).usingRecursiveComparison().isEqualTo(resolver.resolve(universeId, live));
        assertThat(nodeConfigRepository.findByVersionId(live)).isNotEmpty();
    }

    @ParameterizedTest
    @EnumSource(value = LayerVersionStatus.class, names = {"PR_OPEN", "MERGED", "CLOSED"})
    void aPartlyWiredVersionKeepsItsRowsAsTheyWere(LayerVersionStatus status) {
        Long frozen = branchWithOneUnwiredNode("frozen", status);
        Long live = branchWithOneUnwiredNode("live", LayerVersionStatus.ACTIVE);

        List<AgentStepConfig> recovered = resolver.resolve(universeId, frozen);

        List<NodeConfig> rows = nodeConfigRepository.findByVersionId(frozen);
        assertThat(rows).singleElement().satisfies(row -> {
            assertThat(row.getNodeType()).isEqualTo(NodeType.SQL_AGENT);
            assertThat(row.getSystemPromptDescription()).isNull();
            assertThat(row.getUserPromptDescription()).isNull();
        });
        assertThat(recovered).usingRecursiveComparison().isEqualTo(resolver.resolve(universeId, live));
    }

    private Long branchWithoutWiring(String name, LayerVersionStatus status) {
        LayerVersion branch = versionService.createBranchForUniverse(universeId, name, "t", "tester");
        nodeConfigRepository.deleteAll(nodeConfigRepository.findByVersionId(branch.getVersionId()));
        switch (status) {
            case PR_OPEN -> branch.openPullRequest(name, null, "tester", LocalDateTime.now());
            case MERGED -> branch.markMerged("tester");
            case CLOSED -> branch.close("tester");
            default -> { }
        }
        return versionRepository.save(branch).getVersionId();
    }

    /** 배선 행이 하나뿐이고 그 행의 prompt 칸이 비었다 — 뒤에 더해진 node 의 back-fill 과 빈 배선 치유가 함께 걸린다. */
    private Long branchWithOneUnwiredNode(String name, LayerVersionStatus status) {
        Long versionId = branchWithoutWiring(name, status);
        nodeConfigRepository.save(NodeConfig.builder()
                .universeId(universeId)
                .versionId(versionId)
                .nodeType(NodeType.SQL_AGENT)
                .contextName(NodeType.SQL_AGENT.getDefaultContextName())
                .build());
        return versionId;
    }
}
