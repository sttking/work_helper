package com.daquv.quvi.service.tool;

import com.daquv.quvi.config.bootstrap.SeedManifest;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.service.agentcustomcontext.CustomContextNodes;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 도구의 기본 배치는 pipeline 이 아니라 node 단위로 seed 에 선언되고, 설정 화면이
 * 도구를 묶는 머리는 seed 도구 전부에 있다. 질의 agent 에서
 * skill 을 당길 수 있는 node 는 전부 Skill 을 기본으로 받는다 — 등록은 그 node 를 고른 skill 을 받아 주므로, 기본 배선에
 * 없으면 그 node 에는 목록이 서지 않는다. seed manifest 의 defaultIn·residentIn 이 없는 node 나 도구를 싣지 않는 node 를
 * 가리키면 기동이 멈춘다 — 조용히 무시되면 오타가 Resident 도구를 말없이 Deferred 로 바꾼다. requiredIn 은 그 node 의
 * defaultIn 안에서만 선다 — 새 node 가 받지 않는 도구를 끌 수 없게 하면 처음 만든 배선과 실행이 받는 배선이 갈린다.
 *
 * Rule: PL-I12
 */
class NativeToolDefaultsTest {

    private final NativeToolDefaults defaults = new NativeToolDefaults();

    @Test
    void everySeedTool_declaresACategory() {
        assertThat(SeedManifest.readSeededToolNames())
                .allSatisfy(name -> assertThat(defaults.categoryOf(name))
                        .as(name).isNotEqualTo(NativeToolDefaults.OTHER_CATEGORY));
    }

    @Test
    void everyQueryNodeThatCanPullSkills_getsSkillByDefault() {
        assertThat(CustomContextNodes.consuming(AgentType.NL2SQL))
                .filteredOn(NodeType::isToolCalling)
                .allSatisfy(node -> assertThat(defaults.isDefaultIn("Skill", node)).as("%s", node).isTrue());
    }

    @Test
    void unknownAndMcpNames_fallIntoTheirOwnGroups_andAttachNowhereByDefault() {
        assertThat(defaults.categoryOf("OperatorMadeTool")).isEqualTo(NativeToolDefaults.OTHER_CATEGORY);
        assertThat(defaults.categoryOf("sheetsrv__readRange")).isEqualTo(NativeToolDefaults.MCP_CATEGORY);
        assertThat(defaults.isDefaultIn("OperatorMadeTool", NodeType.QUVI_BOT)).isFalse();
    }

    @Test
    void defaultInNamingANodeThatCarriesNoTools_isRejected() {
        assertThatThrownBy(() -> new NativeToolDefaults(
                Map.of("SomeTool", List.of(NodeType.LABEL.name())), Map.of(), Map.of()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("LABEL");
    }

    @Test
    void defaultInNamingANodeWithoutTheHandler_isRejected() {
        assertThatThrownBy(() -> new NativeToolDefaults(
                Map.of("DeleteClip", List.of(NodeType.QUVI_BOT.name())), Map.of(), Map.of()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("no handler");
    }

    @Test
    void residentInNamingANodeThatCarriesNoTools_isRejected() {
        assertThatThrownBy(() -> new NativeToolDefaults(Map.of(), Map.of(),
                Map.of("SomeTool", List.of(NodeType.LABEL.name()))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("residentIn")
                .hasMessageContaining("LABEL");
    }

    @Test
    void residentInNamingAnUnknownNode_isRejected() {
        assertThatThrownBy(() -> new NativeToolDefaults(Map.of(), Map.of(),
                Map.of("SomeTool", List.of("NO_SUCH_NODE"))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("NO_SUCH_NODE");
    }

    @Test
    void requiredInOutsideTheNodesDefaultIn_isRejected() {
        assertThatThrownBy(() -> new NativeToolDefaults(Map.of(), Map.of(), Map.of(),
                Map.of("ExecuteSql", List.of(NodeType.SQL_AGENT.name()))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("requiredIn");
    }

    @Test
    void aRequiredToolIsAddedAfterTheWiringOnlyWhereItIsActive() {
        assertThat(defaults.withRequired(NodeType.SQL_AGENT, List.of("GetTableSchema"),
                List.of("GetTableSchema", "ExecuteSql")))
                .containsExactly("GetTableSchema", "ExecuteSql");
        assertThat(defaults.withRequired(NodeType.SQL_AGENT, List.of("executesql"), List.of("ExecuteSql")))
                .containsExactly("executesql");
        assertThat(defaults.withRequired(NodeType.SQL_AGENT, List.of(), List.of("GetTableSchema"))).isEmpty();
        assertThat(defaults.withRequired(NodeType.ORCHESTRATOR, List.of(), List.of("ExecuteSql"))).isEmpty();
    }

    @Test
    void theSettingAndOperationPairs_areRequiredOnTheAgent_soAnOlderStoredWiringStillGetsThem() {
        for (String tool : List.of("ReadResources", "EditResources", "ReadQuFeed", "EditQuFeed", "ReadPipelines",
                "EditPipelines", "ReadUniverses", "EditUniverses", "ReadIssues", "EditIssues", "ReadInquiryPurposes")) {
            assertThat(defaults.isRequiredIn(tool, NodeType.QUVI_BOT)).as(tool).isTrue();
        }
        assertThat(defaults.withRequired(NodeType.QUVI_BOT, List.of("addExpression"),
                List.of("addExpression", "ReadResources", "EditResources")))
                .containsExactly("addExpression", "ReadResources", "EditResources");
    }
}
