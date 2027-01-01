package com.daquv.quvi.service.tool;

import com.daquv.quvi.BaseUniverseIntegrationTest;
import com.daquv.quvi.entity.NodeConfig;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.PromptStatus;
import com.daquv.quvi.entity.ToolMain;
import com.daquv.quvi.repository.NodeConfigRepository;
import com.daquv.quvi.repository.ToolMainRepository;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.service.sl.SlVersionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 2026-08-03·08-05 에 은퇴한 InspectGoogleSheet·RegisterOrigin 의 이름이 22개
 * node 설정에 그대로 남아 실행 때마다 해석 실패 경고를 찍던 건. 은퇴가 참조까지 뗀다는 것을 잠근다.
 */
public class ToolRetirementUnlinksNodeReferencesTest extends BaseUniverseIntegrationTest {

    private static final Integer DB_CONN_ID = 1;

    @Autowired private SlVersionService versionService;

    /** 도구 편집은 Branch 에서만 된다 — active main 은 쓰기 게이트가 막는다. */
    private Long versionId;
    private Long universeId;

    @BeforeEach
    void openBranch() {
        universeId = universeIdFor(DB_CONN_ID);
        versionService.createVersionForUniverse(universeId, "init");
        LayerVersion branch = versionService.createBranchForUniverse(
                universeId, "tool-retire", "retire tools", "tester");
        versionId = branch.getVersionId();
    }

    @Autowired private ToolManagementService toolManagementService;
    @Autowired private ToolMainRepository toolMainRepository;
    @Autowired private NodeConfigRepository nodeConfigRepository;

    @Test
    public void deleteTool_nameLinkedToNodes_unlinksItAndLeavesSiblingsIntact() {
        ToolMain retiring = toolMainRepository.save(tool("RetiringTool"));
        saveNode(NodeType.PROSPECTOR, List.of("SurvivingTool", "RetiringTool"));

        toolManagementService.deleteTool(retiring.getId(), versionId);

        assertThat(toolNamesOf(NodeType.PROSPECTOR))
                .containsExactly("SurvivingTool");
    }

    private List<String> toolNamesOf(NodeType nodeType) {
        return nodeConfigRepository.findByVersionIdAndNodeType(versionId, nodeType)
                .orElseThrow()
                .getToolNameList();
    }

    private void saveNode(NodeType nodeType, List<String> toolNames) {
        NodeConfig nc = NodeConfig.builder()
                .universeId(universeId)
                .versionId(versionId)
                .nodeType(nodeType)
                .contextName(nodeType.getDefaultContextName())
                .build();
        nc.setToolNameList(toolNames);
        nodeConfigRepository.save(nc);
    }

    private ToolMain tool(String name) {
        return ToolMain.builder()
                .versionId(versionId)
                .toolName(name)
                .description(name)
                .parameters("{\"type\":\"object\",\"properties\":{}}")
                .status(PromptStatus.ACTIVE)
                .build();
    }
}
