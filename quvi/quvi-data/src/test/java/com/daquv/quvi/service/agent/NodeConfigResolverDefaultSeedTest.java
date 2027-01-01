package com.daquv.quvi.service.agent;

import com.daquv.quvi.BaseUniverseIntegrationTest;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.repository.NodeConfigRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 2026-05-28 NodeConfig 0건인 곳에서 /pipeline NL2SQL resolve 가
 * "NodeConfig가 없습니다" 로 터지던 회귀. NodeConfig 리팩터 이후 빈 쪽의 default 시드 경로가 없어,
 * 마이그레이션 이후 새로 생긴 것의 resolve(=/pipeline·런타임 실행 공통)가 전부 실패했다.
 * 배선이 0건인 범위는 enum 기준 default 를 자동 시드해야 한다.
 *
 * Rule: PL-A1, PL-C1, PL-I6, PL-I7, PL-I10
 */
public class NodeConfigResolverDefaultSeedTest extends BaseUniverseIntegrationTest {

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
    public void resolve_freshRangeWithNoNodeConfig_seedsDefaultsInsteadOfThrowing() {
        // given — NodeConfig 가 0건인 새 범위
        Long universeId = universeIdFor(1);
        nodeConfigResolver.evictCache(universeId);
        assertThat(nodeConfigRepository.findAllRowsByUniverseId(universeId)).isEmpty();

        // when
        List<AgentStepConfig> steps = nodeConfigResolver.resolve(universeId);

        // then — throw 대신 default 집합 시드
        assertThat(steps).isNotEmpty();
        Set<NodeType> seeded = steps.stream()
                .map(AgentStepConfig::getNodeType)
                .collect(Collectors.toSet());
        assertThat(seeded).contains(NodeType.SQL_AGENT, NodeType.QUVI_BOT);
        // optional node(SCHEMA_LINKING / LABEL)는 /pipeline toggle opt-in — 시드하지 않음.
        assertThat(seeded).doesNotContain(
                NodeType.SCHEMA_LINKING,
                NodeType.LABEL);
    }

    @Test
    public void resolve_reCreatingAMissingProspector_writesItsDefaultLoopCapValue() {
        Long universeId = universeIdFor(1);
        nodeConfigResolver.evictCache(universeId);
        nodeConfigResolver.resolve(universeId);
        nodeConfigRepository.findAllRowsByUniverseId(universeId).stream()
                .filter(nc -> nc.getNodeType() == NodeType.PROSPECTOR)
                .forEach(nodeConfigRepository::delete);
        nodeConfigRepository.flush();
        nodeConfigResolver.evictCache(universeId);

        nodeConfigResolver.resolve(universeId);

        // 시드 뒤에 태어난 행은 빈 상한 칸을 들지 않는다 — 설정에서 그 수가 보여야 한다.
        assertThat(nodeConfigRepository.findAllRowsByUniverseId(universeId))
                .filteredOn(nc -> nc.getNodeType() == NodeType.PROSPECTOR).singleElement()
                .satisfies(nc -> assertThat(nc.getNodeOverride())
                        .isEqualTo(DefaultNodeConfigSeeder.defaultOverrideJson(NodeType.PROSPECTOR)));
    }
}
