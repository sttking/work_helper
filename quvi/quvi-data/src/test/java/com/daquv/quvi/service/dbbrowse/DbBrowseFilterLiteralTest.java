package com.daquv.quvi.service.dbbrowse;

import com.daquv.quvi.dto.dbbrowse.TablePreviewRequest;
import com.daquv.quvi.dto.introspection.DbColumnMetadataDto;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.service.sql.access.PlaceholderFiller;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — "quvi 는 PROXY gateway 로 placeholder/bind parameter 를 보내지 않으며, literal 을
 * 호출 전에 inline 한다. literal 은 그 방언의 규칙으로 escape 한다 — {@code '} 를 {@code ''} 로, BigQuery 는 {@code \'} 로."
 *
 * <p>DB 탐색의 컬럼 필터는 미리보기·테이블 내려받기에서 {@code CAST(col) IN (…)} 으로 조립된다. gateway
 * payload 는 SQL string 하나라 bind 값을 실을 field 가 없으므로, PROXY 에서 {@code ?} 를 남기면 값은
 * 어디에도 실리지 않은 채 미완성 문장이 나간다(2026-10 code review #2083). 방언마다 CAST 가 갈리므로
 * 열거로 잠근다. JDBC 가 bind 를 유지하는 것도 함께 잠근다 — 거기까지 inline 하면 방언별 escape 를
 * 재구현하는 셈이다.
 *
 * Rule: PX-A1, PX-I4
 */
class DbBrowseFilterLiteralTest {

    private static final List<DbColumnMetadataDto> COLUMNS = List.of(
            DbColumnMetadataDto.builder().columnName("Col").build());

    private static DbSource conn(ConnectionType type, DbType dbType) {
        return DbSource.builder().connectionType(type).dbType(dbType).build();
    }

    private static DbBrowseService.Decorated decorate(DbSource conn, List<String> values, boolean includeNull) {
        return DbBrowseService.decorate(conn,
                List.of(new TablePreviewRequest.ColumnFilter("col", values, includeNull)),
                null, COLUMNS, DbBrowseService.RowCap.of(conn, 11));
    }

    @ParameterizedTest
    @EnumSource(DbType.class)
    @DisplayName("PROXY 는 모든 방언에서 필터 값을 escape 한 literal 로 inline 하고 bind 를 남기지 않는다")
    void proxyInlinesEscapedLiteralsOnEveryDialect(DbType dbType) {
        DbBrowseService.Decorated decorated = decorate(conn(ConnectionType.PROXY, dbType), List.of("a", "b'c"), false);
        String sql = decorated.before() + decorated.after();

        assertThat(sql)
                .as("%s: gateway 는 bind 값을 받을 자리가 없다 — `?` 가 남으면 값이 사라진다", dbType)
                .doesNotContain("?")
                // GoogleSQL·SOQL 에서 '' 는 이스케이프가 아니라 문법 오류다.
                .contains(dbType == DbType.BIGQUERY || dbType == DbType.SALESFORCE
                        ? "IN ('a', 'b\\'c')" : "IN ('a', 'b''c')");
        assertThat(decorated.params()).isEmpty();
    }

    @Test
    @DisplayName("PROXY 의 NULL 포함 필터도 bind 없이 완성된 문장이다")
    void proxyIncludeNullNeedsNoBind() {
        DbBrowseService.Decorated decorated = decorate(conn(ConnectionType.PROXY, DbType.POSTGRESQL),
                List.of("a"), true);

        assertThat(decorated.after()).contains("IN ('a') OR ").contains(" IS NULL");
        assertThat(decorated.params()).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(value = DbType.class, names = {"POSTGRESQL", "MYSQL", "ORACLE", "MSSQL"})
    @DisplayName("JDBC 는 bind 를 유지한다 — 값이 SQL 에 끼지 않는다")
    void jdbcKeepsBindParameters(DbType dbType) {
        DbBrowseService.Decorated decorated = decorate(conn(ConnectionType.JDBC, dbType), List.of("a", "b'c"), false);

        assertThat(decorated.after()).contains("IN (?, ?)").doesNotContain("'a'");
        assertThat(decorated.params()).containsExactly("a", "b'c");
    }

    @ParameterizedTest
    @ValueSource(strings = {"back\\slash", "line\nbreak", "tab\tbed", "next\u0085line", "csi\u009bseq"})
    @DisplayName("PROXY 에서 방언 공통으로 안전하게 적을 수 없는 값은 거부한다 — 조건을 빼고 보내지 않는다")
    void proxyRejectsValuesThatCannotBeWrittenSafely(String value) {
        assertThatThrownBy(() -> decorate(conn(ConnectionType.PROXY, DbType.MYSQL), List.of(value), false))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("안전하게 적을 수 없는 글자");
        // 속성 저장 때의 검사도 같은 값을 받지 않는다 — 실행 때만 거부되면 저장은 되고 질문마다 실패한다.
        assertThat(PlaceholderFiller.safe(value)).isFalse();
    }

    @ParameterizedTest
    @EnumSource(DbType.class)
    @DisplayName("PROXY 는 역슬래시가 든 값을 모든 방언에서 거부한다 — 방언이 이스케이프해 적을 수 있어도(BigQuery)")
    void proxyRejectsBackslashOnEveryDialect(DbType dbType) {
        assertThatThrownBy(() -> decorate(conn(ConnectionType.PROXY, dbType), List.of("back\\slash"), false))
                .as("%s", dbType)
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("안전하게 적을 수 없는 글자");
    }

    @Test
    @DisplayName("같은 값이 JDBC 에서는 거부되지 않는다 — bind 가 escape 를 맡는다")
    void jdbcAcceptsWhatProxyRejects() {
        DbBrowseService.Decorated decorated = decorate(conn(ConnectionType.JDBC, DbType.MYSQL),
                List.of("back\\slash"), false);

        assertThat(decorated.params()).containsExactly("back\\slash");
    }
}
