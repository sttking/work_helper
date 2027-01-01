package com.daquv.quvi.service.issue;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.issue.IssueAssigneeDto;
import com.daquv.quvi.dto.issue.IssueCreateRequest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — Issue 목록의 연 이 후보는 그 목록 범위에서 Issue 를 연 사람이다. 역할을 보지 않아 신고만 하는 사람도
 * 후보에 서고, 남의 Universe 에서만 연 사람은 서지 않는다. 모든 Universe 를 읽는 System Admin 의 후보는 모든 Universe 의
 * 연 사람이다.
 *
 * Rule: ISS-C3
 */
class IssueOpenerCandidatesTest extends BaseIntegrationTest {

    private static final Long UNIVERSE = 920_011L;
    private static final Long ELSEWHERE = 920_012L;

    @Autowired private IssueService issueService;

    @Test
    void 후보는_목록_범위에서_Issue_를_연_사람이다() {
        open("opener-customer", UNIVERSE);
        open("opener-customer", UNIVERSE);
        open("opener-far", ELSEWHERE);

        assertThat(issueService.openers(new IssueService.Actor("opener-me", UNIVERSE, false)))
                .extracting(IssueAssigneeDto::userId)
                .containsExactly("opener-customer");
        assertThat(issueService.openers(new IssueService.Actor("opener-sysadmin", UNIVERSE, false, true)))
                .extracting(IssueAssigneeDto::userId)
                .contains("opener-customer", "opener-far");
    }

    private void open(String userId, Long universeId) {
        issueService.create(new IssueService.Actor(userId, universeId, false), new IssueCreateRequest(
                "연 이 시험", null, "GOLD_SQL", null, null, null, false, "draft-" + UUID.randomUUID()));
    }
}
