package com.daquv.quvi.service.issue;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.issue.IssueCreateRequest;
import com.daquv.quvi.dto.issue.IssueDto;
import com.daquv.quvi.dto.issue.IssueLinkRequest;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.LayerVersionRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — Branch(또는 그 Pull Request)를 가리킨 열린 Issue 는 그 Branch 가 merge 되면 일을 마침으로 닫히고, 닫은
 * 사람은 merge 한 사람이다. 다른 Branch 를 가리킨 Issue 는 열린 채 남고, 남의 Universe 의 Branch 는 가리킬 수 없다. main commit
 * 은 이름이 있어도 Branch 가 아니라 가리킬 수 없다 — 가리키면 닫힐 길이 없는 Issue 가 된다.
 *
 * Rule: ISS-C6, ISS-I6
 */
class IssueClosesWhenLinkedBranchMergesTest extends BaseIntegrationTest {

    private static final Long UNIVERSE = 930_001L;

    @Autowired private IssueService issueService;
    @Autowired private LayerVersionRepository versionRepository;

    private final IssueService.Actor me = new IssueService.Actor("merge-me", UNIVERSE, false);

    @Test
    void merge_된_Branch_를_가리킨_열린_Issue_만_닫힌다() {
        LayerVersion merged = branch(UNIVERSE, "fix-churn-code");
        LayerVersion other = branch(UNIVERSE, "vip-def");
        Long viaPr = create("PR 로 가리킴", "PULL_REQUEST", merged).id();
        Long viaBranch = create("Branch 로 가리킴", "BRANCH", merged).id();
        Long elsewhere = create("다른 Branch", "BRANCH", other).id();

        int closed = issueService.closeMergedInCurrentTransaction(merged.getVersionId(), "approver-1");

        assertThat(closed).isEqualTo(2);
        for (Long id : List.of(viaPr, viaBranch)) {
            IssueDto issue = issueService.get(UNIVERSE, id);
            assertThat(issue.state()).isEqualTo("CLOSED");
            assertThat(issue.closeReason()).isEqualTo("COMPLETED");
            assertThat(issue.events()).anyMatch(e -> "CLOSED".equals(e.type()) && "approver-1".equals(e.actorId()));
        }
        assertThat(issueService.get(UNIVERSE, elsewhere).state()).isEqualTo("OPEN");
        assertThat(issueService.closeMergedInCurrentTransaction(merged.getVersionId(), "approver-1")).isZero();
    }

    @Test
    void 남의_Universe_의_Branch_는_가리킬_수_없다() {
        LayerVersion foreign = branch(930_002L, "their-branch");

        assertThatThrownBy(() -> create("남의 Branch", "PULL_REQUEST", foreign))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void main_commit_은_Branch_로_가리킬_수_없다() {
        LayerVersion main = branch(UNIVERSE, LayerVersion.MAIN_BRANCH_NAME);

        assertThatThrownBy(() -> create("main 을 가리킴", "BRANCH", main)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> create("main PR", "PULL_REQUEST", main)).isInstanceOf(BusinessException.class);
    }

    private IssueDto create(String title, String linkType, LayerVersion branch) {
        return issueService.create(me, new IssueCreateRequest(title, null, "SEMANTIC_LAYER", null, null,
                List.of(new IssueLinkRequest(linkType, String.valueOf(branch.getVersionId()), null)), false, "draft-" + UUID.randomUUID()));
    }

    private LayerVersion branch(Long universeId, String name) {
        return versionRepository.save(LayerVersion.builder().universeId(universeId).version(1)
                .branchName(name).status(LayerVersionStatus.ACTIVE).createdBy("merge-me").build());
    }
}
