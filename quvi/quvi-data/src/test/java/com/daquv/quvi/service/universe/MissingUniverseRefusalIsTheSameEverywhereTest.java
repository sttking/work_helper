package com.daquv.quvi.service.universe;

import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.eval.AddEvalCasesRequest;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticJoinRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.repository.EvalCaseToolLimitRepository;
import com.daquv.quvi.repository.EvalRunRepository;
import com.daquv.quvi.repository.EvalRunResultRepository;
import com.daquv.quvi.repository.UniverseConfigRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.guardrail.GuardrailScope;
import com.daquv.quvi.service.sl.branch.SlBranchIdleService;
import com.daquv.quvi.service.sl.retrieval.ExpressionEvalCaseLabelLoader;
import com.daquv.quvi.service.eval.EvalCaseVersionService;
import com.daquv.quvi.service.eval.EvalCrudService;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: refactor-safety — 없는 Universe 를 가리킨 요청은 어느 창구로 들어와도 같은 404 와 같은 문구로 거절된다.
 * 창구마다 따로 쓴 거절이 status(400 대 404)와 문구에서 서로 갈라졌던 것을 다시 갈라지지 않게 잡는다.
 */
class MissingUniverseRefusalIsTheSameEverywhereTest {

    private static final Long MISSING = 404L;

    @AfterEach
    void clearAuth() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void scopeGateRefusesWithTheSharedRefusal() {
        UniverseScopeGuard guard = new UniverseScopeGuard(mock(SettingService.class), mock(UniverseService.class),
                mock(UniverseRepository.class), mock(LayerVersionRepository.class), mock(SemanticTableRepository.class),
                mock(SemanticColumnRepository.class), mock(SemanticExpressionRepository.class),
                mock(SemanticJoinRepository.class), mock(EvalCaseRepository.class), mock(EvalRunRepository.class),
                mock(EvalRunResultRepository.class));

        assertSharedRefusal(() -> guard.requireUniverse(MISSING));
    }

    @Test
    void evalCaseRegistrationRefusesWithTheSharedRefusal() {
        EvalCrudService service = new EvalCrudService(mock(EvalCaseRepository.class),
                mock(EvalCaseToolLimitRepository.class), mock(TextStoreService.class),
                mock(ExpressionEvalCaseLabelLoader.class), mock(UniverseService.class), mock(SettingService.class),
                mock(EvalCaseVersionService.class), null, null, null);

        assertSharedRefusal(() -> service.addEvalCases(new AddEvalCasesRequest(MISSING, 1L, List.of())));
    }

    @Test
    void branchIdleRuleRefusesWithTheSharedRefusal() {
        SlBranchIdleService service = new SlBranchIdleService(mock(UniverseConfigRepository.class),
                mock(LayerVersionRepository.class), mock(UniverseRepository.class), mock(AuditLogService.class),
                mock(PlatformTransactionManager.class), 1L);

        assertSharedRefusal(() -> service.save(MISSING, 30));
    }

    @Test
    void guardrailRevertRefusesWithTheSharedRefusal() {
        User user = UserFixtures.createUser("user1");
        UserFixtures.setAuthentication(user, Set.of(QuviRole.SYSTEM_ADMIN));
        SettingService settings = mock(SettingService.class);
        when(settings.universeIdOf("user1")).thenReturn(MISSING);
        GuardrailScope scope = new GuardrailScope(settings, mock(UniverseRepository.class));

        assertSharedRefusal(() -> scope.requireWriter(MISSING));
    }

    private static void assertSharedRefusal(ThrowingCallable call) {
        assertThatThrownBy(call)
                .isInstanceOf(BusinessException.class)
                .extracting("exceptionMessage", "message")
                .containsExactly(ExceptionMessage.NOT_FOUND, UniverseService.notFound(MISSING).getMessage());
    }
}
