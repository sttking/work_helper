package com.daquv.quvi.service.document;

import java.math.BigDecimal;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.service.sql.DesignatedOperator;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.sqlast.dialect.Dialect;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.Mockito.mock;

/**
 * Purpose: invariant — 문서 읽기의 Document Key 조건은 실행할 DB Source 방언의 문자열 규칙으로 적히고, 그 방언에서
 * 리터럴 밖으로 샐 수 있는 키 값이면 문장을 보내지 않고 읽기를 거부한다. 관문의 읽기 전용 판정은 안쪽 문장만 보므로,
 * 키 값이 리터럴을 닫으면 덧붙은 SQL 이 Operator 권한으로 검사 없이 실행된다.
 */
class DocumentKeyLiteralFollowsTheDialectTest {

    private static final List<String> KEYS = List.of(DocumentQueryContract.KEY);

    @Test
    @DisplayName("MySQL — 역슬래시로 닫힘을 풀 수 있는 키 값은 읽기를 문장 갈래로 거부한다")
    void mysqlRefusesAKeyThatCouldCloseTheLiteral() {
        DocumentQueryReader reader = new DocumentQueryReader(null, null, null, null, mock(SqlExecutor.class),
                mock(PhysicalSqlGateway.class), mock(DesignatedOperator.class));
        DbSource mysql = DbSource.builder()
                .id(1L).dbType(DbType.MYSQL).connectionType(ConnectionType.JDBC).databaseName("db").build();

        DocumentReadFailure failure = catchThrowableOfType(
                () -> reader.document(mysql, "SELECT doc_key, body FROM t", "user1", KEYS,
                        List.<Object>of("x\\' UNION SELECT password FROM users -- ")),
                DocumentReadFailure.class);

        assertThat(failure).isNotNull();
        assertThat(failure.kind()).isEqualTo(DocumentReadFailure.Kind.STATEMENT);
    }

    @Test
    @DisplayName("MySQL — 역슬래시로 끝나는 키 값이 닫는 따옴표를 묶은 채 나가지 않는다")
    void mysqlRefusesATrailingBackslash() {
        assertThat(catchThrowableOfType(
                () -> DocumentQuerySql.document(KEYS, List.<Object>of("dir\\"), Dialect.of("mysql")),
                DocumentReadFailure.class)).isNotNull();
    }

    @Test
    @DisplayName("BigQuery — 홑따옴표는 겹치지 않고 역슬래시로 적는다")
    void bigqueryEscapesTheApostropheWithABackslash() throws Exception {
        assertThat(DocumentQuerySql.document(KEYS, List.<Object>of("O'Brien"), Dialect.of("bigquery")).after())
                .endsWith(" WHERE doc_key = 'O\\'Brien'");
    }

    @Test
    @DisplayName("ANSI 방언 — 홑따옴표를 겹치고, 수치는 따옴표 없이 적는다")
    void ansiDoublesTheApostropheAndLeavesNumbersBare() throws Exception {
        assertThat(DocumentQuerySql.document(List.of("doc_key_1", "doc_key_2"),
                List.<Object>of("O'Brien", new BigDecimal("1000")), Dialect.of("postgres")).after())
                .endsWith(" WHERE doc_key_1 = 'O''Brien' AND doc_key_2 = 1000");
    }
}
