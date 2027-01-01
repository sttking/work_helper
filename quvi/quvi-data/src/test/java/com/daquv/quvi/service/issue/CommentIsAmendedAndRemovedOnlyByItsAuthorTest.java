package com.daquv.quvi.service.issue;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.issue.IssueCreateRequest;
import com.daquv.quvi.dto.issue.IssueDto;
import com.daquv.quvi.dto.issue.IssueEventDto;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 댓글은 쓴 사람만 고치고 지운다. 남의 댓글·댓글이 아닌 줄(열림·닫힘 같은 변경 줄)·다른 Issue 의 줄은
 * 없는 것과 같이 거절되고, 고치거나 지워도 타임라인에 새 줄이 서지 않는다.
 *
 * Rule: ISS-I7, ISS-C12
 */
class CommentIsAmendedAndRemovedOnlyByItsAuthorTest extends BaseIntegrationTest {

    private static final Long UNIVERSE = 910_101L;

    @Autowired private IssueService issueService;

    private final IssueService.Actor author = new IssueService.Actor("comment-author", UNIVERSE, false);
    private final IssueService.Actor colleague = new IssueService.Actor("comment-colleague", UNIVERSE, false);

    @Test
    void 쓴_사람은_댓글을_고치고_새_줄은_서지_않는다() {
        Long issue = newIssue();
        Long comment = issueService.comment(author, issue, "처음 쓴 말").id();
        int linesBefore = timeline(issue).size();

        IssueEventDto amended = issueService.amendComment(author, issue, comment, "고친 말");

        assertThat(amended.body()).isEqualTo("고친 말");
        assertThat(timeline(issue)).hasSize(linesBefore)
                .filteredOn(e -> e.id().equals(comment)).extracting(IssueEventDto::body).containsExactly("고친 말");
    }

    @Test
    void 쓴_사람은_댓글을_지우고_다른_줄은_그대로다() {
        Long issue = newIssue();
        Long keep = issueService.comment(author, issue, "남길 말").id();
        Long drop = issueService.comment(author, issue, "지울 말").id();

        issueService.removeComment(author, issue, drop);

        assertThat(timeline(issue)).extracting(IssueEventDto::id).contains(keep).doesNotContain(drop);
    }

    @Test
    void 남의_댓글은_고치지도_지우지도_못한다() {
        Long issue = newIssue();
        Long comment = issueService.comment(author, issue, "내 말").id();

        assertNotFound(() -> issueService.amendComment(colleague, issue, comment, "바꿔치기"));
        assertNotFound(() -> issueService.removeComment(colleague, issue, comment));

        assertThat(timeline(issue)).filteredOn(e -> e.id().equals(comment))
                .extracting(IssueEventDto::body).containsExactly("내 말");
    }

    @Test
    void 댓글이_아닌_줄과_다른_Issue_의_줄은_다루지_못한다() {
        Long issue = newIssue();
        Long other = newIssue();
        Long created = timeline(issue).get(0).id();
        Long onOther = issueService.comment(author, other, "다른 Issue 의 말").id();

        assertNotFound(() -> issueService.removeComment(author, issue, created));
        assertNotFound(() -> issueService.amendComment(author, issue, created, "x"));
        assertNotFound(() -> issueService.removeComment(author, issue, onOther));
        assertNotFound(() -> issueService.removeComment(author, issue, null));
    }

    @Test
    void 비운_글로는_고치지_못한다() {
        Long issue = newIssue();
        Long comment = issueService.comment(author, issue, "내 말").id();

        assertThatThrownBy(() -> issueService.amendComment(author, issue, comment, "   "))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getExceptionMessage())
                .isEqualTo(ExceptionMessage.INVALID_INPUT);
    }

    private Long newIssue() {
        return issueService.create(author, new IssueCreateRequest("댓글 시험", null, "SEMANTIC_LAYER", null, null, null,
                false, "draft-" + UUID.randomUUID())).id();
    }

    private List<IssueEventDto> timeline(Long issue) {
        IssueDto dto = issueService.get(UNIVERSE, issue);
        return dto.events();
    }

    private static void assertNotFound(Runnable call) {
        assertThatThrownBy(call::run)
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getExceptionMessage())
                .isEqualTo(ExceptionMessage.NOT_FOUND);
    }
}
