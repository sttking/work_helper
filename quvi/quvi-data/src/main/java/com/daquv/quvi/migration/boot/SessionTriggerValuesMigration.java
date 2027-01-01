package com.daquv.quvi.migration.boot;

import java.util.List;
import java.util.Map;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.SessionRepository;
import com.daquv.quvi.service.TextStoreService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * chat 대화에 딸린 세 값을 text_store 에서 한 번 옮긴다 — 대화를 연 Conversation Trigger 의 id(SESSION) 와 작업 계획을 쓴 turn
 * (QUVIBOT_SESSION) 은 그 대화 행의 컬럼으로 옮기고 옛 칸을 지운다. 화면이 아직 남기지 않은 Trigger turn(SESSION) 은 본문을 그대로
 * 두고 대화 행에 표시를 세운다. 다 옮기면 끝 표시를 남기고 그 뒤 기동은 아무것도 읽지 않는다.
 *
 * <p>컬럼에 이미 값이 있으면 덮지 않는다 — 새 코드가 먼저 쓴 값이다. 대화 행이 없는 칸은 옮길 자리가 없어 지운다 — 이 값들을
 * 쓰는 turn 은 모두 대화 행을 연 뒤에 돈다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SessionTriggerValuesMigration implements ApplicationRunner {

    static final String MARKER_ID = "session-trigger-values";

    // 옛 text_store 칸의 fieldName — 배포에 저장된 키라 바꾸지 않는다.
    static final String TRIGGER_FIELD = "conversationTrigger";
    static final String HELD_TURN_FIELD = "triggerTurn";
    static final String PLAN_TURN_FIELD = "planTurn";

    private static final int TRIGGER_ID_MAX = 36;
    private static final int WORKFLOW_ID_MAX = 255;
    private static final int PAGE = TextStoreService.IN_CHUNK;
    // 어떤 sessionId 보다 앞선다 — 빈 문자열은 Oracle 이 NULL 로 읽어 쓸 수 없다.
    private static final String BEFORE_ANY_ID = " ";

    private final TextStoreService textStoreService;
    private final SessionRepository sessionRepository;
    private final StartupCorrections startupCorrections;
    private final PlatformTransactionManager transactionManager;

    @Override
    public void run(ApplicationArguments args) {
        if (startupCorrections.done(MARKER_ID)) {
            return;
        }
        try {
            int moved = migrate();
            log.info("[SessionTriggerValues] 대화의 값 {}개를 옮김", moved);
        } catch (RuntimeException e) {
            // 표시가 없으니 다음 기동이 이어서 한다 — 한 쪽씩 커밋하고, 옮긴 값의 옛 칸은 지워져 다시 읽히지 않는다.
            log.error("[SessionTriggerValues] 옮기지 못함 — 다음 기동이 이어서 한다", e);
        }
    }

    /** 옮긴 값의 수. */
    int migrate() {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        int moved = 0;
        moved += pages(tx, TextStoreEntityType.SESSION, TRIGGER_FIELD, this::moveTriggerIds);
        moved += pages(tx, TextStoreEntityType.SESSION, HELD_TURN_FIELD, this::holdTurns);
        moved += pages(tx, TextStoreEntityType.QUVIBOT_SESSION, PLAN_TURN_FIELD, this::movePlanTurns);
        tx.executeWithoutResult(s -> startupCorrections.markDone(MARKER_ID));
        return moved;
    }

    private interface Page {
        int move(List<String> sessionIds);
    }

    private int pages(TransactionTemplate tx, TextStoreEntityType kind, String field, Page page) {
        int moved = 0;
        String after = BEFORE_ANY_ID;
        while (true) {
            List<String> ids = textStoreService.listEntityIdsWithField(kind, field, after, PAGE);
            if (ids.isEmpty()) {
                return moved;
            }
            Integer n = tx.execute(s -> page.move(ids));
            moved += n == null ? 0 : n;
            after = ids.get(ids.size() - 1);
        }
    }

    private int moveTriggerIds(List<String> sessionIds) {
        Map<String, String> values = textStoreService.readBatch(TextStoreEntityType.SESSION, sessionIds, TRIGGER_FIELD);
        int moved = 0;
        for (String sessionId : sessionIds) {
            String value = strippedOrNull(values.get(sessionId));
            if (value != null && value.length() <= TRIGGER_ID_MAX) {
                moved += sessionRepository.markConversationTrigger(sessionId, value);
            }
            textStoreService.deleteByField(TextStoreEntityType.SESSION, sessionId, TRIGGER_FIELD);
        }
        return moved;
    }

    private int holdTurns(List<String> sessionIds) {
        int held = 0;
        for (String sessionId : sessionIds) {
            if (sessionRepository.findBySessionId(sessionId).isEmpty()) {
                textStoreService.deleteByField(TextStoreEntityType.SESSION, sessionId, HELD_TURN_FIELD);
            } else if (sessionRepository.holdTriggerTurn(sessionId, Boolean.TRUE) == 1) {
                held++;
            }
        }
        return held;
    }

    private int movePlanTurns(List<String> sessionIds) {
        Map<String, String> values = textStoreService.readBatch(TextStoreEntityType.QUVIBOT_SESSION, sessionIds,
                PLAN_TURN_FIELD);
        int moved = 0;
        for (String sessionId : sessionIds) {
            String value = strippedOrNull(values.get(sessionId));
            if (value != null && value.length() <= WORKFLOW_ID_MAX) {
                moved += sessionRepository.adoptPlanTurn(sessionId, value);
            }
            textStoreService.deleteByField(TextStoreEntityType.QUVIBOT_SESSION, sessionId, PLAN_TURN_FIELD);
        }
        return moved;
    }

    private static String strippedOrNull(String raw) {
        return raw == null || raw.isBlank() ? null : raw.strip();
    }
}
