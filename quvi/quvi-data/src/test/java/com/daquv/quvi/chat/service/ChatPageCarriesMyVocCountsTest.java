package com.daquv.quvi.chat.service;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.chat.dto.ChatMessagePageDto;
import com.daquv.quvi.chat.entity.ChatMessageRole;
import com.daquv.quvi.chat.entity.ChatVoc;
import com.daquv.quvi.chat.repository.ChatVocRepository;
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
 * Purpose: invariant — 다시 연 대화의 한 페이지는 읽는 사람이 그 대화의 turn 마다 남긴 VOC 건수를 싣는다. 다른 사람이 낸 것과
 * 다른 대화의 turn 에 남긴 것은 세지 않는다.
 */
class ChatPageCarriesMyVocCountsTest extends BaseIntegrationTest {

    private static final String SESSION = "sess-voc-counts";
    private static final String OWNER = "owner-voc-counts";
    private static final Long UNIVERSE = 931_101L;

    @Autowired private ChatMessageService chatMessageService;
    @Autowired private SessionRepository sessionRepository;
    @Autowired private WorkflowRepository workflowRepository;
    @Autowired private ChatVocRepository chatVocRepository;
    @Autowired private EntityManager entityManager;

    @Test
    void thePageCarriesOnlyTheReadersOwnVocCountsOfThatConversation() {
        sessionRepository.save(Session.builder()
                .sessionId(SESSION).userId(OWNER)
                .sessionStart(LocalDateTime.now())
                .sessionStatus(SessionStatus.active)
                .build());
        chatMessageService.save(OWNER, SESSION, ChatMessageRole.USER, "질문");
        turn("wf-twice", SESSION);
        turn("wf-once", SESSION);
        turn("wf-none", SESSION);
        turn("wf-elsewhere", "sess-voc-counts-other");
        voc(OWNER, "wf-twice");
        voc(OWNER, "wf-twice");
        voc(OWNER, "wf-once");
        voc("someone-else", "wf-none");
        voc(OWNER, "wf-elsewhere");
        entityManager.flush();

        ChatMessagePageDto page = chatMessageService.pageOf(OWNER, SESSION, 0, 20);

        assertThat(page.myVocCounts()).isEqualTo(Map.of("wf-twice", 2L, "wf-once", 1L));
    }

    private void voc(String userId, String workflowId) {
        chatVocRepository.save(ChatVoc.builder().userId(userId).universeId(UNIVERSE).workflowId(workflowId)
                .registeredAt(LocalDateTime.of(2026, 12, 7, 9, 0)).build());
    }

    private void turn(String workflowId, String sessionId) {
        LocalDateTime start = LocalDateTime.of(2026, 12, 7, 8, 0);
        workflowRepository.save(Workflow.builder()
                .workflowId(workflowId).sessionId(sessionId)
                .workflowStatus(WorkflowStatus.completed)
                .workflowStart(start).workflowEnd(start.plusSeconds(3))
                .build());
    }
}
