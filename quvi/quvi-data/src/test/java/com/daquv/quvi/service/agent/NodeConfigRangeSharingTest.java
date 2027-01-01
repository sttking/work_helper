package com.daquv.quvi.service.agent;

import com.daquv.quvi.BaseUniverseIntegrationTest;
import com.daquv.quvi.entity.NodeConfig;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.repository.NodeConfigRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.sl.SlVersionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — node 배선은 사람이 아니라 범위가 소유한다. 같은 범위를 보는 두 사용자는
 * 같은 배선을 받고, 한쪽에서 고친 배선이 다른 쪽에도 그대로 걸린다.
 *
 * <p>두 사람의 범위를 <b>배정에서</b> 푼다 — 배선 조회가 사람을 거치지 않는다는 것이 이 테스트의
 * 요지라, 범위 id 를 손으로 넘기면 그 경로를 건너뛴다.
 */
class NodeConfigRangeSharingTest extends BaseUniverseIntegrationTest {

    @Autowired private NodeConfigResolver nodeConfigResolver;
    @Autowired private NodeConfigRepository nodeConfigRepository;
    @Autowired private UserRepository quviUserRepository;
    @Autowired private SettingService settingService;
    @Autowired private SlVersionService versionService;

    private Long first;
    private Long second;
    private Long main;

    @BeforeEach
    void twoUsersInOneRange() {
        Long range = universeIdFor(1);
        main = versionService.createVersionForUniverse(range, "init").getVersionId();
        first = settingService.universeIdOf(standOn("range-a", range));
        second = settingService.universeIdOf(standOn("range-b", range));
        nodeConfigResolver.evictCache(range);
    }

    private String standOn(String userId, Long universeId) {
        User user = User.builder().userId(userId).userNm(userId).build();
        user.assignUniverse(universeId);
        quviUserRepository.saveAndFlush(user);
        return userId;
    }

    @Test
    void bothUsersSeeTheSameRows() {
        nodeConfigResolver.resolve(first);

        List<NodeConfig> forA = nodeConfigResolver.configsOf(first, main);
        List<NodeConfig> forB = nodeConfigResolver.configsOf(second, main);

        assertThat(forA).isNotEmpty();
        assertThat(forB).extracting(NodeConfig::getId)
                .containsExactlyInAnyOrderElementsOf(forA.stream().map(NodeConfig::getId).toList());
    }

    /** 한 사람의 편집이 그 범위 전체에 걸린다 — 배선은 사람마다 갈리지 않는다. */
    @Test
    void anEditByOneUserIsSeenByTheOther() {
        nodeConfigResolver.resolve(first);
        NodeConfig compact = nodeConfigResolver.configOf(first, main, NodeType.CONTEXT_COMPACT)
                .orElseThrow();
        compact.setSystemPromptDescription("범위가 정한 설명");
        nodeConfigRepository.save(compact);

        assertThat(nodeConfigResolver.configOf(second, main, NodeType.CONTEXT_COMPACT))
                .get()
                .extracting(NodeConfig::getSystemPromptDescription)
                .isEqualTo("범위가 정한 설명");
    }

    /** 시드는 범위당 한 벌이다 — 두 번째 사용자가 자기 몫을 새로 만들지 않는다. */
    @Test
    void theSecondUserDoesNotGetASecondSeeding() {
        nodeConfigResolver.resolve(first);
        int afterFirst = nodeConfigRepository.findAllRowsByUniverseId(universeIdFor(1)).size();

        nodeConfigResolver.resolve(second);

        assertThat(nodeConfigRepository.findAllRowsByUniverseId(universeIdFor(1))).hasSize(afterFirst);
    }
}
