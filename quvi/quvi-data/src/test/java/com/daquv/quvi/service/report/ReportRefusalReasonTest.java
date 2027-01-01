package com.daquv.quvi.service.report;

import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.exception.RefusedBeforeExecutionException;
import org.junit.jupiter.api.Test;

import java.sql.SQLTimeoutException;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 보고서 dataset 실행이 거절(관문 거부·실행 주체 전환 실패)로 끝나면 그 사유가 실행 결과에 실려 화면까지
 * 간다. 일시적 실행 실패는 같은 4xx 라도 거절이 아니라 사유를 싣지 않는다 — 갱신이 그것을 거절로 읽으면 옛 스냅샷을 지운다.
 *
 * Rule: SX-C2
 */
class ReportRefusalReasonTest {

    @Test
    void aGateRefusalCarriesItsReason() {
        assertThat(ReportService.refusalOf(new RefusedBeforeExecutionException(ExceptionMessage.NOT_AUTHORIZED,
                "이 표를 읽을 권한이 없습니다"))).isEqualTo("이 표를 읽을 권한이 없습니다");
        assertThat(ReportService.refusalOf(new RefusedBeforeExecutionException(ExceptionMessage.INVALID_INPUT,
                "Only read-only queries are allowed."))).isEqualTo("Only read-only queries are allowed.");
    }

    @Test
    void aSubjectSwitchRefusalCarriesItsReason() {
        assertThat(ReportService.refusalOf(new RefusedBeforeExecutionException(ExceptionMessage.SQL_EXECUTION_FAILED,
                "실행 주체 'user1' 로 전환하지 못해 실행하지 않았습니다"))).contains("전환하지 못해");
    }

    @Test
    void aTransientExecutionFailureIsNotARefusal() {
        assertThat(ReportService.refusalOf(new BusinessException(ExceptionMessage.SQL_EXECUTION_FAILED,
                "Query Execution Failed: timeout", new SQLTimeoutException("timeout")))).isNull();
        assertThat(ReportService.refusalOf(new BusinessException(ExceptionMessage.PROXY_QUERY_FAILED,
                "DB Proxy 응답: connection reset"))).isNull();
        assertThat(ReportService.refusalOf(new BusinessException(ExceptionMessage.DB_CONNECTION_INACTIVE))).isNull();
        assertThat(ReportService.refusalOf(new BusinessException(ExceptionMessage.DB_CONNECTION_FAILED))).isNull();
        assertThat(ReportService.refusalOf(new IllegalStateException("pool exhausted"))).isNull();
    }
}
