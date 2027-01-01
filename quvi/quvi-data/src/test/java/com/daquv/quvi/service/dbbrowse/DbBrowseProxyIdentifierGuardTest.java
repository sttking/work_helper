package com.daquv.quvi.service.dbbrowse;

import com.daquv.quvi.dto.dbbrowse.TablePreviewRequest;
import com.daquv.quvi.dto.introspection.DbColumnMetadataDto;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.exception.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — "PROXY 로 위임하는 SQL 에 끼우는 식별자는 방언 인용부호를 닫거나 이름 둘로 읽힐 수 있는 글자
 * (인용부호·공백·{@code ;}·{@code .}·제어 문자, 감싸지 않는 방언에서는 연산자·괄호도)가 들었을 때만 요청째 거부하고,
 * 문자 체계나 그 밖의 기호는 보지 않는다." 고객 카탈로그의 한글·괄호 든 컬럼이 PROXY 에서 정렬·필터되지 못하는
 * 회귀와, 인용부호를 닫을 수 있는 이름이 위임 SQL 에 실리는 것을 함께 막는다.
 *
 * Rule: PX-I4
 */
class DbBrowseProxyIdentifierGuardTest {

    private static final DbSource PROXY = DbSource.builder()
            .connectionType(ConnectionType.PROXY).dbType(DbType.POSTGRESQL).build();

    private static final DbSource PROXY_BARE = DbSource.builder()
            .connectionType(ConnectionType.PROXY).dbType(DbType.SYBASE).build();

    private static DbBrowseService.Decorated sortBy(String column) {
        return sortBy(PROXY, column);
    }

    private static DbBrowseService.Decorated sortBy(DbSource conn, String column) {
        List<DbColumnMetadataDto> meta = List.of(DbColumnMetadataDto.builder().columnName(column).build());
        return DbBrowseService.decorate(conn, null, new TablePreviewRequest.SortSpec(column, "asc"),
                meta, DbBrowseService.RowCap.of(conn, 11));
    }

    @Test
    @DisplayName("PROXY 는 한글 컬럼명을 인용부호로 감싸 위임 SQL 에 싣는다")
    void proxyAcceptsKoreanColumn() {
        assertThat(sortBy("매출금액").after()).contains("ORDER BY quvi_src.\"매출금액\" ASC");
    }

    @ParameterizedTest
    @ValueSource(strings = {"매출(원)", "비율%", "입/출금", "R&D", "a+b", "a-b"})
    @DisplayName("PROXY 는 인용부호를 닫지도 이름을 가르지도 못하는 기호가 든 컬럼명을 감싸 싣는다")
    void proxyAcceptsSymbolThatStaysInsideQuotes(String column) {
        assertThat(sortBy(column).after()).contains("ORDER BY quvi_src.\"" + column + "\" ASC");
    }

    @ParameterizedTest
    @ValueSource(strings = {"a\"b", "a b", "a;b", "a`b", "a'b", "a.b", "a\\b", "a\tb", "a\u0000b", "a\u3000b"})
    @DisplayName("PROXY 는 인용부호·공백·;·.·제어 문자가 든 컬럼명을 거부한다 — 카탈로그에 있는 이름이어도")
    void proxyRejectsColumnThatCouldLeaveItsQuotes(String column) {
        assertThatThrownBy(() -> sortBy(column))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("column");
    }

    @Test
    @DisplayName("감싸지 않는 방언은 한글 맨이름은 싣고, 괄호·연산자가 든 이름은 거부한다")
    void bareDialectRejectsSymbolThatSplitsTheName() {
        assertThat(sortBy(PROXY_BARE, "매출금액").after()).contains("ORDER BY quvi_src.매출금액 ASC");
        assertThatThrownBy(() -> sortBy(PROXY_BARE, "매출(원)"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("column");
        assertThatThrownBy(() -> sortBy(PROXY_BARE, "a-b"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("column");
    }
}
