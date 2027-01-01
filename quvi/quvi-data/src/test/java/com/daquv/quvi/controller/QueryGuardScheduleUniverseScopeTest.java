package com.daquv.quvi.controller;

import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.entity.QueryGuardRun;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.queryguard.QueryGuardRunService;
import com.daquv.quvi.service.queryguard.QueryGuardScheduleService;
import com.daquv.quvi.service.queryguard.QueryGuardSettingsResolver;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextImpl;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — Query Guard 단계를 DB Source 하나에 대고 돌리거나, 그 DB Source 의 실측을 끊거나, DB Source 에
 * 매인 단계의 오류 문장을 읽는 것은 호출자가 선 Universe 가 그 DB Source 를 묶었을 때만 된다. DB Source 를 가리지
 * 않는 자동 사이클의 단계는 배포 전체의 것이라 그대로 읽힌다.
 *
 * Rule: AR-I17
 */
class QueryGuardScheduleUniverseScopeTest {

    private static final long FOREIGN_CONN = 9L;
    private static final long FOREIGN_STEP = 100L;
    private static final long CYCLE_STEP = 200L;

    private final QueryGuardRunService runService = mock(QueryGuardRunService.class);
    private final UniverseScopeGuard guard = mock(UniverseScopeGuard.class);
    private final QueryGuardScheduleController controller = new QueryGuardScheduleController(
            runService, mock(QueryGuardScheduleService.class), guard, mock(QueryGuardSettingsResolver.class));

    @BeforeEach
    void foreignConnectionIsRefused() {
        doThrow(new BusinessException(ExceptionMessage.NOT_AUTHORIZED)).when(guard).requireConnection(FOREIGN_CONN);
        when(runService.getRunDetail(FOREIGN_STEP)).thenReturn(detailOf(
                QueryGuardRun.builder().id(FOREIGN_STEP).runId("r").stepName("execute")
                        .dbConnectionId(FOREIGN_CONN).build()));
        when(runService.getRunDetail(CYCLE_STEP)).thenReturn(detailOf(
                QueryGuardRun.builder().id(CYCLE_STEP).runId("r").stepName("execute").build()));
        authenticateAs(QuviRole.UNIVERSE_ADMIN);
    }

    @AfterEach
    void clearAuth() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void anotherUniversesDbSourceIsRefusedOnEveryDbSourcePath() {
        assertRefused(() -> controller.runStep("execute", FOREIGN_CONN, null));
        assertRefused(() -> controller.runStep("revalidate", FOREIGN_CONN, "run-1"));
        assertRefused(() -> controller.cancelExecute(FOREIGN_CONN));
    }

    @Test
    void aStepOfAnotherUniversesDbSourceIsRefusedById() {
        assertRefused(() -> controller.runDetail(FOREIGN_STEP));
    }

    @Test
    void aStepBoundToNoDbSourceStaysReadable() {
        assertThat(controller.runDetail(CYCLE_STEP).getBody().getData().get("errorMessage"))
                .isEqualTo("timeout");
    }

    private static Map<String, Object> detailOf(QueryGuardRun run) {
        Map<String, Object> detail = new HashMap<>();
        detail.put("run", run);
        detail.put("errorMessage", "timeout");
        return detail;
    }

    private static void assertRefused(Runnable call) {
        assertThatThrownBy(call::run)
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getExceptionMessage()).isEqualTo(ExceptionMessage.NOT_AUTHORIZED));
    }

    private static void authenticateAs(QuviRole role) {
        User user = User.builder().userId("admin").userPwd("x").userNm("admin").build();
        QuviUserDetails details = new QuviUserDetails(user, EnumSet.of(role));
        SecurityContext ctx = new SecurityContextImpl();
        ctx.setAuthentication(new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
        SecurityContextHolder.setContext(ctx);
    }
}
