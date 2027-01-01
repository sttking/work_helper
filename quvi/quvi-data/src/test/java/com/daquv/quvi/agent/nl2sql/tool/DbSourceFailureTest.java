package com.daquv.quvi.agent.nl2sql.tool;

import java.sql.SQLException;
import java.util.concurrent.CompletionException;

import org.junit.jupiter.api.Test;

import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 2026-10-19 질의 대상 Oracle 에 접속하지 못한(ORA-12170 TCP connect timeout) 턴에서
 * agent 가 문법만 바꿔 같은 실패를 되풀이했고, 답은 "데이터가 없을 수 있습니다" 로 나갔다. DB 에 닿지 못한
 * 실패가 일반 실행 오류(INTERNAL_ERROR)와 구분되지 않은 것이 출발점이다.
 *
 * Rule: WI-I12
 */
class DbSourceFailureTest {

    @Test
    void poolCreationFailure_isConnectionFailure_evenWhenWrapped() {
        BusinessException pool = new BusinessException(ExceptionMessage.DB_CONNECTION_FAILED,
                "Failed to create JdbcTemplate for connection ID: 1654 - ORA-12170",
                new SQLException("ORA-12170: Cannot connect"));

        assertThat(DbSourceFailure.codeOf(new CompletionException(pool)))
                .isEqualTo(ToolResponse.DB_CONNECTION_FAILED);
    }

    @Test
    void sqlStateClass08_isConnectionFailure() {
        // 이미 세워진 pool 이 실행 도중 끊긴 경우 — vendor 와 무관하게 SQLSTATE 08 로 온다
        RuntimeException wrapped = new RuntimeException("Query Execution Failed",
                new SQLException("IO Error: Connection reset", "08006", 17002));

        assertThat(DbSourceFailure.codeOf(wrapped)).isEqualTo(ToolResponse.DB_CONNECTION_FAILED);
    }

    @Test
    void inactiveSource_isItsOwnCode() {
        assertThat(DbSourceFailure.codeOf(new BusinessException(ExceptionMessage.DB_CONNECTION_INACTIVE)))
                .isEqualTo(ToolResponse.DB_CONNECTION_INACTIVE);
    }

    @Test
    void sqlTheDbRejected_isNotConnectionFailure() {
        // 문법·미존재 컬럼은 SQL 을 고치면 풀린다 — self-correction 입력으로 남아야 한다
        RuntimeException badSql = new RuntimeException("Query Execution Failed",
                new SQLException("ORA-00904: invalid identifier", "42000", 904));

        assertThat(DbSourceFailure.codeOf(badSql)).isNull();
        assertThat(DbSourceFailure.codeOf(new BusinessException(ExceptionMessage.INTERNAL_ERROR, "x")))
                .isNull();
    }

    @Test
    void noticeReadsBackAsItsCode() {
        // 응답의 errorCode 가 이 왕복으로 선다 — chat 화면이 그 code 로 화면 언어의 문구를 다시 쓴다
        for (String code : new String[] {ToolResponse.DB_CONNECTION_FAILED, ToolResponse.DB_CONNECTION_INACTIVE}) {
            assertThat(DbSourceFailure.codeOfNotice(DbSourceFailure.notice(code, null))).isEqualTo(code);
        }
        assertThat(DbSourceFailure.codeOfNotice("처리 중 오류가 발생했습니다.")).isNull();
    }

    @Test
    void responseReader_seesOnlyConnectionCodes() {
        assertThat(DbSourceFailure.codeOfResponse(
                ToolResponse.error(ToolResponse.DB_CONNECTION_FAILED, "ORA-12170")))
                .isEqualTo(ToolResponse.DB_CONNECTION_FAILED);
        assertThat(DbSourceFailure.codeOfResponse(
                ToolResponse.error(ToolResponse.INTERNAL_ERROR, "ORA-00904"))).isNull();
        assertThat(DbSourceFailure.codeOfResponse("{\"queryResult\":[],\"rowCount\":0}")).isNull();
        assertThat(DbSourceFailure.codeOfResponse("not json")).isNull();
    }
}
