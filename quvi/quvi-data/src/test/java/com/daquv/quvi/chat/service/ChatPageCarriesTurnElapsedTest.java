package com.daquv.quvi.chat.service;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.chat.dto.ChatMessagePageDto;
import com.daquv.quvi.chat.entity.ChatMessageRole;
import com.daquv.quvi.entity.Session;
import com.daquv.quvi.entity.SessionStatus;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowStatus;
import com.daquv.quvi.repository.SessionRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDateTime;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 다시 연 대화의 한 페이지는 그 대화에서 끝난 turn 마다 Trace 와 같은 소요 시간(시작~끝)을 싣는다. 아직 도는
 * turn 과 다른 대화의 turn 은 싣지 않는다.
 */
class ChatPageCarriesTurnElapsedTest extends BaseIntegrationTest {

    private static final String SESSION = "sess-elapsed";
    private static final String OWNER = "owner-elapsed";

    @Autowired private ChatMessageService chatMessageService;
    @Autowired private SessionRepository sessionRepository;
    @Autowired private WorkflowRepository workflowRepository;
    @Autowired private EntityManager entityManager;

    @Test
    void endedTurnsOfThatConversationCarryTheirElapsedTime() {
        sessionRepository.save(Session.builder()
                .sessionId(SESSION).userId(OWNER)
                .sessionStart(LocalDateTime.now())
                .sessionStatus(SessionStatus.active)
                .build());
        chatMessageService.save(OWNER, SESSION, ChatMessageRole.USER, "질문");
        LocalDateTime start = LocalDateTime.of(2026, 12, 4, 9, 0, 0);
        turn("wf-ended", SESSION, start, start.plusSeconds(12).plusNanos(400_000_000));
        turn("wf-running", SESSION, start, null);
        turn("wf-other", "sess-other", start, start.plusSeconds(3));
        entityManager.flush();

        ChatMessagePageDto page = chatMessageService.pageOf(OWNER, SESSION, 0, 20);

        assertThat(page.turnElapsedMs()).isEqualTo(Map.of("wf-ended", 12_400L));
    }

    private void turn(String workflowId, String sessionId, LocalDateTime start, LocalDateTime end) {
        workflowRepository.save(Workflow.builder()
                .workflowId(workflowId).sessionId(sessionId)
                .workflowStatus(end == null ? WorkflowStatus.active : WorkflowStatus.completed)
                .workflowStart(start).workflowEnd(end)
                .build());
    }
}
