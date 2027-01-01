package com.daquv.quvi.chat.service;

import java.util.Set;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.chat.dto.ChatVocCreateRequest;
import com.daquv.quvi.chat.entity.ChatVoc;
import com.daquv.quvi.chat.repository.ChatVocRepository;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.issue.IssueService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.LocalDateTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 신고를 가르는 것은 역할이 아니라 소유다. 철회는 신고를 남긴 본인만
 *          하며, 어떤 역할을 가져도 남의 신고를 이 경로로 내리지 못한다(운영자에게는 자기
 *          범위에 대한 삭제라는 다른 경로가 있고, 두 판정은 합쳐지지 않는다). 그리고 답변이
 *          달린 뒤에는 철회되지 않는다 — 운영자가 쓴 답변을 신고자가 지우는 일이 되기 때문이다.
 *          신고자는 등록하는 사람이다 — 본문에 남의 이름을 실어도 그 이름으로는 등록되지 않는다.
 *
 * Rule: AR-A6, VOC-C8, VOC-I6, VOC-I7
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ChatVocWithdrawOwnershipTest {

    private static final Long UNIVERSE = 5L;
    private static final String REPORTER = "reporter";
    private static final String SOMEONE_ELSE = "other";

    @Mock
    private ChatVocRepository chatVocRepository;

    @Mock
    private WorkflowRepository workflowRepository;

    @Mock
    private ChatTextStoreService chatTextStoreService;

    @Mock
    private SettingService settingService;

    @Mock
    private UniverseService universeService;

    @Mock
    private IssueService issueService;

    @Mock
    private ApplicationEventPublisher eventPublisher;

    @InjectMocks
    private ChatVocService chatVocService;

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void reporter_withdrawsOwnReport() {
        loginAs(REPORTER, Set.of());
        when(chatVocRepository.lockById(1L)).thenReturn(Optional.of(unansweredBy(REPORTER)));

        chatVocService.withdraw(1L);

        verify(chatVocRepository).delete(any(ChatVoc.class));
        verify(chatTextStoreService).deleteByEntity(any(), any());
    }

    @Test
    void someoneElsesReport_isRejected() {
        loginAs(SOMEONE_ELSE, Set.of());
        when(chatVocRepository.lockById(1L)).thenReturn(Optional.of(unansweredBy(REPORTER)));

        assertThatThrownBy(() -> chatVocService.withdraw(1L))
                .isInstanceOf(BusinessException.class);
        verify(chatVocRepository, never()).delete(any(ChatVoc.class));
    }

    /** 역할은 이 경로의 소유 판정을 넘지 못한다 — 운영자 삭제는 다른 경로다. */
    @Test
    void master_cannotWithdrawSomeoneElsesReport() {
        loginAs(SOMEONE_ELSE, UserFixtures.DEPLOYMENT_ADMIN_ROLES);
        when(chatVocRepository.lockById(1L)).thenReturn(Optional.of(unansweredBy(REPORTER)));

        assertThatThrownBy(() -> chatVocService.withdraw(1L))
                .isInstanceOf(BusinessException.class);
        verify(chatVocRepository, never()).delete(any(ChatVoc.class));
    }

    @Test
    void answeredReport_isNotWithdrawable() {
        loginAs(REPORTER, Set.of());
        ChatVoc answered = unansweredBy(REPORTER);
        answered.markAnswered(LocalDateTime.now());
        when(chatVocRepository.lockById(1L)).thenReturn(Optional.of(answered));

        assertThatThrownBy(() -> chatVocService.withdraw(1L))
                .isInstanceOf(BusinessException.class);
        verify(chatVocRepository, never()).delete(any(ChatVoc.class));
    }

    @Test
    void registeringUnderAnotherUsersName_isRejectedAndSavesNothing() {
        loginAs(SOMEONE_ELSE, Set.of());

        assertThatThrownBy(() -> chatVocService.create(
                new ChatVocCreateRequest(REPORTER, UNIVERSE, "wf-1", "sess-1", "Q: 매출", "[사유] x")))
                .isInstanceOf(BusinessException.class);
        verify(chatVocRepository, never()).save(any(ChatVoc.class));
    }

    @Test
    void theReporterIsTheCaller_evenWhenTheBodyNamesNoOne() {
        loginAs(REPORTER, Set.of());
        when(settingService.universeIdOf(REPORTER)).thenReturn(UNIVERSE);
        when(chatVocRepository.save(any(ChatVoc.class))).thenAnswer(inv -> inv.getArgument(0));

        chatVocService.create(new ChatVocCreateRequest(null, UNIVERSE, null, null, "Q: 매출", "[사유] x"));

        ArgumentCaptor<ChatVoc> saved = ArgumentCaptor.forClass(ChatVoc.class);
        verify(chatVocRepository).save(saved.capture());
        assertThat(saved.getValue().getUserId()).isEqualTo(REPORTER);
    }

    private static void loginAs(String userId, Set<QuviRole> roles) {
        UserFixtures.setAuthentication(UserFixtures.createUser(userId), roles);
    }

    private static ChatVoc unansweredBy(String userId) {
        return ChatVoc.builder()
                .userId(userId)
                .universeId(UNIVERSE)
                .workflowId("wf-1")
                .sessionId("sess-1")
                .registeredAt(LocalDateTime.now())
                .build();
    }
}
