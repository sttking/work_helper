package com.daquv.quvi.service.suggestion;

import com.daquv.quvi.dto.common.ErrorResponse;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.exception.GlobalExceptionHandler;
import com.daquv.quvi.exception.StatementRefusedException;
import com.daquv.quvi.service.dbbrowse.AgentSqlService;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.federation.federationsql.StatementSourcePlanner;
import com.daquv.quvi.service.sl.SlVersionQueryService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.slf4j.MDC;
import org.springframework.http.ResponseEntity;

import java.sql.SQLException;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — Gold SQL 실행 확인은 DB 가 그 문장을 거부한 사유(DB Proxy 가 실어 온 것 포함)만 원문 그대로 보이고, 그 원문이
 * [반영] 의 거절 사유가 된다. 연결·DB Proxy 전송·내부 오류는 Gold SQL 을 고칠 단서가 아니라 서버 사건이라, 거절로 바뀌지 않고
 * 5xx 로 올라가 본문에는 정해진 문구와 오류 ID 만 싣는다.
 *
 * Rule: SS-I9
 */
class AGoldSqlRunShowsOnlyTheDbsRefusalTest {

    private static final Long UNIVERSE = 1L;
    private static final String USER = "editor";
    private static final String SQL = "SELECT loan_exec_amt FROM loan";
    private static final String INTERNAL = "http://10.0.3.7:9100/query";

    private final AgentSqlService agentSql = mock(AgentSqlService.class);
    private GoldSqlRunCheck check;

    @BeforeEach
    void setUp() {
        MDC.put("requestId", "req-gold-1");
        DbSourceService dbSources = mock(DbSourceService.class);
        when(dbSources.defaultDbSourceForTurn(USER, UNIVERSE))
                .thenReturn(Optional.of(DbSource.builder().id(10L).build()));
        check = new GoldSqlRunCheck(agentSql, dbSources, mock(SlVersionQueryService.class),
                mock(StatementSourcePlanner.class));
    }

    @AfterEach
    void clear() {
        MDC.remove("requestId");
    }

    @Test
    void theDbsRefusalOfTheStatementIsShownAsIs() {
        failWith(new StatementRefusedException("Query Execution Failed: column \"loan_exec_amt\" does not exist",
                new SQLException("column does not exist")));

        GoldSqlRunCheck.Outcome outcome = check.run(UNIVERSE, USER, null, SQL);

        assertThat(outcome.ran()).isFalse();
        assertThat(outcome.error()).contains("loan_exec_amt");
        BusinessException refused = assertThrows(BusinessException.class, applying());
        assertThat(refused.getHttpStatus().is4xxClientError()).isTrue();
        assertThat(refused.getMessage()).contains("Gold SQL", "loan_exec_amt");
    }

    @Test
    void aRefusalTheDbProxyCarriedIsShownAsIs() {
        failWith(new BusinessException(ExceptionMessage.PROXY_QUERY_FAILED,
                "DB Proxy가 질의를 처리하지 못했습니다. (DB Proxy 응답: ERROR: column \"loan_exec_amt\" does not exist)"));

        assertThat(check.run(UNIVERSE, USER, null, SQL).error()).contains("loan_exec_amt");
    }

    @Test
    void aDbProxyTransportFailureIsAServerIncident() {
        failWith(new BusinessException(ExceptionMessage.EXTERNAL_SERVICE_ERROR,
                "프록시 질의 호출 실패 (" + INTERNAL + "): Connection refused"));

        assertServerIncident(() -> check.run(UNIVERSE, USER, null, SQL));
        assertServerIncident(applying());
    }

    @Test
    void aWrappedInternalErrorIsAServerIncident() {
        failWith(new IllegalStateException(new SQLException("Connection to " + INTERNAL + " refused")));

        assertServerIncident(() -> check.run(UNIVERSE, USER, null, SQL));
        assertServerIncident(applying());
    }

    private void failWith(RuntimeException failure) {
        when(agentSql.read(any(), anyInt(), anyInt(), anyBoolean())).thenThrow(failure);
    }

    private Executable applying() {
        return () -> check.requireRunnableChange(UNIVERSE, USER, null, SQL, List.of(), List.of(), null, List.of());
    }

    private static void assertServerIncident(Executable call) {
        BusinessException e = assertThrows(BusinessException.class, call);

        ResponseEntity<ErrorResponse<Void>> response = new GlobalExceptionHandler().handleBusinessException(e);
        assertThat(response.getStatusCode().is5xxServerError()).isTrue();
        assertThat(response.getBody().getMessage()).doesNotContain("10.0.3.7", "Connection", "SQLException")
                .contains("req-gold-1");
        assertThat(response.getBody().getErrorId()).isEqualTo("req-gold-1");
    }
}
