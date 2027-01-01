package com.daquv.quvi.controller;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;

import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.dto.session.SessionPageResponse;
import com.daquv.quvi.entity.Session;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.nl2sql.Nl2sqlResultRowsService;
import com.daquv.quvi.service.nl2sql.Nl2sqlRowsFileService;
import com.daquv.quvi.service.workflow.SessionService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: boundary — 대화 목록 계열 GET 은 quvi-data 의 다른 엔드포인트와 같은 {@code SuccessResponse} 봉투로 답한다. 손으로 만든
 * {@code status/result} 봉투를 되살리면 호출하는 쪽이 봉투 모양을 둘로 읽어야 하고, 실패({@code ErrorResponse})와 성공의 모양도 갈린다.
 */
class WorkflowControllerSessionEnvelopeTest {

    private static final String USER = "kim";
    private final SessionService sessions = mock(SessionService.class);
    private final WorkflowController controller = new WorkflowController(sessions, mock(Nl2sqlResultRowsService.class),
            mock(Nl2sqlRowsFileService.class), mock(SettingService.class));

    @BeforeEach
    void signIn() {
        UserFixtures.setAuthentication(UserFixtures.createUser(USER), Set.of());
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    private static Session session(String id) {
        return Session.builder().sessionId(id).sessionStart(LocalDateTime.of(2026, 11, 3, 9, 0, 0)).build();
    }

    @Test
    void theSidebarListComesBackInsideTheSuccessEnvelopeWithItsPagingFields() {
        when(sessions.findForSidebar(any(), any(), any(), any())).thenReturn(List.of(session("s1"), session("s2")));

        ResponseEntity<SuccessResponse<SessionPageResponse>> response = controller.getSessions(null, null, 1);

        assertThat(response.getBody().isSuccess()).isTrue();
        SessionPageResponse page = response.getBody().getData();
        assertThat(page.result()).extracting(m -> m.get("session_id")).containsExactly("s1");
        assertThat(page.hasNextPage()).isTrue();
        assertThat(page.nextCursor()).isNotNull();
    }

    @Test
    void theTriggerGroupsAndTheSingleSessionUseTheSameEnvelope() {
        when(sessions.triggerGroups(USER)).thenReturn(List.of(
                new SessionService.TriggerGroup("trg-1", 3, LocalDateTime.of(2026, 11, 3, 9, 0, 0))));
        when(sessions.getOwnedSession("s1", USER)).thenReturn(session("s1"));

        List<Map<String, Object>> groups = controller.getTriggerGroups().getBody().getData();
        Map<String, Object> one = controller.getSession("s1").getBody().getData();

        assertThat(groups).singleElement().satisfies(g -> assertThat(g).containsEntry("trigger_id", "trg-1")
                .containsEntry("count", 3L));
        assertThat(one).containsEntry("session_id", "s1");
    }
}
