package com.daquv.quvi.service.issue;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.issue.IssueCreateRequest;
import com.daquv.quvi.dto.issue.IssueDto;
import com.daquv.quvi.dto.issue.IssueLinkRequest;
import com.daquv.quvi.dto.issue.IssueUpdateRequest;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowStatus;
import com.daquv.quvi.entity.WorkflowType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.WorkflowRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — agent 의 수정 카드는 세울 때 아무것도 쓰지 않고, 지금 값과 다른 칸·상태와 아직 없는 연결, 지금 달린 뗄 연결만
 * 싣는다. 바뀌는 것이 없으면 카드가 서지 않는다. 카드를 눌러 쓴 줄은 Issue 화면과 같은 쓰기로 남되 "agent 를 거쳐" 가 붙는다.
 *
 * Rule: ISS-C10, ISS-C11
 */
class IssueEditCardTest extends BaseIntegrationTest {

    private static final Long UNIVERSE = 940_011L;

    @Autowired private IssueService issueService;
    @Autowired private WorkflowRepository workflowRepository;

    private final IssueService.Actor person = new IssueService.Actor("card-presser", UNIVERSE, false);

    @BeforeEach
    void personsTurns() {
        LocalDateTime at = LocalDateTime.of(2026, 11, 10, 9, 0);
        for (String id : List.of("wf-1", "wf-2", "wf-3")) {
            workflowRepository.save(Workflow.builder().workflowId(id).workflowType(WorkflowType.NL2SQL)
                    .userId(person.userId()).universeId(UNIVERSE).workflowStart(at).workflowEnd(at.plusMinutes(1))
                    .workflowStatus(WorkflowStatus.completed).build());
        }
    }

    private IssueDto open() {
        return issueService.create(person, new IssueCreateRequest("기한 조정", null, "SEMANTIC_LAYER", null, "2026-11-20",
                List.of(new IssueLinkRequest("TRACE", "wf-1", null)), false, "draft-" + UUID.randomUUID()));
    }

    @Test
    void 카드는_바뀌는_칸과_새_연결만_싣고_아무것도_쓰지_않는다() {
        IssueDto issue = open();

        IssueService.EditDraft draft = issueService.editDraft(person, issue.id(),
                new IssueUpdateRequest("기한 조정", null, null, null, "2026-11-27", null),
                List.of(new IssueLinkRequest("TRACE", "wf-1", null), new IssueLinkRequest("TRACE", "wf-2", null),
                        new IssueLinkRequest("TRACE", "wf-3", null)));

        assertThat(draft.changes()).containsExactly(new IssueService.EditChange("dueDate", "2026-11-20", "2026-11-27"));
        assertThat(draft.links()).extracting(IssueLinkRequest::refId).containsExactly("wf-2", "wf-3");
        IssueDto after = issueService.get(UNIVERSE, issue.id());
        assertThat(after.dueDate()).hasToString("2026-11-20");
        assertThat(after.links()).hasSize(1);
        assertThat(after.events()).hasSameSizeAs(issue.events());
    }

    @Test
    void 바뀌는_것이_없으면_카드가_서지_않는다() {
        IssueDto issue = open();

        assertThatThrownBy(() -> issueService.editDraft(person, issue.id(),
                new IssueUpdateRequest(null, "SEMANTIC_LAYER", null, null, "2026-11-20", null),
                List.of(new IssueLinkRequest("TRACE", "wf-1", null))))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void 카드에서_누른_쓰기는_agent_를_거친_줄로_남는다() {
        IssueDto issue = open();

        issueService.update(person, issue.id(),
                new IssueUpdateRequest(null, null, null, null, "2026-11-27", null, true));
        issueService.link(person, issue.id(), new IssueLinkRequest("TRACE", "wf-2", null, true));
        issueService.update(person, issue.id(), new IssueUpdateRequest("화면에서 고침", null, null, null, null, null));

        IssueDto after = issueService.get(UNIVERSE, issue.id());
        assertThat(after.events()).anyMatch(e -> "DUE_CHANGED".equals(e.type()) && "2026-11-27".equals(e.detail())
                && e.viaAgent() && "card-presser".equals(e.actorId()));
        assertThat(after.events()).anyMatch(e -> "LINKED".equals(e.type()) && e.viaAgent());
        assertThat(after.events()).anyMatch(e -> "TITLE_CHANGED".equals(e.type()) && !e.viaAgent());
    }

    @Test
    void 카드는_닫기와_뗄_연결을_싣고_아무것도_쓰지_않는다() {
        IssueDto issue = open();
        Long linkId = issue.links().get(0).id();

        IssueService.EditDraft draft = issueService.editDraft(person, issue.id(), null, List.of(),
                new IssueService.Lifecycle("CLOSED", "NOT_PLANNED", List.of(linkId)));

        assertThat(draft.changes()).containsExactly(new IssueService.EditChange("state", "OPEN", "CLOSED"));
        assertThat(draft.closeReason()).isEqualTo("NOT_PLANNED");
        assertThat(draft.unlinks()).extracting(l -> l.refId()).containsExactly("wf-1");
        IssueDto after = issueService.get(UNIVERSE, issue.id());
        assertThat(after.state()).isEqualTo("OPEN");
        assertThat(after.links()).hasSize(1);
    }

    @Test
    void 지금_상태와_같은_닫기는_빠지고_달리지_않은_연결은_거절된다() {
        IssueDto issue = open();

        assertThatThrownBy(() -> issueService.editDraft(person, issue.id(), null, List.of(),
                new IssueService.Lifecycle("OPEN", null, List.of())))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> issueService.editDraft(person, issue.id(), null, List.of(),
                new IssueService.Lifecycle(null, null, List.of(-5L))))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void 카드에서_누른_닫기_다시열기_떼기도_agent_를_거친_줄로_남는다() {
        IssueDto issue = open();
        IssueService.Actor pressed = person.viaCard(true);

        issueService.unlink(pressed, issue.id(), issue.links().get(0).id());
        issueService.close(pressed, issue.id(), "COMPLETED", null);
        issueService.reopen(pressed, issue.id());

        IssueDto after = issueService.get(UNIVERSE, issue.id());
        assertThat(after.events()).filteredOn(e -> List.of("UNLINKED", "CLOSED", "REOPENED").contains(e.type()))
                .hasSize(3).allMatch(e -> e.viaAgent() && "card-presser".equals(e.actorId()));
    }
}
