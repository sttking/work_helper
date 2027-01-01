package com.daquv.quvi.service.issue;

import com.daquv.quvi.config.security.QuviRole;
import java.util.stream.Collectors;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.UserRoleRepository;
import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.issue.IssueCreateRequest;
import com.daquv.quvi.dto.issue.IssueUpdateRequest;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — Issue 의 담당자는 같은 Universe 에서 Issue 를 다루는 역할(Universe Admin·Semantic Layer 역할)을 가진
 * 사람만 될 수 있다. 역할이 없는 사람·Auditor·남의 Universe 사람은 담당자 후보에 없고, 맡기려 하면 거절된다. 이미 있는
 * Issue 의 후보는 그 Issue 의 Universe 에서 고른다 — 모든 Universe 를 다루는 System Admin 이 남의 Universe 의 Issue 를 맡길
 * 때도 받을 수 있는 사람이 선다.
 *
 * Rule: ISS-I5
 */
class IssueAssigneeEligibilityTest extends BaseIntegrationTest {

    private static final Long UNIVERSE = 920_001L;
    private static final Long ELSEWHERE = 920_002L;

    @Autowired private UserRoleRepository userRoleRepository;
    @Autowired private IssueService issueService;
    @Autowired private UserRepository userRepository;
    private final IssueService.Actor me = new IssueService.Actor("assign-me", UNIVERSE, false);

    @BeforeEach
    void people() {
        person("assign-editor", UNIVERSE, List.of("SL_EDITOR"));
        person("assign-auditor", UNIVERSE, List.of("AUDITOR"));
        person("assign-customer", UNIVERSE, List.of());
        person("assign-far-editor", ELSEWHERE, List.of("SL_EDITOR"));
    }

    @Test
    void 후보는_같은_Universe_에서_Issue_를_다루는_역할의_사람뿐이다() {
        assertThat(issueService.assignees(UNIVERSE)).extracting(a -> a.userId())
                .contains("assign-editor")
                .doesNotContain("assign-auditor", "assign-customer", "assign-far-editor");
    }

    @Test
    void 후보가_아닌_사람에게는_만들_때도_고칠_때도_맡기지_못한다() {
        assertThatThrownBy(() -> issueService.create(me, request("assign-far-editor")))
                .isInstanceOf(BusinessException.class);
        Long id = issueService.create(me, request("assign-editor")).id();

        assertThatThrownBy(() -> issueService.update(me, id,
                new IssueUpdateRequest(null, null, "assign-auditor", null, null, null)))
                .isInstanceOf(BusinessException.class);
        assertThat(issueService.get(UNIVERSE, id).assigneeId()).isEqualTo("assign-editor");
    }

    @Test
    void 남의_Universe_의_Issue_를_다루는_System_Admin_의_후보는_그_Issue_의_Universe_사람이다() {
        Long far = issueService.create(new IssueService.Actor("assign-far", ELSEWHERE, false), request(null)).id();
        IssueService.Actor systemAdmin = new IssueService.Actor("assign-sysadmin", UNIVERSE, false, true);

        assertThat(issueService.assignees(systemAdmin, far)).extracting(a -> a.userId())
                .contains("assign-far-editor").doesNotContain("assign-editor");
        issueService.update(systemAdmin, far, new IssueUpdateRequest(null, null, "assign-far-editor", null, null, null));
        assertThat(issueService.get(ELSEWHERE, far).assigneeId()).isEqualTo("assign-far-editor");
        assertThatThrownBy(() -> issueService.assignees(me, far)).isInstanceOf(BusinessException.class);
    }

    private void person(String userId, Long universeId, List<String> roles) {
        User user = new User(userId, "pw", userId, false);
        user.assignUniverse(universeId);
        userRepository.save(user);
        if (!roles.isEmpty()) {
            UserFixtures.grant(userRoleRepository, userId, roles.stream().map(QuviRole::valueOf).collect(Collectors.toSet()));
        }
    }

    private static IssueCreateRequest request(String assigneeId) {
        return new IssueCreateRequest("담당자 시험", null, "GOLD_SQL", assigneeId, "2026-10-30", null, false, "draft-" + UUID.randomUUID());
    }
}
