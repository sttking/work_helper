package com.daquv.quvi.service.toolpolicy;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.PromptStatus;
import com.daquv.quvi.entity.ToolMain;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.ToolMainRepository;
import com.daquv.quvi.service.TextStoreService;

/**
 * Purpose: invariant — Tool Policy 목록의 quvi 자체 tool 줄은 지금 main commit 과 열린 Branch 에 살아 있는 이름뿐이다. 지난
 * main commit·닫힌 Branch·Eval Run 사본에만 남은 이름은 줄을 세우지 않고, 같은 이름은 한 줄이며, 열린 Branch 가 한 번에
 * 묻는 version 수보다 많아도 빠지는 이름이 없다.
 */
class ToolNamesInOpenVersionsTest extends BaseIntegrationTest {

    private static final long UNIVERSE = 990_401L;

    @Autowired private McpGatewayService gateway;
    @Autowired private ToolMainRepository tools;
    @Autowired private LayerVersionRepository versions;

    private int nextVersion = 1;

    private long version(String branch, LayerVersionStatus status) {
        return versions.saveAndFlush(LayerVersion.builder().universeId(UNIVERSE).version(nextVersion++)
                .branchName(branch).status(status).createdBy("tester").build()).getVersionId();
    }

    private void tool(long versionId, String name, PromptStatus status) {
        tools.saveAndFlush(ToolMain.builder().versionId(versionId).toolName(name)
                .description("d").parameters("{}").status(status).build());
    }

    private List<String> quviRows() {
        // 지어 둔 이름은 이 테스트의 transaction 이 쓴 행을 모른다 — 이 transaction 안에서 새로 짓게 한다.
        gateway.forgetCatalog();
        return gateway.toolPolicies().tools().stream().filter(t -> t.source() == null && t.known())
                .map(McpGatewayService.ToolRow::name).toList();
    }

    @Test
    void onlyNamesLiveInMainAndOpenBranchesComeBack_once() {
        long main = version("main", LayerVersionStatus.ACTIVE);
        long branch = version("open-fix", LayerVersionStatus.ACTIVE);
        long inReview = version("in-review", LayerVersionStatus.PR_OPEN);
        long oldMain = version("main", LayerVersionStatus.MERGED);
        long closed = version("dropped", LayerVersionStatus.CLOSED);
        long snapshot = version("open-fix", LayerVersionStatus.SNAPSHOT);

        tool(main, "OpenVersionsShared", PromptStatus.ACTIVE);
        tool(branch, "OpenVersionsShared", PromptStatus.ACTIVE);
        tool(branch, "OpenVersionsBranchOnly", PromptStatus.ACTIVE);
        tool(inReview, "OpenVersionsInReview", PromptStatus.ACTIVE);
        tool(main, "OpenVersionsRetired", PromptStatus.DEACTIVE);
        tool(oldMain, "OpenVersionsOldMainOnly", PromptStatus.ACTIVE);
        tool(closed, "OpenVersionsClosedOnly", PromptStatus.ACTIVE);
        tool(snapshot, "OpenVersionsSnapshotOnly", PromptStatus.ACTIVE);

        assertThat(quviRows()).containsOnlyOnce("OpenVersionsShared")
                .contains("OpenVersionsBranchOnly", "OpenVersionsInReview")
                .doesNotContain("OpenVersionsRetired", "OpenVersionsOldMainOnly", "OpenVersionsClosedOnly",
                        "OpenVersionsSnapshotOnly");
    }

    @Test
    void aNameOnlyOnTheNewestOfManyOpenBranchesStillComesBack() {
        tool(version("main", LayerVersionStatus.ACTIVE), "OpenVersionsOnMain", PromptStatus.ACTIVE);
        long newest = 0;
        for (int i = 0; i <= TextStoreService.IN_CHUNK; i++) {
            newest = version("open-" + i, LayerVersionStatus.ACTIVE);
        }
        tool(newest, "OpenVersionsOnNewestBranch", PromptStatus.ACTIVE);

        assertThat(quviRows()).contains("OpenVersionsOnMain", "OpenVersionsOnNewestBranch");
    }
}
