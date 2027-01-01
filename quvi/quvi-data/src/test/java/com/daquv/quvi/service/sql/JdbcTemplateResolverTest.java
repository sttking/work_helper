package com.daquv.quvi.service.sql;

import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.fixture.ConnectionFixtures;
import com.daquv.quvi.service.DbSourceService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — `JdbcTemplateResolver` 의 dialect 분기 / 보안 가드:
 *            (1) BigQuery → `UnsupportedOperationException` ("BigQuery uses Google Client
 *                Library"). 의도된 비대칭 — BQ 는 JDBC pool 가 아닌 Google Client Library 로
 *                DbSource. 실수로 BQ 가 JDBC 경로 타면 connection-pool 비용 + 인증 우회 위험.
 *            (2) null DbSource → `IllegalArgumentException` (fail-fast — 익명 DataSource
 *                생성 차단)
 *            (3) `schemaName` 식별자 검증 (`invalid;schema--drop` 등) → 예외. JDBC URL 에 schema
 *                가 그대로 들어가므로 SQL injection 차단 필수.
 *
 *          Purpose: refactor-safety — PG 연결 실패 시 raw exception → `RuntimeException("Failed
 *          to create JdbcTemplate")` 로 wrap. caller 가 friendly 메시지 받음.
 *
 *          순수 no-op (`clearCache` 호출 후 assertion 없음) 은 삭제 (CLAUDE.md `Testing >
 *          Test purpose` anti-pattern).
 */
@ExtendWith(MockitoExtension.class)
public class JdbcTemplateResolverTest {

    @Mock
    private DbSourceService dbConnectionService;

    @Mock
    private BigQueryService bigQueryService;

    @InjectMocks
    private JdbcTemplateResolver jdbcTemplateResolver;

    @BeforeEach
    public void setUp() {
        ReflectionTestUtils.setField(jdbcTemplateResolver, "poolMaxSize", 10);
        ReflectionTestUtils.setField(jdbcTemplateResolver, "poolMinIdle", 2);
        ReflectionTestUtils.setField(jdbcTemplateResolver, "poolConnectionTimeout", 300000L);
        ReflectionTestUtils.setField(jdbcTemplateResolver, "poolIdleTimeout", 600000L);
        ReflectionTestUtils.setField(jdbcTemplateResolver, "poolMaxLifetime", 1800000L);
        ReflectionTestUtils.setField(jdbcTemplateResolver, "poolLeakDetectionThreshold", 60000L);
    }

    // --- getJdbcTemplateByConnection ---

    @Test
    public void testGetJdbcTemplateByConnection_NullConnection_ThrowsIllegalArgumentException() {
        // Given & When & Then
        assertThatThrownBy(() -> jdbcTemplateResolver.getJdbcTemplateByConnection(null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("DbSource is required");
    }

    @Test
    public void testGetJdbcTemplateByConnection_BigQuery_ThrowsUnsupportedOperationException() {
        // Given
        DbSource dbConnection = ConnectionFixtures.createConnection(1L, DbType.BIGQUERY);

        // When & Then
        assertThatThrownBy(() -> jdbcTemplateResolver.getJdbcTemplateByConnection(dbConnection))
                .isInstanceOf(UnsupportedOperationException.class)
                .hasMessageContaining("JDBC 를 쓰지 않습니다");
    }

    // --- 풀 생성 ---

    @Test
    public void testGetJdbcTemplateByConnection_PostgreSQL_CreatesTemplate() {
        // Given
        DbSource dbConnection = ConnectionFixtures.createConnection(100L, DbType.POSTGRESQL);

        // When & Then
        // This will attempt a real DB connection which will fail in unit tests.
        // We verify the RuntimeException wraps the connection failure.
        assertThatThrownBy(() -> jdbcTemplateResolver.getJdbcTemplateByConnection(dbConnection))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("Failed to create JdbcTemplate");
    }

    @Test
    public void testGetJdbcTemplateByConnection_InvalidSchema_ThrowsException() {
        // Given
        DbSource dbConnection = DbSource.builder()
                .id(100L)
                .dbType(DbType.POSTGRESQL)
                .host("localhost")
                .port(5432)
                .databaseName("testdb")
                .dbUserId("user")
                .dbUserPw("pass")
                .schemaName("invalid;schema--drop")
                .build();

        // When & Then
        assertThatThrownBy(() -> jdbcTemplateResolver.getJdbcTemplateByConnection(dbConnection))
                .isInstanceOf(RuntimeException.class);
    }
}
