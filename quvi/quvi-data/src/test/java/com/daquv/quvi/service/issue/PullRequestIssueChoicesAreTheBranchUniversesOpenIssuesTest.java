package com.daquv.quvi.service.issue;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.issue.IssueDto;
import com.daquv.quvi.entity.Issue;
import com.daquv.quvi.entity.IssueCloseReason;
import com.daquv.quvi.entity.IssueKind;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.IssueRepository;
import com.daquv.quvi.repository.LayerVersionRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — Pull Request 에 연결할 Issue 의 선택지는 그 Branch 의 Universe 의 열린 Issue 전부다. 연결이 늘 거절할 남의
 * Universe 의 Issue 는 모든 Universe 를 읽는 System Admin 에게도 내밀지 않고, 열린 Issue 가 한 page 를 넘어도 오래된 것까지 고를 수 있다.
 *
 * Rule: ISS-C6
 */
class PullRequestIssueChoicesAreTheBranchUniversesOpenIssuesTest extends BaseIntegrationTest {

    private static final Long UNIVERSE = 930_201L;
    private static final Long OTHER = 930_202L;
    // IssueService 의 page 크기(200)를 넘긴다 — 한 page 로 자르면 가장 오래된 것이 빠진다.
    private static final int OPEN_COUNT = 205;

    @Autowired private IssueService issueService;
    @Autowired private IssueRepository issueRepository;
    @Autowired private LayerVersionRepository versionRepository;

    @Test
    void 선택지는_Branch_의_Universe_의_열린_Issue_전부다() {
        LayerVersion branch = versionRepository.save(LayerVersion.builder().universeId(UNIVERSE).version(1)
                .branchName("choices").status(LayerVersionStatus.ACTIVE).createdBy("choice-me").build());
        List<Long> open = new ArrayList<>();
        for (int i = 0; i < OPEN_COUNT; i++) {
            open.add(issue(UNIVERSE, "열린 " + i).getIssueId());
        }
        Issue closed = issue(UNIVERSE, "닫힌");
        closed.close(IssueCloseReason.COMPLETED);
        issueRepository.saveAndFlush(closed);
        Long foreign = issue(OTHER, "남의 Universe").getIssueId();

        IssueService.Actor systemAdmin = new IssueService.Actor("choice-admin", UNIVERSE, false, true);
        List<Long> offered = issueService.linkChoices(systemAdmin, branch.getVersionId()).stream()
                .map(IssueDto::id).toList();

        assertThat(offered).containsExactlyInAnyOrderElementsOf(open).doesNotContain(foreign, closed.getIssueId());
    }

    @Test
    void 남의_Universe_의_Branch_로는_선택지를_읽지_못한다() {
        LayerVersion theirs = versionRepository.save(LayerVersion.builder().universeId(OTHER).version(1)
                .branchName("theirs").status(LayerVersionStatus.ACTIVE).createdBy("someone").build());

        assertThatThrownBy(() -> issueService.linkChoices(new IssueService.Actor("choice-me", UNIVERSE, false),
                theirs.getVersionId())).isInstanceOf(BusinessException.class);
    }

    private Issue issue(Long universeId, String title) {
        return issueRepository.save(Issue.builder().universeId(universeId).title(title)
                .kind(IssueKind.BUSINESS_REQUEST).createdBy("choice-me").build());
    }
}
