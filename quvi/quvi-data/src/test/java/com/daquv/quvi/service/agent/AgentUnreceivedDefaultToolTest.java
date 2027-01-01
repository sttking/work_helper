package com.daquv.quvi.service.agent;

import com.daquv.quvi.BaseUniverseIntegrationTest;
import com.daquv.quvi.entity.NodeConfig;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.PromptStatus;
import com.daquv.quvi.entity.ToolMain;
import com.daquv.quvi.repository.ToolMainRepository;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.tool.ToolService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — where a node's wiring is edited, a tool the product puts on that node by default but the node does
 * not have is marked as a state, not a fault, with what turning it on does (on the agent: also its MCP surface). A node made
 * before the tool shipped keeps its wiring, so without the mark an operator cannot tell the tool is missing. A tool
 * the agent already receives by standing with a linked one is not marked, and a turned-on tool carries no mark.
 *
 * Rule: PL-I7d
 */
class AgentUnreceivedDefaultToolTest extends BaseUniverseIntegrationTest {

    @Autowired private NodeEditorService nodeEditorService;
    @Autowired private NodeConfigEditService nodeConfigEditService;
    @Autowired private NodeConfigResolver nodeConfigResolver;
    @Autowired private SlVersionService versionService;
    @Autowired private ToolMainRepository toolMainRepository;
    @Autowired private ToolService toolService;

    private Long universeId;
    private Long branchId;

    @BeforeEach
    void anAgentWiredBeforeNewToolsShipped() {
        universeId = universeIdFor(1);
        versionService.createVersionForUniverse(universeId, "init");
        nodeConfigResolver.resolve(universeId);
        branchId = versionService.createBranchForUniverse(universeId, "wiring", "edit wiring", "tester")
                .getVersionId();
        List<String> active = toolService.activeToolNames(branchId);
        for (String name : List.of("CreateBranch", "ReadVersions", "GetLog")) {
            if (!active.contains(name)) {
                toolMainRepository.save(ToolMain.builder().versionId(branchId).toolName(name)
                        .description("d").parameters("{}").status(PromptStatus.ACTIVE).build());
            }
        }
        NodeConfig bot = nodeConfigEditService.configOf(universeId, branchId, NodeType.QUVI_BOT).orElseThrow();
        bot.setToolNameList(List.of("CreateBranch"));
        nodeConfigEditService.save(universeId, bot);
    }

    @Test
    void anOffProductDefaultIsMarkedAsState_aStandingOrTurnedOnToolIsNot() {
        Map<String, ToolChoiceView> tools = nodeEditorService.editor(universeId, branchId, NodeType.QUVI_BOT)
                .tools().stream().collect(Collectors.toMap(ToolChoiceView::name, Function.identity()));

        // 필수 도구(requiredIn)도, 링크된 도구의 짝(standsWith)도 아닌 기본 도구여야 한다 — 그 둘은 늘 받는 것으로 그려진다.
        ToolChoiceView missing = tools.get("GetLog");
        assertThat(missing.on()).isFalse();
        assertThat(missing.stateTag()).isTrue();
        assertThat(missing.tag()).isNotBlank();
        assertThat(missing.hint()).contains("MCP surface");

        assertThat(tools.get("ReadVersions").tag()).isEmpty();
        assertThat(tools.get("ReadVersions").stateTag()).isFalse();
        assertThat(tools.get("CreateBranch").on()).isTrue();
        assertThat(tools.get("CreateBranch").tag()).isEmpty();
    }
}
