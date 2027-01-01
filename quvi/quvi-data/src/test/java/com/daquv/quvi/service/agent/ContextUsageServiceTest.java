package com.daquv.quvi.service.agent;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.NodeConfig;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.PromptMain;
import com.daquv.quvi.repository.NodeConfigRepository;
import com.daquv.quvi.repository.PromptMainRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: refactor-safety — "이 전역 자산을 이 범위의 어느 node 가 쓰나" 화면 표시의 입력→출력 회귀
 * 신호. 사용처 판정이 NodeConfigResolver 의 resolve 규칙(런타임에 실제로 먹는 링크만)에서 밀리면
 * 화면이 안전 신호를 거꾸로 준다 — 쓰이는 자산을 "사용처 없음"으로, 또는 그 반대로 표시한다.
 */
public class ContextUsageServiceTest extends BaseIntegrationTest {

    /** 사용처 판정은 version 을 보지 않는다 — 행이 어느 version 에 있든 답이 같다. */
    private static final Long VERSION = 7001L;

    private static final Long UNIVERSE = 7101L;
    private static final Long OTHER_VERSION = 7192L;

    @Autowired
    private ContextUsageService contextUsageService;

    @Autowired
    private NodeConfigRepository nodeConfigRepository;

    @Autowired
    private PromptMainRepository promptMainRepository;

    @Test
    public void findPromptUsage_matchesUserAndSystemSlot() {
        // given — 같은 prompt 를 user 슬롯으로 쓰는 node 와 system 슬롯으로 쓰는 node,
        //         그리고 이름은 같지만 description 이 다른 prompt 를 쓰는 node(사용처 아님).
        PromptMain prompt = promptMainRepository.save(PromptMain.builder()
                .versionId(VERSION).promptName("ctx_usage_prompt").description("system").build());

        nodeConfigRepository.save(NodeConfig.builder().universeId(UNIVERSE).versionId(VERSION)
                .nodeType(NodeType.LABEL)
                .contextName("ctx_usage_prompt").userPromptDescription("system").build());
        nodeConfigRepository.save(NodeConfig.builder().universeId(UNIVERSE).versionId(VERSION)
                .nodeType(NodeType.SQL_AGENT)
                .contextName("ctx_usage_prompt").systemPromptDescription("system").build());
        nodeConfigRepository.save(NodeConfig.builder().universeId(UNIVERSE).versionId(VERSION)
                .nodeType(NodeType.PROSPECTOR)
                .contextName("ctx_usage_prompt").userPromptDescription("user").build());

        assertThat(contextUsageService.findPromptUsage(prompt.getId(), VERSION))
                .containsExactly(NodeType.LABEL, NodeType.SQL_AGENT);
    }

    /**
     * 다른 version 의 배선은 사용처가 아니다. node_config 가 정의를 이름으로 가리키고 이름이 같은
     * 정의가 version 마다 따로 있어서, 그쪽은 자기 사본을 읽는다 — 여기 편집이 닿지 않는다.
     */
    @Test
    public void findPromptUsage_excludesOtherVersions() {
        PromptMain prompt = promptMainRepository.save(PromptMain.builder()
                .versionId(VERSION).promptName("ctx_usage_scoped").description("system").build());

        nodeConfigRepository.save(NodeConfig.builder().universeId(UNIVERSE).versionId(VERSION)
                .nodeType(NodeType.LABEL)
                .contextName("ctx_usage_scoped").userPromptDescription("system").build());
        nodeConfigRepository.save(NodeConfig.builder().universeId(UNIVERSE).versionId(OTHER_VERSION)
                .nodeType(NodeType.SQL_AGENT)
                .contextName("ctx_usage_scoped").userPromptDescription("system").build());

        assertThat(contextUsageService.findPromptUsage(prompt.getId(), VERSION))
                .containsExactly(NodeType.LABEL);
    }

    /** version 을 모르면 사용처를 세지 않는다 — 전 배포를 훑어 거짓 경고를 내는 대신 빈 목록이다. */
    @Test
    public void findPromptUsage_withoutUniverse_isEmpty() {
        PromptMain prompt = promptMainRepository.save(PromptMain.builder()
                .versionId(VERSION).promptName("ctx_usage_unscoped").description("system").build());
        nodeConfigRepository.save(NodeConfig.builder().universeId(UNIVERSE).versionId(VERSION)
                .nodeType(NodeType.LABEL)
                .contextName("ctx_usage_unscoped").userPromptDescription("system").build());

        assertThat(contextUsageService.findPromptUsage(prompt.getId(), null)).isEmpty();
    }
}
