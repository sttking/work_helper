package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.branch.PrSelectionMatcher;
import com.daquv.quvi.service.sl.branch.SlMergeService;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.dto.sl.DiffCategory;
import com.daquv.quvi.dto.sl.SlDiffResult.DiffEntry;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.ToolMain;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.ToolMainRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.tooltuning.ResponseRule;
import com.daquv.quvi.service.tooltuning.ToolTuning;
import com.daquv.quvi.service.tooltuning.ToolTuningService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — Branch 의 Tool Tuning 은 그 Branch 로 도는 질의만 읽고 diff 에 서지만, 어느 merge 경로(전체·부분·PR)로도
 * main 에 오르지 않는다. main 에는 쓰이지 않고, main 커밋에 값이 남아 있어도 거기서 딴 Branch 로 옮겨지지 않는다.
 *
 * Rule: CTX-I10, CTX-I11
 */
@DisplayName("Tool Tuning 은 Branch 에서만 살고 어느 merge 로도 main 에 오르지 않는다")
class ToolTuningOnVersionAxisTest extends BaseSlIntegrationTest {

    private static final Integer DB_CONN_ID = 1;
    private static final String TOOL = "ExecuteSql";

    @Autowired private SlVersionService versionService;
    @Autowired private SlMergeService mergeService;
    @Autowired private ToolTuningService toolTuningService;
    @Autowired private VersionSettingService versionSettingService;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private TextStoreService textStoreService;
    @Autowired private ToolMainRepository toolMainRepository;

    private static ToolTuning tuning() {
        return new ToolTuning(Map.of(TOOL, "tuned description"), List.of(new ResponseRule(
                "r1", TOOL, "PRECONDITION_NOT_MET", null, ResponseRule.Mode.REPLACE, "Call ListTables first.")));
    }

    private LayerVersion tunedBranch(Long universeId) {
        LayerVersion branch = versionService.createBranchForUniverse(universeId, "tt-" + suffix(), "t", "tester");
        // Tool Tuning 은 그 Branch 에 켜진 tool 에만 저장된다 — 이 DB 에는 seed 가 없어 tool 을 직접 세운다.
        toolMainRepository.save(ToolMain.builder().versionId(branch.getVersionId()).toolName(TOOL).build());
        toolTuningService.replace(branch.getVersionId(), tuning());
        // 오를 변경이 하나는 있어야 merge 가 비어 있지 않다 — Tool Tuning 만 든 Branch 는 올릴 것이 없다.
        versionSettingService.patch(branch.getVersionId(), objectMapper.createObjectNode().put("expressionTopK", 7));
        return branch;
    }

