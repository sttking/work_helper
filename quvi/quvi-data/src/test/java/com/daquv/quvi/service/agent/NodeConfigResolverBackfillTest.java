package com.daquv.quvi.service.agent;

import com.daquv.quvi.BaseUniverseIntegrationTest;
import com.daquv.quvi.entity.NodeConfig;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.repository.NodeConfigRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 2026-06-22 기존(비어있지 않은) setting에 마이그레이션/시드 이후 추가된
 * non-optional NodeConfig 부재로 프롬프트 미매핑/node throw 회귀. (대표 사례: NODATA_RESPONDENT
 * 프롬프트가 어떤 NodeConfig에도 안 걸려 no-data 응답 node 가 조용히 skip되던 버그.) 누락 node 는
 * 런타임 back-fill 의 손-관리 allowlist(CONTEXT_COMPACT 등 몇 개)에만 의존했는데, 0건이 아닌
 * 기존 setting은 DefaultNodeConfigSeeder가 못 채우므로 첫 resolve 시 모든 non-optional node 의
 * 부재를 self-heal 해야 한다.
 *
 * Rule: PL-A1, PL-C1, PL-I6b, PL-I7
 */
public class NodeConfigResolverBackfillTest extends BaseUniverseIntegrationTest {

    @Autowired
    private NodeConfigResolver nodeConfigResolver;

    @Autowired
    private NodeConfigRepository nodeConfigRepository;

    @org.junit.jupiter.api.BeforeEach
    void openMainVersion() {
        // Agent 해석은 setting 의 Universe 의 active main 을 본다 — 그 커밋이 있어야 한다.
        versionServiceForSetup.createVersionForUniverse(universeIdFor(1), "init");
    }

    @org.springframework.beans.factory.annotation.Autowired
    private com.daquv.quvi.service.sl.SlVersionService versionServiceForSetup;

    @Test
    public void resolve_existingRangeMissingNonOptionalNodes_backfillsThemInsteadOfLeavingUnmapped() {
        // given — NodeConfig 가 1건이라도 있는 "기존" 범위 (DefaultNodeConfigSeeder 우회).
        //         QUVI_BOT / CONTEXT_COMPACT 등 다른 non-optional node 는 누락.
        Long universeId = universeIdFor(1);
        nodeConfigRepository.save(NodeConfig.builder()
                .universeId(universeId)
                .nodeType(NodeType.SQL_AGENT)
                .contextName(NodeType.SQL_AGENT.getDefaultContextName())
                .build());
        nodeConfigResolver.evictCache(universeId);

        // when
        List<AgentStepConfig> steps = nodeConfigResolver.resolve(universeId);
        Set<NodeType> resolved = steps.stream()
                .map(AgentStepConfig::getNodeType)
                .collect(Collectors.toSet());

        // then — 누락됐던 non-optional node 가 back-fill 되어 resolve 결과에 포함
        assertThat(resolved).contains(
                NodeType.QUVI_BOT,
                NodeType.CONTEXT_COMPACT);

        // and — back-fill 된 node 의 mapping 대상(contextName)이 default 로 채워져 프롬프트가 걸린다
        NodeConfig bot = nodeConfigRepository.findAllRowsByUniverseId(universeId).stream()
                .filter(nc -> nc.getNodeType() == NodeType.QUVI_BOT)
                .findFirst().orElseThrow();
        assertThat(bot.getContextName())
                .isEqualTo(NodeType.QUVI_BOT.getDefaultContextName());

        // and — optional node(SCHEMA_LINKING/LABEL)는 opt-in 보존
        assertThat(resolved).doesNotContain(
                NodeType.SCHEMA_LINKING,
                NodeType.LABEL);
    }

    /**
     * 2026-11-09 preview: non-optional node 를 더한 뒤 첫 resolve 를 읽기 전용 화면이 맡자 back-fill 저장이 sequence 에서 깨져
     * 500 이 났다. 읽기 전용 트랜잭션에서는 메모리에서만 채우고 저장하지 않는다.
     */
    @Test
    @org.springframework.transaction.annotation.Transactional(readOnly = true)
    public void resolve_insideAReadOnlyTransaction_fillsMissingNodesInMemoryWithoutSaving() {
        Long universeId = universeIdFor(1);
        nodeConfigRepository.saveAndFlush(NodeConfig.builder()
                .universeId(universeId)
                .nodeType(NodeType.SQL_AGENT)
                .contextName(NodeType.SQL_AGENT.getDefaultContextName())
                .build());
        nodeConfigResolver.evictCache(universeId);

        Set<NodeType> resolved = nodeConfigResolver.resolve(universeId).stream()
                .map(AgentStepConfig::getNodeType)
                .collect(Collectors.toSet());

        assertThat(resolved).contains(NodeType.QUVI_BOT, NodeType.CONTEXT_COMPACT);
        assertThat(nodeConfigRepository.findAllRowsByUniverseId(universeId))
                .extracting(NodeConfig::getNodeType)
                .doesNotContain(NodeType.QUVI_BOT, NodeType.CONTEXT_COMPACT);
    }
}
