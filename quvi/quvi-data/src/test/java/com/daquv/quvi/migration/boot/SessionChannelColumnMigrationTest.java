package com.daquv.quvi.migration.boot;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.Session;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.SessionRepository;
import com.daquv.quvi.repository.StartupCorrectionRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.workflow.SessionService;

import jakarta.persistence.EntityManager;

/**
 * Purpose: invariant — 대화를 연 channel 의 표지가 text_store 칸에서 대화 행의 컬럼으로 옮겨질 때, 배포에 남아 있던 표지는 기동 한
 * 번으로 그 대화의 행에 같은 값으로 서서 그 대화는 여전히 chat 목록에 서지 않고(표지 없는 대화는 그대로 서고), 새 코드가 먼저 적은
 * 표지는 덮이지 않으며, 끝 표시가 선 뒤에는 다시 읽지 않는다.
 *
 * Rule: DL-A2
 */
class SessionChannelColumnMigrationTest extends BaseIntegrationTest {

    private static final String OWNER = "channel-mig-" + UUID.randomUUID();

    @Autowired private SessionChannelColumnMigration migration;
    @Autowired private TextStoreService textStoreService;
    @Autowired private StartupCorrectionRepository startupCorrections;
    @Autowired private SessionRepository sessionRepository;
    @Autowired private SessionService sessionService;
    @Autowired private EntityManager entityManager;

    @BeforeEach
    void setUp() {
        startupCorrections.deleteById(SessionChannelColumnMigration.MARKER_ID);
    }

    @Test
    void storedMarksLandOnTheirOwnSessionsRowAndKeepThemOffTheList() {
        String mcp = opened("mcp-");
        String check = opened("starter-verify-");
        String chat = opened("chat-");
        old(mcp, "mcp");
        old(check, "starter-verify");

        migration.run(null);
        entityManager.flush();
        entityManager.clear();

        assertThat(channel(mcp)).isEqualTo("mcp");
        assertThat(channel(check)).isEqualTo("starter-verify");
        assertThat(channel(chat)).isNull();
        assertThat(sessionService.findForSidebar(OWNER, null, null, PageRequest.of(0, 10)))
                .extracting(Session::getSessionId).containsExactly(chat);
        assertThat(startupCorrections.existsById(SessionChannelColumnMigration.MARKER_ID)).isTrue();
    }

    @Test
    void aMarkTheNewCodeAlreadyWroteIsKeptAndAFinishedRunReadsNothing() {
        String written = sessionService.getOrCreate("mcp-new-" + UUID.randomUUID(), OWNER, "질문", true).getSessionId();
        String late = opened("late-");
        old(written, "starter-verify");

        migration.run(null);
        old(late, "mcp");
        migration.run(null);
        entityManager.flush();
        entityManager.clear();

        assertThat(channel(written)).isEqualTo("mcp");
        assertThat(channel(late)).isNull();
    }

    private String opened(String prefix) {
        return sessionService.getOrCreate(prefix + UUID.randomUUID(), OWNER, "질문").getSessionId();
    }

    private void old(String sessionId, String channel) {
        textStoreService.write(TextStoreEntityType.SESSION, sessionId, SessionChannelColumnMigration.CHANNEL_FIELD, channel);
    }

    private String channel(String sessionId) {
        return sessionRepository.findBySessionId(sessionId).map(Session::getChannel).orElse(null);
    }
}
