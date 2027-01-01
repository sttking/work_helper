package com.daquv.quvi.migration.boot;


import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.StartupCorrectionRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.workflow.QuviBotSessionStore;

import jakarta.persistence.EntityManager;

/**
 * Purpose: invariant — 콘솔 대화 session 의 짧은 값(Branch·agent 가 안 Branch·연 사람·Eval Run 횟수)이 text_store 칸에서 session 마다의
 * 행으로 옮겨질 때, 배포에 남아 있던 값은 기동 한 번으로 같은 값으로 읽히고(옛 칸은 남지 않는다), 읽지 못하는 값은 지워지고, 컬럼보다
 * 긴 값은 byte 로 재어 옛 칸에 남고 나머지 옮기기를 막지 않으며, 채널
 * 포인터 키의 칸은 건드리지 않고, 새 코드가 먼저 적은 값은 덮이지 않으며, 끝 표시가 선 뒤에는 다시 읽지 않는다.
 *
 * Rule: DL-A2
 */
class QuviBotSessionStateTableMigrationTest extends BaseIntegrationTest {

    private static final TextStoreEntityType TYPE = TextStoreEntityType.QUVIBOT_SESSION;

    @Autowired private QuviBotSessionStateTableMigration migration;
    @Autowired private TextStoreService textStoreService;
    @Autowired private StartupCorrectionRepository startupCorrections;
    @Autowired private QuviBotSessionStore store;
    @Autowired private EntityManager entityManager;

    private final String session = "bot-state-" + UUID.randomUUID();
    private final String pointerKey = "quvibot:bot-state-user:7";

    @BeforeEach
    void setUp() {
        startupCorrections.deleteById(QuviBotSessionStateTableMigration.MARKER_ID);
    }

    private void migrate() {
        migration.run(null);
        entityManager.flush();
        entityManager.clear();
    }

    private void old(String entityId, String field, String value) {
        textStoreService.write(TYPE, entityId, field, value);
    }
}
