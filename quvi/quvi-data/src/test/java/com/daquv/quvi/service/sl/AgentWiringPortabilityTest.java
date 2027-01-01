package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.io.SlExportImportService;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.NodeConfig;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.PromptStatus;
import com.daquv.quvi.entity.ToolMain;
import com.daquv.quvi.repository.ToolMainRepository;
import com.daquv.quvi.service.agent.NodeConfigEditService;
import com.daquv.quvi.service.agent.NodeConfigResolver;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — node 배선은 Global 파일의 {@code pipelineNodes} 로 그 version 의 값 그대로 나가고, 다른 Branch 로
 * 들이면 그 Branch 의 같은 node 가 같은 배선이 된다. 그 block 이 없는 옛 파일은 Branch 가 fork 로 받은 배선을 그대로
 * 둔다. main 은 어느 경우에도 그대로다.
 *
 * Rule: SV-A8
 */
class AgentWiringPortabilityTest extends BaseSlIntegrationTest {

    private static final Integer DB_CONN_ID = 1;

    @Autowired private SlVersionService versionService;
    @Autowired private SlExportImportService exportImportService;
    @Autowired private NodeConfigResolver nodeConfigResolver;
    @Autowired private NodeConfigEditService nodeConfigEditService;
    @Autowired private ToolMainRepository toolMainRepository;

    @Test
    void exportedNodeWiringImportedIntoAnotherBranchIsTheSame() {
        Long universeId = universeIdFor(DB_CONN_ID);
        Long mainId = versionService.createVersionForUniverse(universeId, "init").getVersionId();
        nodeConfigResolver.resolve(universeId);
        List<String> mainTools = sqlAgentOn(universeId, mainId).getToolNameList();

        Long from = branch(universeId);
        Long to = branch(universeId);
        // 들이는 쪽에 살아 있는 도구여야 한다 — 그 밖의 이름은 import 가 경고와 함께 버린다.
        String onlyThis = ToolName.GET_TABLE_SCHEMA.wire();
        toolMainRepository.save(ToolMain.builder().versionId(to).toolName(onlyThis)
                .description("d").parameters("{}").status(PromptStatus.ACTIVE).build());
        NodeConfig edited = sqlAgentOn(universeId, from);
        edited.setToolNameList(List.of(onlyThis));
        edited.setNodeOverride("{\"maxIterations\":7}");
        nodeConfigEditService.save(universeId, edited);

        Map<String, Object> exported = exportImportService.exportVersion(from, ExportScope.GLOBAL);
        exportImportService.mergeImport(to, exported, ExportScope.GLOBAL);

        NodeConfig imported = sqlAgentOn(universeId, to);
        assertThat(imported.getToolNameList()).containsExactly(onlyThis);
        assertThat(imported.getNodeOverride()).isEqualTo("{\"maxIterations\":7}");
        assertThat(sqlAgentOn(universeId, mainId).getToolNameList()).as("main 은 그대로다").isEqualTo(mainTools);
    }

    @Test
    void aFileWithoutNodeWiringLeavesTheBranchsForkedWiring() {
        Long universeId = universeIdFor(DB_CONN_ID);
        versionService.createVersionForUniverse(universeId, "init");
        nodeConfigResolver.resolve(universeId);
        Long target = branch(universeId);
        NodeConfig edited = sqlAgentOn(universeId, target);
        edited.setToolNameList(List.of("KeepMe"));
        nodeConfigEditService.save(universeId, edited);

        exportImportService.mergeImport(target, new LinkedHashMap<>(), ExportScope.GLOBAL);

        assertThat(sqlAgentOn(universeId, target).getToolNameList()).containsExactly("KeepMe");
    }

    private Long branch(Long universeId) {
        LayerVersion b = versionService.createBranchForUniverse(universeId,
                "wire-" + UUID.randomUUID().toString().substring(0, 6), "w", "tester");
        return b.getVersionId();
    }

    private NodeConfig sqlAgentOn(Long universeId, Long versionId) {
        return nodeConfigEditService.configOf(universeId, versionId, NodeType.SQL_AGENT).orElseThrow();
    }
}
