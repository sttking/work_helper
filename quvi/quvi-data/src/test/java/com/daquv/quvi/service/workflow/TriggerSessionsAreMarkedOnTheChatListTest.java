package com.daquv.quvi.service.workflow;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.Session;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — Conversation Trigger 가 연 대화는 사람이 연 대화 목록에서 빠져 Trigger 별 묶음으로 서고, 검색에는 함께 잡히며
 * 표지가 붙는다. 표지는 대화를 처음 열 때만 남고, 이미 있는 대화를 이어 써도 붙지 않는다.
 */
class TriggerSessionsAreMarkedOnTheChatListTest extends BaseIntegrationTest {

    @Autowired private SessionService sessionService;

    private static final String OWNER = "trigger-list-" + UUID.randomUUID();

    @Test
    void triggerSessionsLeaveTheChatListForTheirGroup_butSearchFindsThemMarked() {
        String trigger = UUID.randomUUID().toString();
        String chat = sessionService.getOrCreate("chat-" + UUID.randomUUID(), OWNER, "이번 달 수주").getSessionId();
        String first = sessionService.getOrCreate(Session.triggerSessionId(trigger, 1L), OWNER, "이번 달 수주",
                false, trigger).getSessionId();
        String second = sessionService.getOrCreate(Session.triggerSessionId(trigger, 2L), OWNER, "이번 달 수주",
                false, trigger).getSessionId();

        List<String> listed = ids(sessionService.findForSidebar(OWNER, null, null, PageRequest.of(0, 10)));
        List<String> searched = ids(sessionService.findForSidebar(OWNER, null, "이번 달", PageRequest.of(0, 10)));

        assertThat(listed).contains(chat).doesNotContain(first, second);
        assertThat(searched).contains(chat, first, second);
        assertThat(sessionService.findTriggerIds(searched)).containsOnlyKeys(first, second);
        assertThat(sessionService.triggerGroups(OWNER))
                .anySatisfy(g -> {
                    assertThat(g.triggerId()).isEqualTo(trigger);
                    assertThat(g.count()).isEqualTo(2);
                });
        assertThat(ids(sessionService.triggerSessions(OWNER, trigger, null, PageRequest.of(0, 10))))
                .containsExactlyInAnyOrder(first, second);
    }

    private static List<String> ids(List<Session> sessions) {
        return sessions.stream().map(Session::getSessionId).toList();
    }

    @Test
    void anExistingChatSessionDoesNotBecomeMarked() {
        String chat = sessionService.getOrCreate("chat-" + UUID.randomUUID(), OWNER, "재고").getSessionId();
        sessionService.getOrCreate(chat, OWNER, "재고 이어서", false, "t2");

        assertThat(sessionService.findTriggerIds(List.of(chat))).isEmpty();
    }
}
