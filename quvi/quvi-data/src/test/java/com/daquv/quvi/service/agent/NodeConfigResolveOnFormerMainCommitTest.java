package com.daquv.quvi.service.agent;

import com.daquv.quvi.BaseUniverseIntegrationTest;
import com.daquv.quvi.config.bootstrap.SeedLoader;
import com.daquv.quvi.entity.NodeConfig;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.repository.NodeConfigRepository;
import com.daquv.quvi.service.sl.branch.SlBranchService;
import com.daquv.quvi.service.sl.SlVersionService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 배선 resolve 는 넘겨받은 versionId 의 배선을 읽는다. main 이 전진한 뒤 지난 main commit 을 짚은
 *          resolve 는 지금의 main 배선을 받지 않고, 지금의 main 을 짚으면 versionId 없이 부른 것과 같은 배선을 받는다.
 *
 * Rule: SV-C10
 */
class NodeConfigResolveOnFormerMainCommitTest extends BaseUniverseIntegrationTest {

    private static final String CURRENT_MAIN_MARKER = "current-main-only";

    @Autowired private NodeConfigResolver resolver;
    @Autowired private NodeConfigRepository nodeConfigRepository;
    @Autowired private SlVersionService versionService;
    @Autowired private SlBranchService branchService;
    @Autowired private SeedLoader seedLoader;

    @Test
    void aFormerMainCommitIsReadAsThatCommit() {
        Long universeId = universeIdFor(1);
        Long former = versionService.createVersionForUniverse(universeId, "init").getVersionId();
        seedLoader.seedInto(former);
        resolver.resolve(universeId, former);
        Long current = branchService.advanceMain(universeId, "advance", "tester").getVersionId();
        NodeConfig agent = nodeConfigRepository.findByVersionId(current).stream()
                .filter(nc -> nc.getNodeType() == NodeType.SQL_AGENT)
                .findFirst().orElseThrow();
        agent.setSystemPromptDescription(CURRENT_MAIN_MARKER);
        nodeConfigRepository.save(agent);

        assertThat(sqlAgentSystemPrompt(resolver.resolve(universeId, former))).isNotEqualTo(CURRENT_MAIN_MARKER);
        assertThat(sqlAgentSystemPrompt(resolver.resolve(universeId, current))).isEqualTo(CURRENT_MAIN_MARKER);
        assertThat(sqlAgentSystemPrompt(resolver.resolve(universeId, null))).isEqualTo(CURRENT_MAIN_MARKER);
    }

    private static String sqlAgentSystemPrompt(List<AgentStepConfig> steps) {
        return steps.stream()
                .filter(s -> s.getNodeType() == NodeType.SQL_AGENT)
                .findFirst().orElseThrow()
                .getSystemPromptDescription();
    }
}
