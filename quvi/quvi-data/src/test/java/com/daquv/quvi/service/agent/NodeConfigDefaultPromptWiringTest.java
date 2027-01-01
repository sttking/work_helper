package com.daquv.quvi.service.agent;

import com.daquv.quvi.BaseUniverseIntegrationTest;
import com.daquv.quvi.config.bootstrap.SeedLoader;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.NodeConfig;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.PromptMain;
import com.daquv.quvi.repository.NodeConfigRepository;
import com.daquv.quvi.repository.PromptMainRepository;
import com.daquv.quvi.service.prompt.PromptContentHelper;
import com.daquv.quvi.service.sl.SlVersionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 2026-09-22 PoC 의 새 universe 에서 agent 가 "시스템 프롬프트가 설정되지
 * 않았습니다" 로 섰다. 표준 프롬프트는 전부 심겨 있었지만 node 행의 system/user description 이 시드에서
 * 비어 태어나(2026-05-28 이후 모든 새 범위가 그랬다), 운영자가 node 마다 손으로 고르기 전까지 어느 node 도
 * 프롬프트를 받지 못했다. 옛 초기화기가 들고 있던 node 별 배선표가 quvi_node_config 로 넘어오며 빠진 것.
 *
 * Rule: CTX-A3, CTX-C8, PL-A4, PL-C1, PL-I6c
 */
public class NodeConfigDefaultPromptWiringTest extends BaseUniverseIntegrationTest {

    @Autowired private NodeConfigResolver nodeConfigResolver;
    @Autowired private NodeConfigRepository nodeConfigRepository;
    @Autowired private SlVersionService versionService;
    @Autowired private SeedLoader seedLoader;

    @Autowired private PromptMainRepository promptMainRepository;
    @Autowired private PromptContentHelper promptContentHelper;

    private Long universeId;
    private Long mainVersionId;

    @BeforeEach
    void seedStandardPrompts() {
        universeId = universeIdFor(1);
        LayerVersion main = versionService.createVersionForUniverse(universeId, "init");
        mainVersionId = main.getVersionId();
        seedLoader.seedInto(main.getVersionId());
        nodeConfigResolver.evictCache(universeId);
    }

    @Test
    public void aFreshRangeIsBornWiredToTheStandardPrompts() {
        List<AgentStepConfig> steps = nodeConfigResolver.resolve(universeId);
        Map<NodeType, AgentStepConfig> byType = steps.stream()
                .collect(Collectors.toMap(AgentStepConfig::getNodeType, Function.identity()));

        assertThat(byType.get(NodeType.QUVI_BOT).getSystemPromptContent())
                .as("quvi_bot 은 system 하나만 있다 — 그것이 system 자리에 걸린다").isNotBlank();
        assertThat(byType.get(NodeType.SQL_AGENT).getSystemPromptContent()).isNotBlank();
        assertThat(byType.get(NodeType.SQL_AGENT).getPromptContent())
                .as("sql_agent 의 user 변형 둘 중 node 가 댄 seed - user.gettable").isNotBlank();
        assertThat(byType.get(NodeType.CONTEXT_COMPACT).getSystemPromptContent()).isNotBlank();
        assertThat(byType.get(NodeType.CONTEXT_COMPACT).getPromptContent()).isNotBlank();

        NodeConfig sqlAgent = rowOf(NodeType.SQL_AGENT);
        assertThat(sqlAgent.getUserPromptDescription()).isEqualTo("seed - user.gettable");
    }

    @Test
    public void anExistingRangeWhoseRowsWereBornUnwiredIsHealedOnResolve() {
        // given — 시드가 배선을 비우던 시절의 행: contextName 만 있고 description 은 둘 다 null
        nodeConfigRepository.save(NodeConfig.builder()
                .universeId(universeId)
                .nodeType(NodeType.QUVI_BOT)
                .contextName(NodeType.QUVI_BOT.getDefaultContextName())
                .build());
        // and — 운영자가 한쪽만 정해 둔 행: 손대지 않아야 한다
        NodeConfig operatorChoice = NodeConfig.builder()
                .universeId(universeId)
                .nodeType(NodeType.CONTEXT_COMPACT)
                .contextName(NodeType.CONTEXT_COMPACT.getDefaultContextName())
                .build();
        operatorChoice.setSystemPromptDescription("seed - system");
        nodeConfigRepository.save(operatorChoice);
        nodeConfigResolver.evictCache(universeId);

        // when
        nodeConfigResolver.resolve(universeId);

        // then
        assertThat(rowOf(NodeType.QUVI_BOT).getSystemPromptDescription()).isEqualTo("seed - system");
        NodeConfig compact = rowOf(NodeType.CONTEXT_COMPACT);
        assertThat(compact.getSystemPromptDescription()).isEqualTo("seed - system");
        assertThat(compact.getUserPromptDescription()).isNull();
    }

    /**
     * node 배선은 Universe 하나라 version 보다 앞서 간다 — 표준 prompt 를 seed 이름으로 옮기기 전의 커밋으로 main 을
     * 되돌리면 그 커밋에는 옛 이름만 있다. 그때 node 는 같은 표준 prompt 의 옛 이름을 읽는다.
     */
    @Test
    public void aStandardPromptMissingUnderItsSeedNameIsReadUnderItsOldName() {
        nodeConfigResolver.resolve(universeId);   // node 가 seed 이름으로 배선돼 태어난다
        PromptMain seeded = promptMainRepository.findByVersionIdAndPromptNameAndDescription(
                mainVersionId, "quvi_bot", "seed - system").orElseThrow();
        seeded.setDescription("system");          // 옮기기 전 커밋의 모습
        promptMainRepository.saveAndFlush(seeded);
        promptContentHelper.write(seeded.getId(), "옛 이름의 표준 지시");
        nodeConfigResolver.evictCache(universeId);

        AgentStepConfig agentStep = nodeConfigResolver.resolve(universeId).stream()
                .filter(step -> step.getNodeType() == NodeType.QUVI_BOT).findFirst().orElseThrow();

        assertThat(rowOf(NodeType.QUVI_BOT).getSystemPromptDescription()).isEqualTo("seed - system");
        assertThat(agentStep.getSystemPromptContent()).isEqualTo("옛 이름의 표준 지시");
    }

    private NodeConfig rowOf(NodeType type) {
        return nodeConfigRepository.findAllRowsByUniverseId(universeId).stream()
                .filter(nc -> nc.getNodeType() == type).findFirst().orElseThrow();
    }
}
