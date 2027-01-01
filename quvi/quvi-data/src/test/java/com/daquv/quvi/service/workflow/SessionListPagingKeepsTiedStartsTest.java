package com.daquv.quvi.service.workflow;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.Session;
import com.daquv.quvi.entity.SessionStatus;
import com.daquv.quvi.repository.SessionRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 같은 시각에 열린 대화가 쪽 경계에 걸리면 chat 목록과 Trigger 대화 목록의 다음 쪽에서 통째로 빠졌다
 * (커서가 시작 시각뿐이라 "그 시각보다 이전" 만 읽었다). 쪽을 끝까지 넘기면 모든 대화가 한 번씩 나와야 한다.
 */
class SessionListPagingKeepsTiedStartsTest extends BaseIntegrationTest {

    @Autowired private SessionService sessionService;
    @Autowired private SessionRepository sessionRepository;

    private static final LocalDateTime SAME_SECOND = LocalDateTime.of(2026, 1, 1, 9, 0, 0);

    @Test
    void chatListPagesThroughSessionsThatShareAStartTime() {
        String owner = "tie-chat-" + UUID.randomUUID();
        List<String> all = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            all.add(save("chat-" + i + "-" + UUID.randomUUID(), owner, SAME_SECOND).getSessionId());
        }
        all.add(save("chat-older-" + UUID.randomUUID(), owner, SAME_SECOND.minusSeconds(1)).getSessionId());

        List<String> seen = new ArrayList<>();
        SessionService.SessionCursor cursor = null;
        for (int guard = 0; guard < 10; guard++) {
            List<Session> page = sessionService.findForSidebar(owner, cursor, null, PageRequest.of(0, 2));
            if (page.isEmpty()) {
                break;
            }
            page.forEach(s -> seen.add(s.getSessionId()));
            cursor = SessionService.SessionCursor.of(page.get(page.size() - 1));
        }

        assertThat(seen).containsExactlyInAnyOrderElementsOf(all);
    }

    @Test
    void triggerListPagesThroughSessionsThatShareAStartTime() {
        String owner = "tie-trigger-" + UUID.randomUUID();
        String trigger = UUID.randomUUID().toString();
        List<String> all = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            all.add(save(Session.triggerSessionId(trigger, i), owner, SAME_SECOND).getSessionId());
        }

        List<String> seen = new ArrayList<>();
        SessionService.SessionCursor cursor = null;
        for (int guard = 0; guard < 10; guard++) {
            List<Session> page = sessionService.triggerSessions(owner, trigger, cursor, PageRequest.of(0, 2));
            if (page.isEmpty()) {
                break;
            }
            page.forEach(s -> seen.add(s.getSessionId()));
            cursor = SessionService.SessionCursor.of(page.get(page.size() - 1));
        }

        assertThat(seen).containsExactlyInAnyOrderElementsOf(all);
    }

    @Test
    void cursorSurvivesItsTextForm_andALegacyTimeOnlyCursorStillParses() {
        LocalDateTime withFraction = SAME_SECOND.withNano(123_456_000);
        SessionService.SessionCursor c = new SessionService.SessionCursor(withFraction, "chat-a,b");

        assertThat(SessionService.SessionCursor.parse(c.format())).isEqualTo(c);
        assertThat(SessionService.SessionCursor.parse("2026-01-01 09:00:00"))
                .isEqualTo(new SessionService.SessionCursor(SAME_SECOND, ""));
    }

    private Session save(String sessionId, String owner, LocalDateTime start) {
        return sessionRepository.save(Session.builder()
                .sessionId(sessionId).userId(owner).sessionStart(start).sessionStatus(SessionStatus.active).build());
    }
}
