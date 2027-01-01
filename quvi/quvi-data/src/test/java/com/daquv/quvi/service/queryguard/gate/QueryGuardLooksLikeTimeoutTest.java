package com.daquv.quvi.service.queryguard.gate;

import com.daquv.quvi.client.egress.EgressHttpException;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.exception.StatementRefusedException;
import com.google.cloud.bigquery.BigQueryError;
import com.google.cloud.bigquery.BigQueryException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import java.sql.SQLException;
import java.sql.SQLInvalidAuthorizationSpecException;
import java.sql.SQLSyntaxErrorException;
import java.sql.SQLTimeoutException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 연결 timeout·락 대기 timeout 이 "문장이 캡을 넘겨 끊겼다"로 읽혀 DB 장애나 락 경합 때
 * 동시에 도는 문장이 모두 느린 증거로 남고 BLOCKED 로 내려가던 문제. 문장이 시작되기 전이거나 락을 기다리던
 * 중의 timeout 은 느리다는 증거가 아니고, 문장을 끊은 timeout 은 그대로 증거다. 객체 이름에 "timeout" 이 든
 * 문법·권한 오류도 같은 이유로 느린 증거가 아니다. vendor code 1013 은 Oracle 에서만 취소이고, 다른 dialect 의
 * 1013(SQL Server 의 FROM 같은 노출 이름 오류 등)은 느린 증거가 아니다. BigQuery job 이 상한에 끊긴 라이브 실행은 문구가
 * "timed out" 이라 증거로 읽히지 않아 측정 실행에서만 남던 문제(#9270)도 막는다. DB Proxy 가 끊은 실행이 응답 대기
 * 상한·504·"timed out" 문구로 와서 가장 느린 문장이 실측 없음으로 남던 문제(#12594)도 같다.
 * Salesforce 가 오래 도는 질의를 끊은 답은 문장 거절과 같은 400 이라 실측 없음으로 남던 문제(#13346)도 막는다.
 */
class QueryGuardLooksLikeTimeoutTest {

    @Test
    @DisplayName("드라이버가 문장을 끊은 timeout 은 느린 증거다 — 타입·SQLSTATE·vendor code·cause 안쪽 read timeout")
    void statementCut_isTimeout() {
        assertThat(QueryGuardGateService.looksLikeTimeout(new SQLTimeoutException("cancelled"), DbType.MSSQL)).isTrue();
        assertThat(QueryGuardGateService.looksLikeTimeout(new SQLException("canceling statement", "57014"),
                DbType.POSTGRESQL)).isTrue();
        assertThat(QueryGuardGateService.looksLikeTimeout(
                new SQLException("ORA-01013: user requested cancel", "72000", 1013), DbType.ORACLE)).isTrue();
        assertThat(QueryGuardGateService.looksLikeTimeout(new SQLException("user requested cancel", "72000", 1013),
                DbType.ORACLE)).isTrue();
        assertThat(QueryGuardGateService.looksLikeTimeout(
                new SQLException("Communications link failure", new SocketTimeoutException("Read timed out")),
                DbType.MYSQL)).isTrue();
        assertThat(QueryGuardGateService.looksLikeTimeout(new RuntimeException("504 Gateway Timeout"), null)).isTrue();
    }

    @Test
    @DisplayName("BigQuery job 이 상한에 끊긴 라이브 실행은 느린 증거다 — 문구가 timeout 이 아니라 reason 으로 온다")
    void bigQueryJobStoppedAtItsLimit_isTimeout() {
        assertThat(QueryGuardGateService.looksLikeTimeout(new StatementRefusedException(
                "BigQuery 쿼리 실행 실패: Job execution was cancelled: Job timed out after 1 sec",
                new BigQueryException(List.of(new BigQueryError("stopped", null,
                        "Job execution was cancelled: Job timed out after 1 sec")))), DbType.BIGQUERY)).isTrue();
        assertThat(QueryGuardGateService.looksLikeTimeout(new StatementRefusedException(
                "BigQuery 쿼리 실행 실패: Syntax error: Unexpected end of script",
                new BigQueryException(400, "Syntax error", new BigQueryError("invalidQuery", null,
                        "Syntax error: Unexpected end of script"))), DbType.BIGQUERY)).isFalse();
    }

    @Test
    @DisplayName("Salesforce 가 오래 돈다고 끊은 400 은 느린 증거다 — 문장을 거절한 400 은 아니다")
    void salesforceQueryTimeout_isTimeout() {
        assertThat(QueryGuardGateService.looksLikeTimeout(salesforceRefused("QUERY_TIMEOUT",
                "Your query request was running for too long."), DbType.SALESFORCE)).isTrue();
        assertThat(QueryGuardGateService.looksLikeTimeout(salesforceRefused("INVALID_FIELD",
                "No such column 'QUERY_TIMEOUT__c' on entity 'Contact'."), DbType.SALESFORCE)).isFalse();
    }

    @Test
    @DisplayName("DB Proxy 응답 대기 상한과 504 는 느린 증거다 — 연결 시간 초과는 아니다")
    void proxyTransportCut_isTimeout() {
        assertThat(QueryGuardGateService.looksLikeTimeout(
                proxyCallFailed(new HttpTimeoutException("request timed out")), DbType.POSTGRESQL)).isTrue();
        assertThat(QueryGuardGateService.looksLikeTimeout(proxyCallFailed(new EgressHttpException(504,
                "HTTP 504 from http://gateway/sql: <html><h1>504 Gateway Time-out</h1></html>")),
                DbType.POSTGRESQL)).isTrue();
        assertThat(QueryGuardGateService.looksLikeTimeout(proxyCallFailed(new EgressHttpException(500,
                "HTTP 500 from http://gateway/sql: Query timed out")), DbType.POSTGRESQL)).isTrue();

        assertThat(QueryGuardGateService.looksLikeTimeout(
                proxyCallFailed(new HttpConnectTimeoutException("HTTP connect timed out")), DbType.POSTGRESQL)).isFalse();
        assertThat(QueryGuardGateService.looksLikeTimeout(
                proxyCallFailed(new IOException("Connection reset")), DbType.POSTGRESQL)).isFalse();
    }

    @ParameterizedTest
    @DisplayName("DB Proxy 가 문구로만 알린 끊김은 대소문자와 상관없이 느린 증거다")
    @ValueSource(strings = {
            "Query timed out", "QUERY TIMED OUT", "Statement Timeout", "Query cancelled",
            "canceling statement due to user request", "canceling statement due to statement timeout",
            "ORA-01013: user requested cancel of current operation",
            "Query execution was interrupted, maximum statement execution time exceeded",
            "Query execution was interrupted (max_statement_time exceeded)"})
    void proxyReportedCut_isTimeout(String raw) {
        assertThat(QueryGuardGateService.looksLikeTimeout(proxyReported(raw), DbType.POSTGRESQL)).isTrue();
    }

    @ParameterizedTest
    @DisplayName("DB Proxy 가 알린 문법·권한 오류, 연결 실패, 락 대기는 느린 증거가 아니다")
    @ValueSource(strings = {
            "ORA-00942: table or view \"APP\".\"TIMEOUT_LOG\" does not exist",
            "column \"session_timeout\" does not exist", "permission denied for table timeout_stats",
            "syntax error at or near \"timeout\"",
            "Connection timed out", "connect timed out", "Login timeout expired",
            "Connection is not available, request timed out after 30000ms.",
            "canceling statement due to lock timeout", "Lock wait timeout exceeded; try restarting transaction",
            "Lock request time out period exceeded.", "division by zero"})
    void proxyReportedOtherFailure_isNotTimeout(String raw) {
        assertThat(QueryGuardGateService.looksLikeTimeout(proxyReported(raw), DbType.POSTGRESQL)).isFalse();
    }

    private static StatementRefusedException salesforceRefused(String errorCode, String message) {
        String body = "[{\"message\":\"" + message + "\",\"errorCode\":\"" + errorCode + "\"}]";
        return new StatementRefusedException("Salesforce 가 질의를 거절했습니다 — " + errorCode + ": " + message,
                new EgressHttpException(400, "HTTP 400 from https://example.my.salesforce.com: " + body, body));
    }

    private static BusinessException proxyCallFailed(IOException cause) {
        return new BusinessException(ExceptionMessage.EXTERNAL_SERVICE_ERROR,
                "프록시 호출 실패: " + cause.getMessage(), cause);
    }

    private static BusinessException proxyReported(String raw) {
        return new BusinessException(ExceptionMessage.PROXY_QUERY_FAILED,
                "DB Proxy가 질의를 처리하지 못했습니다. (DB Proxy 응답: " + raw + ")");
    }

    @Test
    @DisplayName("vendor code 1013 은 Oracle 이 아니면 느린 증거가 아니다 — 객체 이름에 timeout 이 들어 있어도")
    void vendorCode1013_isTimeoutOnlyOnOracle() {
        assertThat(QueryGuardGateService.looksLikeTimeout(new SQLException(
                "The objects \"orders\" and \"orders\" in the FROM clause have the same exposed names.", "S0001", 1013),
                DbType.MSSQL)).isFalse();
        assertThat(QueryGuardGateService.looksLikeTimeout(new SQLException(
                "The objects \"timeout_log\" and \"timeout_log\" in the FROM clause have the same exposed names.",
                "S0001", 1013), DbType.MSSQL)).isFalse();
        assertThat(QueryGuardGateService.looksLikeTimeout(new SQLException(
                "Can't get status of './data/t1' (errno: 2)", "HY000", 1013), DbType.MYSQL)).isFalse();
        assertThat(QueryGuardGateService.looksLikeTimeout(new SQLException("error", "XX000", 1013),
                DbType.POSTGRESQL)).isFalse();
    }

    @Test
    @DisplayName("문장이 시작되기 전의 연결·로그인 timeout 은 느린 증거가 아니다")
    void connectPhase_isNotTimeout() {
        assertThat(QueryGuardGateService.looksLikeTimeout(new SocketTimeoutException("connect timed out"),
                DbType.POSTGRESQL)).isFalse();
        assertThat(QueryGuardGateService.looksLikeTimeout(
                new SQLException("Communications link failure", new SocketTimeoutException("Connect timed out")),
                DbType.MYSQL)).isFalse();
        assertThat(QueryGuardGateService.looksLikeTimeout(new SQLException("connection timeout"), DbType.POSTGRESQL))
                .isFalse();
        assertThat(QueryGuardGateService.looksLikeTimeout(new SQLException("Login timeout expired"), DbType.MSSQL))
                .isFalse();
    }

    @Test
    @DisplayName("락 대기 timeout 은 느린 증거가 아니다 — 문구·MySQL 1205·PG 55P03·SQL Server 1222")
    void lockWait_isNotTimeout() {
        assertThat(QueryGuardGateService.looksLikeTimeout(
                new SQLException("Lock wait timeout exceeded; try restarting transaction", "40001", 1205),
                DbType.MYSQL)).isFalse();
        assertThat(QueryGuardGateService.looksLikeTimeout(
                new SQLException("could not obtain lock on row", "55P03"), DbType.POSTGRESQL)).isFalse();
        assertThat(QueryGuardGateService.looksLikeTimeout(
                new SQLException("Lock request time out period exceeded.", "S0051", 1222), DbType.MSSQL)).isFalse();
        assertThat(QueryGuardGateService.looksLikeTimeout(
                new RuntimeException("wrapped", new SQLTimeoutException("Lock wait timeout exceeded")), DbType.MYSQL))
                .isFalse();
    }

    @Test
    @DisplayName("문법·권한 오류는 메시지에 timeout 이 들어 있어도 느린 증거가 아니다 — 타입·SQLSTATE class·vendor code")
    void syntaxOrPermission_isNotTimeout_evenWhenMessageSaysTimeout() {
        assertThat(QueryGuardGateService.looksLikeTimeout(
                new SQLException("ERROR: column \"session_timeout\" does not exist", "42703"), DbType.POSTGRESQL))
                .isFalse();
        assertThat(QueryGuardGateService.looksLikeTimeout(
                new SQLSyntaxErrorException("ORA-00942: table or view \"APP\".\"TIMEOUT_LOG\" does not exist", "42000",
                        942), DbType.ORACLE)).isFalse();
        assertThat(QueryGuardGateService.looksLikeTimeout(
                new SQLException("Unknown column 'idle_timeout' in 'field list'", "42S22", 1054), DbType.MYSQL))
                .isFalse();
        assertThat(QueryGuardGateService.looksLikeTimeout(
                new SQLException("Invalid object name 'dbo.timeout_events'.", "S0002", 208), DbType.MSSQL)).isFalse();
        assertThat(QueryGuardGateService.looksLikeTimeout(
                new SQLException("The SELECT permission was denied on the object 'TimeoutAudit'.", "S0005", 229),
                DbType.MSSQL)).isFalse();
        assertThat(QueryGuardGateService.looksLikeTimeout(
                new SQLInvalidAuthorizationSpecException("Access denied for user 'timeout_reader'", "28000", 1045),
                DbType.MYSQL)).isFalse();
        assertThat(QueryGuardGateService.looksLikeTimeout(
                new RuntimeException("wrapped", new SQLException("permission denied for table timeout_stats", "42501")),
                DbType.POSTGRESQL)).isFalse();
    }

    @Test
    @DisplayName("timeout 과 무관한 실패는 느린 증거가 아니다")
    void unrelatedFailure_isNotTimeout() {
        assertThat(QueryGuardGateService.looksLikeTimeout(new SQLException("syntax error", "42601"), DbType.POSTGRESQL))
                .isFalse();
        assertThat(QueryGuardGateService.looksLikeTimeout(null, null)).isFalse();
    }
}
