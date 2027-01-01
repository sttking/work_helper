package com.daquv.quvi.service.suggestion;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.PlatformTransactionManager;

import com.daquv.quvi.agent.factory.ComponentFactory;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.suggestion.Suggestion;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.SignalEventRepository;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.agent.QuviRuntimeConfigurationProvider;
import com.daquv.quvi.service.signal.SignalPolicy;
import com.daquv.quvi.service.sl.SlVersionQueryService;
import com.daquv.quvi.service.sl.VersionWriteGuard;
import com.daquv.quvi.service.eval.EvalCrudService;
import com.daquv.quvi.service.user.UserRoleService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — <b>Suggestion 의 반영과 버림은 판정하는 역할(System Admin·Universe Admin·Semantic Layer 단계)만 한다.</b>
 * Auditor 는 큐를 읽고 카드를 세우지만, 화면을 거치지 않는 길(MCP 의 사람 답)로 와도 반영·버림이 거절되고 Suggestion 은
 * 미판정으로 남는다.
 *
 * Rule: SG-I11
 */
class OnlyAnOperatorJudgesASuggestionTest {

    private static final Long UNIVERSE = 1L;
    private static final String ID = "wf-1:SQL_AGENT:0";

    private final AtomicReference<Suggestion> stored = new AtomicReference<>();
    private final UserRoleService roles = mock(UserRoleService.class);
    private SuggestionApplyService service;

    @BeforeEach
    void setUp() {
        stored.set(new Suggestion(Suggestion.Source.SQL_AGENT, 0, UNIVERSE, "wf-1", "asker", "EditTable",
                Map.of("tableName", "ACCT", "description", "계좌"), "ACCT", "사용자가 정의했다", null, List.of(),
                Suggestion.Status.PENDING, null, null, null, null, LocalDateTime.now()));
        SuggestionStore store = mock(SuggestionStore.class);
        when(store.find(any(), anyString(), any(), anyInt())).thenAnswer(inv -> Optional.of(stored.get()));
        doAnswer(inv -> {
            stored.set(inv.getArgument(0));
            return null;
        }).when(store).replace(any());
        when(roles.rolesOfUserId("auditor")).thenReturn(QuviRole.expand(Set.of(QuviRole.AUDITOR)));
        when(roles.rolesOfUserId("admin")).thenReturn(QuviRole.expand(Set.of(QuviRole.UNIVERSE_ADMIN)));

        @SuppressWarnings("unchecked")
        ObjectProvider<ComponentFactory> factory = mock(ObjectProvider.class);
        service = new SuggestionApplyService(new SuggestionReviewService(store, mock(SignalEventRepository.class),
                new SignalPolicy()), mock(SlVersionQueryService.class), mock(QuviRuntimeConfigurationProvider.class),
                factory, mock(EvalCrudService.class), mock(GoldSqlRunCheck.class), mock(EvalCaseRepository.class),
                mock(TextStoreService.class), mock(VersionWriteGuard.class), roles,
                mock(PlatformTransactionManager.class));
    }

    @Test
    void anAuditorCanNeitherApplyNorDismiss_andTheSuggestionStaysPending() {
        assertRefused(() -> service.dismiss(UNIVERSE, ID, "중복", "auditor"));
        assertRefused(() -> service.apply(UNIVERSE, ID, 7L, null, false, "auditor"));

        assertThat(stored.get().status()).isEqualTo(Suggestion.Status.PENDING);
        assertThat(service.mayJudge("auditor")).isFalse();
    }

    @Test
    void anOperatorDismisses() {
        assertThat(service.mayJudge("admin")).isTrue();
        assertThat(service.dismiss(UNIVERSE, ID, "중복", "admin").status()).isEqualTo(Suggestion.Status.DISMISSED);
        assertThat(stored.get().status()).isEqualTo(Suggestion.Status.DISMISSED);
    }

    private static void assertRefused(Runnable call) {
        assertThatThrownBy(call::run)
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getExceptionMessage()).isEqualTo(ExceptionMessage.NOT_AUTHORIZED));
    }
}
