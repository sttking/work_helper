package com.daquv.quvi.chat.service;

import com.daquv.quvi.chat.dto.ChatVocCreateRequest;
import com.daquv.quvi.chat.entity.ChatVoc;
import com.daquv.quvi.chat.repository.ChatVocRepository;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.issue.IssueService;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.workflow.TurnAccess;
import com.daquv.quvi.service.workflow.TurnUniverseResolver;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 일반 신고 등록은 신고자가 볼 수 있는 turn 만 가리킬 수 있다. 신고자와 신고된 답의 주인이 다른 채로
 *          볼 수 없는 turn 을 가리키는 길은 Notification 응답 링크 하나뿐이고(그 링크가 Universe 를 판정한다), 그 길은
 *          따로 둔 등록 입구로만 들어온다. 신고가 서는 Universe 도 요청이 아니라 등록하는 사람이 지금 선 Universe 다 — 다른
 *          Universe 를 실은 신고는 아무것도 남기지 않고 거절된다. 가리키는 turn 이 없는 신고는 등록되되 실린 대화는
 *          버려지고, 그 turn 의 대화가 아닌 대화를 실은 신고는 거절된다.
 *
 * Rule: VOC-C1, VOC-A5
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ChatVocReportsOnlyVisibleTurnTest {

    private static final Long UNIVERSE = 5L;
    private static final Long ANOTHER_UNIVERSE = 6L;

    @Mock private ChatVocRepository chatVocRepository;
    @Mock private WorkflowRepository workflowRepository;
    @Mock private ChatTextStoreService chatTextStoreService;
    @Mock private SettingService settingService;
    @Mock private UniverseService universeService;
    @Mock private IssueService issueService;
    @Mock private ApplicationEventPublisher eventPublisher;
    @Mock private TurnUniverseResolver turnUniverseResolver;

    private ChatVocService chatVocService;

    @BeforeEach
    void setUp() {
        chatVocService = new ChatVocService(chatVocRepository, workflowRepository,
                new TurnAccess(settingService, turnUniverseResolver, workflowRepository), chatTextStoreService, settingService,
                universeService, issueService, eventPublisher);
        when(chatVocRepository.save(any(ChatVoc.class))).thenAnswer(inv -> inv.getArgument(0));
        when(settingService.universeIdOf("reporter")).thenReturn(UNIVERSE);
        when(workflowRepository.findByWorkflowId("wf-1")).thenReturn(Optional.of(turnOf("someone-else")));
        when(turnUniverseResolver.universeOf(any(Workflow.class))).thenReturn(UNIVERSE);
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void aTurnTheReporterCannotSeeIsRefusedAndSavesNothing() {
        UserFixtures.setAuthentication(UserFixtures.createUser("reporter"));

        assertThatThrownBy(() -> chatVocService.create(request()))
                .isInstanceOf(BusinessException.class);
        verify(chatVocRepository, never()).save(any(ChatVoc.class));
    }

    @Test
    void theReportersOwnTurnIsRegistered() {
        UserFixtures.setAuthentication(UserFixtures.createUser("reporter"));
        when(workflowRepository.findByWorkflowId("wf-1")).thenReturn(Optional.of(turnOf("reporter")));

        chatVocService.create(request());

        verify(chatVocRepository).save(any(ChatVoc.class));
    }

    @Test
    void anOperatorRegistersAnotherUsersTurnOfTheirOwnUniverse() {
        UserFixtures.setAuthentication(UserFixtures.createUser("reporter"), Set.of(QuviRole.UNIVERSE_ADMIN));

        chatVocService.create(request());

        verify(chatVocRepository).save(any(ChatVoc.class));
    }

    @Test
    void anOperatorDoesNotRegisterAnotherUniversesTurn() {
        UserFixtures.setAuthentication(UserFixtures.createUser("reporter"), Set.of(QuviRole.UNIVERSE_ADMIN));
        when(turnUniverseResolver.universeOf(any(Workflow.class))).thenReturn(ANOTHER_UNIVERSE);

        assertThatThrownBy(() -> chatVocService.create(request()))
                .isInstanceOf(BusinessException.class);
        verify(chatVocRepository, never()).save(any(ChatVoc.class));
    }

    @Test
    void aUniverseTheReporterDoesNotStandInIsRefusedAndOpensNoIssue() {
        UserFixtures.setAuthentication(UserFixtures.createUser("reporter"));
        when(workflowRepository.findByWorkflowId("wf-1")).thenReturn(Optional.of(turnOf("reporter")));

        assertThatThrownBy(() -> chatVocService.create(
                new ChatVocCreateRequest("reporter", ANOTHER_UNIVERSE, "wf-1", null, "Q: 매출", "[사유] x")))
                .isInstanceOf(BusinessException.class);
        verify(chatVocRepository, never()).save(any(ChatVoc.class));
        verify(issueService, never()).openVoc(any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void aTurnThatIsNotStoredIsRefusedAndSavesNothing() {
        UserFixtures.setAuthentication(UserFixtures.createUser("reporter"));
        when(workflowRepository.findByWorkflowId("wf-1")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> chatVocService.create(request()))
                .isInstanceOf(BusinessException.class);
        verify(chatVocRepository, never()).save(any(ChatVoc.class));
    }

    @Test
    void aSessionOtherThanTheTurnsIsRefusedAndSavesNothing() {
        UserFixtures.setAuthentication(UserFixtures.createUser("reporter"));
        when(workflowRepository.findByWorkflowId("wf-1")).thenReturn(Optional.of(turnOf("reporter")));

        assertThatThrownBy(() -> chatVocService.create(
                new ChatVocCreateRequest("reporter", UNIVERSE, "wf-1", "sess-of-someone-else", "Q: 매출", "[사유] x")))
                .isInstanceOf(BusinessException.class);
        verify(chatVocRepository, never()).save(any(ChatVoc.class));
    }

    @Test
    void aSessionWithoutATurnIsRegisteredWithoutTheSession() {
        UserFixtures.setAuthentication(UserFixtures.createUser("reporter"));

        chatVocService.create(new ChatVocCreateRequest("reporter", UNIVERSE, null, "sess-1", "Q: 매출", "[사유] x"));

        ArgumentCaptor<ChatVoc> saved = ArgumentCaptor.forClass(ChatVoc.class);
        verify(chatVocRepository).save(saved.capture());
        assertThat(saved.getValue().getSessionId()).isNull();
    }

    @Test
    void theTurnsOwnSessionIsRegistered() {
        UserFixtures.setAuthentication(UserFixtures.createUser("reporter"));
        when(workflowRepository.findByWorkflowId("wf-1")).thenReturn(Optional.of(turnOf("reporter")));

        chatVocService.create(new ChatVocCreateRequest("reporter", UNIVERSE, "wf-1", "sess-1", "Q: 매출", "[사유] x"));

        verify(chatVocRepository).save(any(ChatVoc.class));
    }

    @Test
    void theNotificationLinkReportsTheCallersTurn() {
        UserFixtures.setAuthentication(UserFixtures.createUser("reporter"));

        chatVocService.createForNotification(request());

        verify(chatVocRepository).save(any(ChatVoc.class));
    }

    private static ChatVocCreateRequest request() {
        return new ChatVocCreateRequest("reporter", UNIVERSE, "wf-1", null, "Q: 매출", "[사유] x");
    }

    private static Workflow turnOf(String userId) {
        return Workflow.builder().workflowId("wf-1").sessionId("sess-1").userId(userId).universeId(UNIVERSE).build();
    }
}
