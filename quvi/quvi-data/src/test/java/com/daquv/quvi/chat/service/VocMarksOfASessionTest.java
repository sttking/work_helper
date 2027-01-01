package com.daquv.quvi.chat.service;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.chat.dto.ChatVocCreateRequest;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowStatus;
import com.daquv.quvi.entity.WorkflowType;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.LocalDateTime;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 한 대화의 발화 중 신고가 달린 것은 대화로 찾는다. 대화의 발화 수에는 상한이 없어 id 목록을 주소에 싣지
 * 않고, 대화는 발화 쪽에서 잇는다 — 신고의 session 칸이 비어 있어도 그 대화의 신고로 선다.
 *
 * Rule: UX-I23
 */
class VocMarksOfASessionTest extends BaseIntegrationTest {

    private static final Long UNIVERSE = 931_001L;

    @Autowired private ChatVocService chatVocService;
    @Autowired private WorkflowRepository workflowRepository;
    @Autowired private UserRepository userRepository;

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void theTurnsOfASessionThatCarryAVocAreFoundByTheSession() {
        for (int i = 1; i <= 3; i++) {
            workflow("wf-s1-" + i, "s1");
        }
        workflow("wf-s2-1", "s2");
        User reporter = new User("reporter", "pw", "reporter", false);
        reporter.assignUniverse(UNIVERSE);
        userRepository.save(reporter);
        // 신고를 보낸 쪽이 session 을 싣지 않았다
        UserFixtures.setAuthentication(UserFixtures.createUser("reporter"));
        UserFixtures.setAuthentication(UserFixtures.createUser("reporter"));
        chatVocService.create(new ChatVocCreateRequest("reporter", UNIVERSE, "wf-s1-2", null, "Q: 매출", "[틀린 숫자]"));
        chatVocService.create(new ChatVocCreateRequest("reporter", UNIVERSE, "wf-s2-1", "s2", "Q: 재고", "[틀린 숫자]"));
        UserFixtures.setAuthentication(UserFixtures.createUser("voc-sysadmin"), Set.of(QuviRole.SYSTEM_ADMIN));

        assertThat(chatVocService.workflowIdsWithVocInSession("s1")).containsExactly("wf-s1-2");
        assertThat(chatVocService.workflowIdsWithVocInSession("s2")).containsExactly("wf-s2-1");
        assertThat(chatVocService.workflowIdsWithVocInSession("s-none")).isEmpty();
    }

    private void workflow(String workflowId, String sessionId) {
        LocalDateTime at = LocalDateTime.of(2026, 11, 10, 9, 0);
        workflowRepository.save(Workflow.builder().workflowId(workflowId).sessionId(sessionId)
                .workflowType(WorkflowType.NL2SQL).userId("reporter").universeId(UNIVERSE)
                .workflowStart(at).workflowEnd(at.plusMinutes(1)).workflowStatus(WorkflowStatus.completed).build());
    }
}
