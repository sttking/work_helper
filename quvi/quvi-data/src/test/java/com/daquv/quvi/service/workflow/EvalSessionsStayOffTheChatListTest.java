package com.daquv.quvi.service.workflow;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.Session;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 2026-12-01, 후속 턴이 있는 Eval Case 를 돌린 대화가 실행한 사람의 chat 최근 항목 맨 위에 쌓이고, 눌러도
 * 빈 새 채팅 화면만 떴다. Eval 의 예약 접두어 session 은 표지 없이 쌓인 지난 실행 것까지 목록에서 빠지고, 그 사이에
 * 몰려 있어도 쪽은 채워진다.
 */
class EvalSessionsStayOffTheChatListTest extends BaseIntegrationTest {

    @Autowired private SessionService sessionService;

    private static final String OWNER = "eval-list-" + UUID.randomUUID();

    @Test
    void evalSessionsAreNotListed_evenWhenTheyCrowdThePage() {
        // 시각을 초 단위로 박는다 — now() 의 소수 초는 DB 에서 잘려, 그대로 커서로 쓰면 같은 행이 다시 읽힌다.
        LocalDateTime t = LocalDateTime.of(2026, 1, 1, 9, 0, 0);
        String chatOld = opened("chat-a-", t);
        for (int i = 1; i <= 30; i++) {
            opened(SessionService.EVAL_SESSION_PREFIX, t.plusSeconds(i));
        }
        // 접두어가 바뀌기 전에 쌓인 session 도 목록에 서지 않는다
        for (int i = 31; i <= 40; i++) {
            opened(SessionService.FORMER_EVAL_SESSION_PREFIX, t.plusSeconds(i));
        }
        String chatNew = opened("chat-b-", t.plusSeconds(41));

        List<Session> first = sessionService.findForSidebar(OWNER, null, null, PageRequest.of(0, 1));
        assertThat(first).extracting(Session::getSessionId).containsExactly(chatNew);
        List<Session> second = sessionService.findForSidebar(
                OWNER, SessionService.SessionCursor.of(first.get(0)), "질문", PageRequest.of(0, 1));
        assertThat(second).extracting(Session::getSessionId).containsExactly(chatOld);

        assertThat(sessionService.findForSidebar(OWNER, null, "질문", PageRequest.of(0, 50)))
                .extracting(Session::getSessionId).containsExactlyInAnyOrder(chatNew, chatOld);
    }

    private String opened(String prefix, LocalDateTime start) {
        Session s = sessionService.getOrCreate(prefix + UUID.randomUUID(), OWNER, "질문");
        s.setSessionStart(start);
        return s.getSessionId();
    }
}
