package com.daquv.quvi.service.issue;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.issue.IssueCreateRequest;
import com.daquv.quvi.dto.issue.IssueDto;
import com.daquv.quvi.entity.Issue;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.IssueRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 남의 Universe 의 Issue 는 목록에 서지 않고, 읽기·댓글·닫기에서 없는 것과 같이 답한다(존재를 흘리지 않는다).
 * 예외는 모든 Universe 를 보는 System Admin 하나다 — 그 사람의 메뉴 점(맡겨진 수)도 목록과 같이 모든 Universe 를 센다.
 *
 * Rule: ISS-I1
 */
class IssueUniverseIsolationTest extends BaseIntegrationTest {

    private static final Long MINE = 910_001L;
    private static final Long THEIRS = 910_002L;

    @Autowired private IssueService issueService;
    @Autowired private IssueRepository issueRepository;

    private final IssueService.Actor me = new IssueService.Actor("issue-me", MINE, false);
    private final IssueService.Actor other = new IssueService.Actor("issue-other", THEIRS, false);

    @Test
    void 남의_Universe_의_Issue_는_목록에_서지_않는다() {
        issueService.create(me, request("내 Issue"));
        issueService.create(other, request("남의 Issue"));

        List<String> titles = issueService.search(MINE, null, 0, 50).content().stream().map(IssueDto::title).toList();

        assertThat(titles).contains("내 Issue").doesNotContain("남의 Issue");
    }

    @Test
    void 남의_Universe_의_Issue_는_없는_것과_같이_답한다() {
        Long theirs = issueService.create(other, request("남의 Issue")).id();

        for (Runnable call : List.<Runnable>of(
                () -> issueService.get(MINE, theirs),
                () -> issueService.comment(me, theirs, "보입니까"),
                () -> issueService.close(me, theirs, null, null))) {
            assertThatThrownBy(call::run)
                    .isInstanceOf(BusinessException.class)
                    .extracting(e -> ((BusinessException) e).getExceptionMessage())
                    .isEqualTo(ExceptionMessage.NOT_FOUND);
        }
        assertThat(issueService.get(THEIRS, theirs).events()).noneMatch(e -> "COMMENTED".equals(e.type()));
    }

    @Test
    void 모든_Universe_를_보는_호출자는_남의_Issue_도_목록에서_보고_다룬다() {
        Long theirs = issueService.create(other, request("남의 Issue")).id();
        IssueService.Actor systemAdmin = new IssueService.Actor("issue-sysadmin", MINE, false, true);

        List<String> titles = issueService.search(systemAdmin, null, 0, 50).content().stream()
                .map(IssueDto::title).toList();
        issueService.comment(systemAdmin, theirs, "시스템 쪽에서 봅니다");

        assertThat(titles).contains("남의 Issue");
        assertThat(issueService.get(THEIRS, theirs).events()).anyMatch(e -> "COMMENTED".equals(e.type()));
    }

    @Test
    void 모든_Universe_를_보는_호출자의_맡겨진_수는_서_있는_Universe_밖의_Issue_도_센다() {
        IssueService.Actor systemAdmin = new IssueService.Actor("issue-sysadmin-dot", MINE, false, true);
        IssueService.Actor sameInOwnUniverse = new IssueService.Actor(systemAdmin.userId(), MINE, false);
        long before = issueService.countOpenAssigned(systemAdmin);
        long ownBefore = issueService.countOpenAssigned(sameInOwnUniverse);
        Long theirs = issueService.create(other, request("남의 Universe 에서 맡긴 Issue")).id();
        Issue issue = issueRepository.findById(theirs).orElseThrow();
        issue.assign(systemAdmin.userId());
        issueRepository.saveAndFlush(issue);

        assertThat(issueService.countOpenAssigned(systemAdmin)).isEqualTo(before + 1);
        assertThat(issueService.search(systemAdmin, new IssueService.Search("OPEN", null, systemAdmin.userId(), null,
                null, null, null), 0, 50).content()).extracting(IssueDto::id).contains(theirs);
        assertThat(issueService.countOpenAssigned(sameInOwnUniverse))
                .as("자기 Universe 만 보는 사람이면 거기 것만 센다").isEqualTo(ownBefore);
    }

    @Test
    void Universe_가_없는_호출자는_아무것도_하지_못한다() {
        assertThatThrownBy(() -> issueService.create(new IssueService.Actor("nobody", null, false), request("x")))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> issueService.search((Long) null, null, 0, 10)).isInstanceOf(BusinessException.class);
    }

    private static IssueCreateRequest request(String title) {
        return new IssueCreateRequest(title, null, "SEMANTIC_LAYER", null, null, null, false, "draft-" + UUID.randomUUID());
    }
}
