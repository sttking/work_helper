package com.daquv.quvi.service.sql;

import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.fixture.ConnectionFixtures;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: refactor-safety — JDBC 획득 단일 chokepoint(JdbcTemplateResolver)가 비-JDBC transport를
 * fail-fast로 거부함을 잠근다. "PROXY DbSource 가 JDBC template을 얻는 일 자체가 불가능" 이라는 구조적
 * 불변(각 호출부 가드를 우회한 신규 JDBC 경로가 생겨도 여기서 터짐)의 회귀 신호. 순수 input→output.
 */
class JdbcTemplateResolverGuardTest {

    // 가드는 @Value 필드 사용 전에 실행되므로 외부 의존성 없이 무인자 생성으로 충분.
    private final JdbcTemplateResolver resolver = new JdbcTemplateResolver();

    @Test
    @DisplayName("PROXY transport 연결은 JDBC chokepoint에서 거부된다")
    void customConnectionRefusedAtJdbcChokepoint() {
        // Given: PROXY transport DbSource
        DbSource custom = ConnectionFixtures.createProxyConnection();

        // When / Then: JDBC template을 얻으려 하면 즉시 거부 — gateway(ProxyService)로 가야 한다.
        assertThatThrownBy(() -> resolver.getJdbcTemplateByConnection(custom))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    @DisplayName("BigQuery 연결은 JDBC chokepoint에서 거부된다")
    void bigQueryConnectionRefusedAtJdbcChokepoint() {
        // Given: BigQuery DbSource (JDBC 미사용 — SDK)
        DbSource bigQuery = ConnectionFixtures.createConnection(20L, DbType.BIGQUERY);

        // When / Then
        assertThatThrownBy(() -> resolver.getJdbcTemplateByConnection(bigQuery))
                .isInstanceOf(UnsupportedOperationException.class);
    }
}
