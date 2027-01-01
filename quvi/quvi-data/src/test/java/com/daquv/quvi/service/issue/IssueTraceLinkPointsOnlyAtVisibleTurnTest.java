package com.daquv.quvi.service.issue;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.issue.IssueCreateRequest;
import com.daquv.quvi.dto.issue.IssueDto;
import com.daquv.quvi.dto.issue.IssueLinkRequest;
import com.daquv.quvi.dto.issue.IssueVoc;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.entity.UserRole;
import com.daquv.quvi.entity.UserRoleSource;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowStatus;
import com.daquv.quvi.entity.WorkflowType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.repository.UserRoleRepository;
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
 * Purpose: invariant — Issue 의 Trace 연결은 거는 사람이 볼 수 있고 그 Issue 의 Universe 에서 답한 turn 만 가리킨다. 본인의 turn
 *          이어도 다른 Universe 에서 답했으면, 같은 Universe 여도 남의 turn 을 읽는 역할이 없으면, 없는 turn 이면 연결이 거절되고
 *          아무것도 남지 않는다. 신고가 여는 Issue 는 그 Universe 에서 답하지 않은 turn 을 연결로도 신고 기록으로도 싣지 않는다.
 *
 * Rule: TR-I22
 */
class IssueTraceLinkPointsOnlyAtVisibleTurnTest extends BaseIntegrationTest {

    private static final Long UNIVERSE = 950_211L;
    private static final Long ANOTHER_UNIVERSE = 950_212L;

    @Autowired private IssueService issueService;
    @Autowired private WorkflowRepository workflowRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private UserRoleRepository userRoleRepository;

    private final IssueService.Actor linker = new IssueService.Actor("trace-link-linker", UNIVERSE, false);
    private final IssueService.Actor reader = new IssueService.Actor("trace-link-reader", UNIVERSE, false);

    @BeforeEach
    void turns() {
        turn("wf-link-own", linker.userId(), UNIVERSE);
        turn("wf-link-own-elsewhere", linker.userId(), ANOTHER_UNIVERSE);
        turn("wf-link-someone", "trace-link-someone", UNIVERSE);
        User user = new User(reader.userId(), "pw", reader.userId(), false);
        user.assignUniverse(UNIVERSE);
        userRepository.save(user);
        userRoleRepository.save(UserRole.builder().userId(reader.userId()).role(QuviRole.UNIVERSE_ADMIN)
                .source(UserRoleSource.DIRECT).grantedBy("test").build());
        userRoleRepository.flush();
    }

    @Test
    void theLinkersOwnTurnOfTheIssuesUniverseIsLinked() {
        IssueDto issue = issueService.link(linker, open().id(), trace("wf-link-own"));

        assertThat(issue.links()).anyMatch(l -> "TRACE".equals(l.type()) && "wf-link-own".equals(l.refId()));
    }

    @Test
    void aReaderOfTheUniverseLinksAnotherPersonsTurnThere() {
        IssueDto issue = issueService.link(reader, open().id(), trace("wf-link-someone"));

        assertThat(issue.links()).anyMatch(l -> "wf-link-someone".equals(l.refId()));
    }

    @Test
    void aTurnAnsweredInAnotherUniverseIsRefusedEvenForItsOwner() {
        assertRefused(linker, "wf-link-own-elsewhere");
    }

    @Test
    void anotherPersonsTurnIsRefusedWithoutAReadingRole() {
        assertRefused(linker, "wf-link-someone");
    }

    @Test
    void anUnknownTurnIsRefused() {
        assertRefused(linker, "wf-link-missing");
    }

    @Test
    void theDraftCardRefusesATurnTheLinkerCannotSee() {
        IssueCreateRequest r = new IssueCreateRequest("연결", null, "SEMANTIC_LAYER", null, null,
                List.of(trace("wf-link-someone")), false, "draft-" + UUID.randomUUID());

        assertThatThrownBy(() -> issueService.draft(linker, r)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> issueService.create(linker, r)).isInstanceOf(BusinessException.class);
    }

    @Test
    void aVocIssueLeavesOutATurnAnsweredInAnotherUniverse() {
        Long id = issueService.openVoc(UNIVERSE, linker.userId(),
                new IssueVoc(1L, linker.userId(), "wf-link-own-elsewhere", null, "Q: 매출"), "신고", "[사유] x",
                null, List.of(), null);

        IssueDto issue = issueService.get(UNIVERSE, id);
        assertThat(issue.links()).noneMatch(l -> "TRACE".equals(l.type()));
        assertThat(issue.voc().workflowId()).isNull();
    }

    @Test
    void aVocIssueKeepsATurnAnsweredInItsUniverse() {
        Long id = issueService.openVoc(UNIVERSE, linker.userId(),
                new IssueVoc(2L, linker.userId(), "wf-link-own", null, "Q: 매출"), "신고", "[사유] x",
                null, List.of(), null);

        IssueDto issue = issueService.get(UNIVERSE, id);
        assertThat(issue.links()).anyMatch(l -> "TRACE".equals(l.type()) && "wf-link-own".equals(l.refId()));
        assertThat(issue.voc().workflowId()).isEqualTo("wf-link-own");
    }

    private void assertRefused(IssueService.Actor who, String workflowId) {
        IssueDto issue = open();

        assertThatThrownBy(() -> issueService.link(who, issue.id(), trace(workflowId)))
                .isInstanceOf(BusinessException.class);
        IssueDto after = issueService.get(UNIVERSE, issue.id());
        assertThat(after.links()).isEmpty();
        assertThat(after.events()).hasSameSizeAs(issue.events());
    }

    private IssueDto open() {
        return issueService.create(linker, new IssueCreateRequest("연결", null, "SEMANTIC_LAYER", null, null,
                List.of(), false, "draft-" + UUID.randomUUID()));
    }

    private static IssueLinkRequest trace(String workflowId) {
        return new IssueLinkRequest("TRACE", workflowId, null);
    }

    private void turn(String workflowId, String userId, Long universeId) {
        LocalDateTime at = LocalDateTime.of(2026, 11, 10, 9, 0);
        workflowRepository.save(Workflow.builder().workflowId(workflowId).workflowType(WorkflowType.NL2SQL)
                .userId(userId).universeId(universeId).workflowStart(at).workflowEnd(at.plusMinutes(1))
                .workflowStatus(WorkflowStatus.completed).build());
    }
}
