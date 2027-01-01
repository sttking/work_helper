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
 * Purpose: invariant — MCP 로 연 session 은 사람의 대화 목록에 서지 않는다. 그 대화의 주인은 MCP client 다(밖의
 * orchestrator, 그리고 chat 의 Orchestrator 가 맡긴 질문의 데이터 대화). 빼는 것은 그 session 뿐이다 — 아무리 많이 몰려
 * 있어도 쪽은 채워지고, 그보다 오래된 사람의 대화도 쪽 넘김으로 닿는다. 이미 chat 에서 연 session 을 MCP 가 이어 써도 그
 * 표시는 바뀌지 않는다.
 *
 * Rule: CV-I10b
 */
class McpSessionsStayOffTheChatListTest extends BaseIntegrationTest {

    @Autowired private SessionService sessionService;

    private static final String OWNER = "mcp-list-" + UUID.randomUUID();

    @Test
    void sessionsOpenedOverMcpAreNotListed_andThePageIsStillFilled() {
        String chatOld = sessionService.getOrCreate("chat-a-" + UUID.randomUUID(), OWNER, "지난달 매출").getSessionId();
        for (int i = 0; i < 3; i++) {
            sessionService.getOrCreate("mcp-" + i + "-" + UUID.randomUUID(), OWNER, "맡긴 질문 " + i, true);
        }
        String chatNew = sessionService.getOrCreate("chat-b-" + UUID.randomUUID(), OWNER, "이번 달 매출").getSessionId();

        List<String> listed = sessionService.findForSidebar(OWNER, null, null, PageRequest.of(0, 2)).stream()
                .map(Session::getSessionId).toList();

        assertThat(listed).containsExactlyInAnyOrder(chatOld, chatNew);
    }

    @Test
    void manyMcpSessionsNewerThanAChatConversationDoNotEndTheList() {
        // 시각을 초 단위로 박는다 — now() 의 소수 초는 DB 에서 잘려, 그대로 커서로 쓰면 같은 행이 다시 읽힌다.
        LocalDateTime t = LocalDateTime.of(2026, 1, 1, 9, 0, 0);
        String chatOld = opened("chat-d-", false, t);
        for (int i = 1; i <= 30; i++) {
            opened("mcp-many-" + i + "-", true, t.plusSeconds(i));
        }
        String chatNew = opened("chat-e-", false, t.plusSeconds(31));

        List<Session> first = sessionService.findForSidebar(OWNER, null, null, PageRequest.of(0, 1));
        assertThat(first).extracting(Session::getSessionId).containsExactly(chatNew);
        List<Session> second = sessionService.findForSidebar(
                OWNER, SessionService.SessionCursor.of(first.get(0)), null, PageRequest.of(0, 1));

        assertThat(second).extracting(Session::getSessionId).containsExactly(chatOld);
    }

    private String opened(String prefix, boolean viaMcp, LocalDateTime start) {
        Session s = sessionService.getOrCreate(prefix + UUID.randomUUID(), OWNER, "질문", viaMcp);
        s.setSessionStart(start);
        return s.getSessionId();
    }

    @Test
    void aChatSessionContinuedOverMcpStaysListed() {
        String chat = sessionService.getOrCreate("chat-c-" + UUID.randomUUID(), OWNER, "재고").getSessionId();
        sessionService.getOrCreate(chat, OWNER, "재고 이어서", true);

        assertThat(sessionService.findForSidebar(OWNER, null, null, PageRequest.of(0, 10)))
                .extracting(Session::getSessionId).contains(chat);
    }
}