    @Test
    @DisplayName("main 에는 쓸 수 없고, Branch 의 값은 그 Branch 만 읽는다")
    void mainRefusesAWrite_andOnlyTheBranchReads() {
        Long universeId = universeIdFor(DB_CONN_ID);
        Long mainVersionId = versionService.createVersionForUniverse(universeId, "init").getVersionId();
        LayerVersion branch = tunedBranch(universeId);

        assertThatThrownBy(() -> toolTuningService.replace(mainVersionId, tuning())).isInstanceOf(BusinessException.class);
        assertThat(toolTuningService.descriptionOf(branch.getVersionId(), TOOL)).contains("tuned description");
        assertThat(toolTuningService.descriptionOf(mainVersionId, TOOL)).isEmpty();

        String error = ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, "versionId is not set");
        assertThat(toolTuningService.tune(branch.getVersionId(), TOOL, error)).contains("Call ListTables first.");
        assertThat(toolTuningService.tune(mainVersionId, TOOL, error)).isEqualTo(error);
    }

    @Test
    @DisplayName("diff 에는 서지만 전체 merge 는 main 에 올리지 않는다")
    void shownInDiff_butFullMergeLeavesMainUntouched() {
        Long universeId = universeIdFor(DB_CONN_ID);
        Long mainVersionId = versionService.createVersionForUniverse(universeId, "init").getVersionId();
        LayerVersion branch = tunedBranch(universeId);

        assertThat(versionService.diffVersions(mainVersionId, branch.getVersionId()).getEntries())
                .filteredOn(e -> e.getCategory() == DiffCategory.TOOL_TUNING).extracting(DiffEntry::getName)
                .containsExactlyInAnyOrder("description:" + TOOL, "response:r1");

        LayerVersion newMain = mergeService.merge("tester", branch.getVersionId());

        assertThat(versionSettingService.read(newMain.getVersionId()).path("expressionTopK").asInt()).isEqualTo(7);
        assertThat(toolTuningService.read(newMain.getVersionId()).isEmpty()).isTrue();
    }

    @Test
    @DisplayName("Branch diff 화면(checkConflicts)에도 Tool Tuning 이 서고, 충돌로 잡히지 않는다")
    void branchDiffScreenShowsToolTuning() {
        Long universeId = universeIdFor(DB_CONN_ID);
        versionService.createVersionForUniverse(universeId, "init");
        LayerVersion branch = tunedBranch(universeId);

        var result = versionService.checkConflicts(branch.getVersionId());

        assertThat(result.isHasConflicts()).isFalse();
        assertThat(result.getBranchDiff().getEntries()).extracting(DiffEntry::getCategory)
                .contains(DiffCategory.TOOL_TUNING, DiffCategory.SETTING);
    }

    @Test
    @DisplayName("부분 merge 가 Tool Tuning 을 골라도 건너뛰고 나머지만 오른다")
    void partialMergeSkipsASelectedToolTuningItem() {
        Long universeId = universeIdFor(DB_CONN_ID);
        Long mainVersionId = versionService.createVersionForUniverse(universeId, "init").getVersionId();
        LayerVersion branch = tunedBranch(universeId);
        List<String> keys = versionService.diffVersions(mainVersionId, branch.getVersionId()).getEntries().stream()
                .map(DiffEntry::getEntryKey).toList();
        assertThat(keys).anyMatch(k -> k.startsWith("tool_tuning:")).anyMatch(k -> k.startsWith("setting:"));

        LayerVersion newMain = mergeService.partialMerge("tester", branch.getVersionId(),
                PrSelectionMatcher.ofPlainKeys(keys));

        assertThat(versionSettingService.read(newMain.getVersionId()).path("expressionTopK").asInt()).isEqualTo(7);
        assertThat(toolTuningService.read(newMain.getVersionId()).isEmpty()).isTrue();
    }

    @Test
    @DisplayName("main 커밋에 남은 Tool Tuning 은 거기서 딴 Branch 로 옮겨지지 않는다")
    void branchForkedFromMainDoesNotInheritWhatMainHolds() throws Exception {
        Long universeId = universeIdFor(DB_CONN_ID);
        Long mainVersionId = versionService.createVersionForUniverse(universeId, "init").getVersionId();
        // replace 는 main 을 거절하므로 저장 칸에 직접 둔다 — 어떤 경로로든 main 에 값이 생긴 상태.
        textStoreService.write(TextStoreEntityType.VERSION_TOOL_TUNING, String.valueOf(mainVersionId), "body",
                objectMapper.writeValueAsString(tuning()));
        assertThat(toolTuningService.read(mainVersionId).isEmpty()).isFalse();

        LayerVersion branch = versionService.createBranchForUniverse(universeId, "tt-" + suffix(), "t", "tester");

        assertThat(toolTuningService.read(branch.getVersionId()).isEmpty()).isTrue();
        assertThat(toolTuningService.descriptionOf(branch.getVersionId(), TOOL)).isEmpty();
    }

    @Test
    @DisplayName("PR 은 Tool Tuning 을 담을 수 없다")
    void pullRequestRefusesToolTuning() {
        Long universeId = universeIdFor(DB_CONN_ID);
        Long mainVersionId = versionService.createVersionForUniverse(universeId, "init").getVersionId();
        LayerVersion branch = tunedBranch(universeId);
        List<String> keys = versionService.diffVersions(mainVersionId, branch.getVersionId()).getEntries().stream()
                .map(DiffEntry::getEntryKey).toList();

        assertThatThrownBy(() -> versionService.openPullRequest(branch.getVersionId(), "title", null, keys))
                .isInstanceOf(BusinessException.class).hasMessageContaining("Tool Tuning");
    }

    private static String suffix() {
        return UUID.randomUUID().toString().substring(0, 6);
    }
}
