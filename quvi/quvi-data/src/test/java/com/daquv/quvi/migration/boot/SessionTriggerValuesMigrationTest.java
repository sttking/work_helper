package com.daquv.quvi.migration.boot;

import com.daquv.quvi.repository.SessionRepository;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.Session;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.StartupCorrectionRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.workflow.SessionService;

import jakarta.persistence.EntityManager;

/**
 * Purpose: invariant — 대화를 연 Conversation Trigger 의 id 와 작업 계획을 쓴 turn 이 text_store 칸에서 그 대화 행으로 옮겨질 때,
 * 배포에 남아 있던 값은 기동 한 번으로 그 대화에 같은 값으로 서고(옛 칸은 남지 않는다), 화면이 아직 남기지 않은 Trigger turn 은
 * 업그레이드 뒤에도 그 대화의 주인이 처음 열 때 넘어가며, 새 코드가 먼저 적은 값은 덮이지 않고, 대화 행이 없는 칸은 지워지고,
 * 끝 표시가 선 뒤에는 다시 읽지 않는다.
 *
 * Rule: DL-A2
 */
class SessionTriggerValuesMigrationTest extends BaseIntegrationTest {

    private static final String OWNER = "trigger-values-mig-" + UUID.randomUUID();

    @Autowired private SessionTriggerValuesMigration migration;
    @Autowired private TextStoreService textStoreService;
    @Autowired private StartupCorrectionRepository startupCorrections;
    @Autowired private SessionService sessionService;
    @Autowired private SessionRepository sessionRepository;
    @Autowired private EntityManager entityManager;

    @BeforeEach
    void setUp() {
        startupCorrections.deleteById(SessionTriggerValuesMigration.MARKER_ID);
    }

    @Test
    void storedValuesLandOnTheirConversation_andAHeldTurnIsStillHandedOverOnce() {
        String triggerId = UUID.randomUUID().toString();
        String session = opened(Session.triggerSessionId(triggerId, 1L));
        old(TextStoreEntityType.SESSION, session, SessionTriggerValuesMigration.TRIGGER_FIELD, triggerId);
        old(TextStoreEntityType.SESSION, session, SessionTriggerValuesMigration.HELD_TURN_FIELD,
                "{\"question\":\"q\",\"response\":{\"text\":\"a\"}}");
        old(TextStoreEntityType.QUVIBOT_SESSION, session, SessionTriggerValuesMigration.PLAN_TURN_FIELD, "wf-plan");

        migrate();

        assertThat(sessionService.findTriggerIds(List.of(session))).containsEntry(session, triggerId);
        assertThat(sessionRepository.findPlanTurn(session)).contains("wf-plan");
        assertThat(sessionRepository.countTriggerTurnHeld(session, Boolean.TRUE)).isEqualTo(1);
        assertThat(textStoreService.read(TextStoreEntityType.SESSION, session,
                SessionTriggerValuesMigration.TRIGGER_FIELD)).isNull();
        assertThat(textStoreService.read(TextStoreEntityType.QUVIBOT_SESSION, session,
                SessionTriggerValuesMigration.PLAN_TURN_FIELD)).isNull();
        assertThat(startupCorrections.existsById(SessionTriggerValuesMigration.MARKER_ID)).isTrue();
    }

    @Test
    void aValueTheNewCodeWroteIsKept_cellsWithoutAConversationGo_andAFinishedRunReadsNothing() {
        String triggerId = UUID.randomUUID().toString();
        String written = sessionService.getOrCreate(Session.triggerSessionId(triggerId, 2L), OWNER, "질문", false, triggerId)
                .getSessionId();
        old(TextStoreEntityType.SESSION, written, SessionTriggerValuesMigration.TRIGGER_FIELD, UUID.randomUUID().toString());
        String gone = Session.triggerSessionId(UUID.randomUUID().toString(), 3L);
        old(TextStoreEntityType.SESSION, gone, SessionTriggerValuesMigration.HELD_TURN_FIELD, "{\"question\":\"q\"}");
        String late = opened("late-" + UUID.randomUUID());

        migrate();
        old(TextStoreEntityType.QUVIBOT_SESSION, late, SessionTriggerValuesMigration.PLAN_TURN_FIELD, "wf-late");
        migrate();

        assertThat(sessionService.findTriggerIds(List.of(written))).containsEntry(written, triggerId);
        assertThat(textStoreService.read(TextStoreEntityType.SESSION, gone,
                SessionTriggerValuesMigration.HELD_TURN_FIELD)).isNull();
        assertThat(sessionRepository.findPlanTurn(late)).isEmpty();
    }

    private String opened(String sessionId) {
        return sessionService.getOrCreate(sessionId, OWNER, "질문").getSessionId();
    }

    private void migrate() {
        migration.run(null);
        entityManager.flush();
        entityManager.clear();
    }

    private void old(TextStoreEntityType kind, String sessionId, String field, String value) {
        textStoreService.write(kind, sessionId, field, value);
    }
}
