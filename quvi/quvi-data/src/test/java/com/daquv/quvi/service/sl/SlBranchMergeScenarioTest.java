package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.branch.SlMergeService;
import com.daquv.quvi.BaseUniverseIntegrationTest;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.PromptStatus;
import com.daquv.quvi.entity.ResponseFormatMain;
import com.daquv.quvi.entity.ToolMain;
import com.daquv.quvi.repository.ResponseFormatMainRepository;
import com.daquv.quvi.repository.ToolMainRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — Branch 에서 고친 tool·response format 이 merge 로 새 main 커밋에 그대로 실린다.
 *
 * <p>이 셋은 version 마다 자기 행을 갖는다 — Branch 편집은 그 Branch versionId 의 행을 고치는 것이고,
 * merge 는 그 값을 새 main 커밋의 행에 옮긴다. 옛 main 의 행은 그 자리에 남는다(그것이 되돌릴 지점이다).
 *
 * <p>incident (2026-10-13): merge 가 diff 화면용으로 펼친 JSON 을 저장해, schema·parameters 가 merge 마다 모양이 바뀌고
 * 다음 diff 에 가짜 변경으로 떴다. merge 는 Branch 의 원문을 글자 그대로 옮긴다.
 */
@DisplayName("SL Branch → Merge 시나리오 회귀 스위트 (Tool/RF)")
class SlBranchMergeScenarioTest extends BaseUniverseIntegrationTest {

    @Autowired private SlVersionService versionService;
    @Autowired private SlMergeService mergeService;
    @Autowired private ToolMainRepository toolMainRepo;
    @Autowired private ResponseFormatMainRepository rfMainRepo;

    private static final Integer DB_CONN_ID = 1;

    @Test
    @DisplayName("Tool description 을 Branch 에서 수정 → merge → 새 main 커밋에 반영")
    void toolDescriptionSurvivesBranchMerge() {
        String suffix = UUID.randomUUID().toString().substring(0, 6);
        String toolName = "tool_" + suffix;
        Long universeId = universeIdFor(DB_CONN_ID);
        Long mainVersionId = versionService.createVersionForUniverse(universeId, "init").getVersionId();

        toolMainRepo.save(ToolMain.builder()
                .versionId(mainVersionId)
                .toolName(toolName)
                .description("orig desc")
                .parameters("{\"type\":\"object\"}")
                .status(PromptStatus.ACTIVE)
                .build());

        LayerVersion branch = versionService.createBranchForUniverse(
                universeId, "tool-" + suffix, "modify tool", "tester");

        ToolMain branchTool = toolMainRepo
                .findByVersionIdAndToolNameAndStatus(branch.getVersionId(), toolName, PromptStatus.ACTIVE)
                .orElseThrow();
        branchTool.setDescription("new desc");
        toolMainRepo.saveAndFlush(branchTool);

        mergeService.merge("tester", branch.getVersionId());

        Long newMainId = versionService.getMainVersionForUniverse(universeId).getVersionId();
        ToolMain merged = toolMainRepo
                .findByVersionIdAndToolNameAndStatus(newMainId, toolName, PromptStatus.ACTIVE)
                .orElseThrow();
        assertThat(merged.getDescription())
                .as("Tool.description must survive branch→merge")
                .isEqualTo("new desc");
    }

    @Test
    @DisplayName("ResponseFormat schema 를 Branch 에서 수정 → merge → 새 main 커밋에 반영")
    void responseFormatSchemaSurvivesBranchMerge() {
        String suffix = UUID.randomUUID().toString().substring(0, 6);
        String formatName = "rf_" + suffix;
        Long universeId = universeIdFor(DB_CONN_ID);
        Long mainVersionId = versionService.createVersionForUniverse(universeId, "init").getVersionId();

        rfMainRepo.save(ResponseFormatMain.builder()
                .versionId(mainVersionId)
                .formatName(formatName)
                .description("orig desc")
                .schema("{\"type\":\"object\"}")
                .status(PromptStatus.ACTIVE)
                .build());

        LayerVersion branch = versionService.createBranchForUniverse(
                universeId, "rf-" + suffix, "modify rf", "tester");

        ResponseFormatMain branchRf = rfMainRepo
                .findByVersionIdAndFormatNameAndStatus(branch.getVersionId(), formatName, PromptStatus.ACTIVE)
                .orElseThrow();
        branchRf.setSchema("{\"type\":\"object\",\"properties\":{\"x\":{\"type\":\"string\"}}}");
        rfMainRepo.saveAndFlush(branchRf);

        mergeService.merge("tester", branch.getVersionId());

        Long newMainId = versionService.getMainVersionForUniverse(universeId).getVersionId();
        ResponseFormatMain merged = rfMainRepo
                .findByVersionIdAndFormatNameAndStatus(newMainId, formatName, PromptStatus.ACTIVE)
                .orElseThrow();
        assertThat(merged.getSchema())
                .as("ResponseFormat.schema 는 Branch 의 원문 그대로 merge 된다")
                .isEqualTo("{\"type\":\"object\",\"properties\":{\"x\":{\"type\":\"string\"}}}");
    }

    @Test
    @DisplayName("Tool parameters 를 Branch 에서 수정 → merge → 새 main 커밋에 원문 그대로")
    void toolParametersSurviveBranchMergeVerbatim() {
        String suffix = UUID.randomUUID().toString().substring(0, 6);
        String toolName = "tool_" + suffix;
        Long universeId = universeIdFor(DB_CONN_ID);
        Long mainVersionId = versionService.createVersionForUniverse(universeId, "init").getVersionId();
        toolMainRepo.save(ToolMain.builder()
                .versionId(mainVersionId)
                .toolName(toolName)
                .description("desc")
                .parameters("{\"type\":\"object\"}")
                .status(PromptStatus.ACTIVE)
                .build());
        LayerVersion branch = versionService.createBranchForUniverse(
                universeId, "tool-" + suffix, "modify tool", "tester");
        ToolMain branchTool = toolMainRepo
                .findByVersionIdAndToolNameAndStatus(branch.getVersionId(), toolName, PromptStatus.ACTIVE)
                .orElseThrow();
        String raw = "{\"type\":\"object\",\"properties\":{\"limit\":{\"type\":\"integer\",\"maximum\":200}}}";
        branchTool.setParameters(raw);
        toolMainRepo.saveAndFlush(branchTool);

        mergeService.merge("tester", branch.getVersionId());

        Long newMainId = versionService.getMainVersionForUniverse(universeId).getVersionId();
        assertThat(toolMainRepo.findByVersionIdAndToolNameAndStatus(newMainId, toolName, PromptStatus.ACTIVE)
                .orElseThrow().getParameters()).isEqualTo(raw);
    }
}
