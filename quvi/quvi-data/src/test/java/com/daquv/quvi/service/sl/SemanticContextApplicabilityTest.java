package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.dto.sl.SemanticContextListDto;
import com.daquv.quvi.entity.AgentCustomContextKind;
import com.daquv.quvi.entity.NodeConfig;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.service.agentcustomcontext.AgentCustomContextService;
import com.daquv.quvi.service.agent.NodeConfigEditService;
import com.daquv.quvi.service.agent.NodeContextView;
import com.daquv.quvi.service.agent.NodeContextViewService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — Semantic Context 를 등록하는 화면이 읽는 목록은 그 version 의 sqlAgent 가 그것을 받는지를 따로
 * 말한다: prompt 의 주입 자리, 그리고 Skill 에게만 필요한 {@code Skill} 도구 link. 판정은 Agent 화면의 sqlAgent
 * node 카드와 같다. 없으면 Skill 도구를 뺀 Branch 에서 켠 Skill 이 평범한 "켬" 으로 보이고 영영 실리지 않는다.
 *
 * Rule: ACC-I4
 */
class SemanticContextApplicabilityTest extends BaseSlIntegrationTest {

    @Autowired private SlVersionService versionService;
    @Autowired private AgentCustomContextService customContextService;
    @Autowired private SemanticContextQueryService queryService;
    @Autowired private NodeConfigEditService nodeConfigEditService;
    @Autowired private NodeContextViewService nodeContextViewService;
    @PersistenceContext private EntityManager em;

    private Long universeId;
    private Long branch;

    @BeforeEach
    void setUp() {
        UserFixtures.setAuthentication(UserFixtures.createAdminUser(), UserFixtures.OPERATOR_ROLES);
        universeId = universeIdFor(1);
        versionService.createVersionForUniverse(universeId, "init");
        branch = versionService.createBranchForUniverse(universeId, "sc-applies-" + suffix(), "sc", "tester")
                .getVersionId();
    }

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void theListSaysWhatTheSqlAgentNodeCardSays() {
        aSkill();

        SemanticContextListDto.Applicability applies = queryService.list(branch).applicability();

        NodeContextView.CustomContext card = nodeContextViewService.view(universeId, branch,
                NodeType.SQL_AGENT, null, null).customContext();
        assertThat(applies).isEqualTo(new SemanticContextListDto.Applicability(card.slot(), card.skillPull()));
    }

    @Test
    void unlinkingTheSkillToolIsNamedOnTheList() {
        aSkill();
        linkSkillTool(true);
        assertThat(queryService.list(branch).applicability().skillLinked()).isTrue();

        linkSkillTool(false);

        assertThat(queryService.list(branch).applicability().skillLinked()).isFalse();
    }

    private void aSkill() {
        customContextService.createUniverseForConsoleTrusted(AgentCustomContextKind.SKILL, "월별 매출 " + suffix(),
                "월별 매출을 볼 때", "본문", branch, null, Set.of(NodeType.SQL_AGENT), "tester");
        em.flush();
        em.clear();
    }

    private void linkSkillTool(boolean linked) {
        NodeConfig sqlAgent = nodeConfigEditService.ensure(universeId, branch, NodeType.SQL_AGENT);
        List<String> tools = new ArrayList<>(sqlAgent.getToolNameList().stream()
                .filter(n -> !ToolName.SKILL.matches(n)).toList());
        if (linked) tools.add(ToolName.SKILL.wire());
        sqlAgent.setToolNameList(tools);
        nodeConfigEditService.save(universeId, sqlAgent);
        em.flush();
        em.clear();
    }

    private static String suffix() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
