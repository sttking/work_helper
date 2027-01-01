package com.daquv.quvi.service.sl;

import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.dto.sl.DiffCategory;
import com.daquv.quvi.dto.sl.DiffStatus;
import com.daquv.quvi.dto.sl.SlDiffResult;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.ToolMain;
import com.daquv.quvi.repository.ToolMainRepository;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — Branch 와 main 의 Tool 차이는 세 상태로 갈린다: Branch 에서 고친 것은 MODIFIED(바뀐 칸만), 새로 둔 것은 ADDED, 지운 것은
 * DELETED. 다른 카테고리와 같은 diff 규칙을 지나므로 이 의미가 카테고리마다 갈리지 않는다.
 */
class ToolDiffStatesTest extends BaseSlIntegrationTest {

    private static final Integer DB_CONN_ID = 1;

    @Autowired private SlVersionService versionService;
    @Autowired private SlVersionDiffService diffService;
    @Autowired private ToolMainRepository toolRepository;

    @Test
    void toolsDifferAsModifiedAddedAndDeleted() {
        String suffix = UUID.randomUUID().toString().substring(0, 6);
        String kept = "kept_" + suffix;
        String gone = "gone_" + suffix;
        String fresh = "fresh_" + suffix;
        LayerVersion main = versionService.createVersionForUniverse(universeIdFor(DB_CONN_ID), "init");
        toolRepository.save(ToolMain.builder().versionId(main.getVersionId()).toolName(kept)
                .description("원래 설명").parameters("{}").build());
        toolRepository.save(ToolMain.builder().versionId(main.getVersionId()).toolName(gone)
                .description("지울 것").parameters("{}").build());

        LayerVersion branch = versionService.createBranchForUniverse(universeIdFor(DB_CONN_ID), "tool-" + suffix, "tools", "tester");
        ToolMain branchKept = toolRepository.findByVersionIdAndToolName(branch.getVersionId(), kept).orElseThrow();
        branchKept.setDescription("고친 설명");
        toolRepository.save(branchKept);
        toolRepository.delete(toolRepository.findByVersionIdAndToolName(branch.getVersionId(), gone).orElseThrow());
        toolRepository.save(ToolMain.builder().versionId(branch.getVersionId()).toolName(fresh)
                .description("새 도구").parameters("{}").build());

        SlDiffResult diff = diffService.diffVersions(main.getVersionId(), branch.getVersionId());

        Map<String, SlDiffResult.DiffEntry> tools = diff.getEntries().stream()
                .filter(e -> e.getCategory() == DiffCategory.TOOL)
                .collect(Collectors.toMap(SlDiffResult.DiffEntry::getName, e -> e));
        assertThat(tools).containsOnlyKeys(kept, gone, fresh);
        assertThat(tools.get(kept).getStatus()).isEqualTo(DiffStatus.MODIFIED);
        assertThat(tools.get(kept).getChanges()).extracting(c -> c.getField()).containsExactly("description");
        assertThat(tools.get(gone).getStatus()).isEqualTo(DiffStatus.DELETED);
        assertThat(tools.get(fresh).getStatus()).isEqualTo(DiffStatus.ADDED);
    }
}
