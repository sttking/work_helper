package com.daquv.quvi.service;

import com.daquv.quvi.service.universe.UniverseService;

import com.daquv.quvi.dto.dbsource.DbSourceResponseDto;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.fixture.ConnectionFixtures;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sql.BigQueryService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — PROXY + 3-part DbSource 의 databaseName 은 fail-loud 로 검증한다.
 * PROXY transport + 3-part dialect(BigQuery/Snowflake/Databricks) DbSource 의 databaseName은 catalog
 * 한정자로 자동 유도되므로(SlVersionSerializer), 채워졌다면 유효 식별자여야 한다 — "Custom API" 같은
 * 표시 label은 저장 시점에 거부해 깨진 3-part의 silent 방출을 막는다. 비우거나 비-custom이면 통과.
 * 비운 것은 저장되지만, 저장한 운영자가 보도록 저장 응답에 경고가 실린다.
 *
 * Rule: DB-A7
 */
@ExtendWith(MockitoExtension.class)
class DbSourceServiceCatalogValidationTest {

    @Mock private DbSourceRepository dbConnectionRepository;
    @Mock private SettingService settingService;
    @Mock private BigQueryService bigQueryService;
    @Mock private SlVersionService slVersionService;
    @Mock private UniverseService universeService;

    @Mock
    private CheckpointVersionService versions;

    @InjectMocks
    private DbSourceService service;

    @Test
    @DisplayName("createConnection: PROXY+BigQuery 연결의 databaseName이 표시 label이면 거부")
    void createConnection_rejectsInvalidCatalogForProxy3part() {
        // Given: PROXY+BigQuery + 공백 포함 label databaseName
        DbSource conn = ConnectionFixtures.createProxyConnectionWithDbType(DbType.BIGQUERY);
        conn.setDatabaseName("Custom API");

        // When / Then: 저장 전 fail-loud
        assertThatThrownBy(() -> service.createConnection(conn))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("updateConnection: PROXY+Snowflake 연결의 무효 databaseName이면 거부")
    void updateConnection_rejectsInvalidCatalogForProxy3part() {
        // Given: 기존 DbSource + 무효 catalog로 수정 시도
        DbSource existing = ConnectionFixtures.createProxyConnectionWithDbType(DbType.SNOWFLAKE);
        when(dbConnectionRepository.findById(5L)).thenReturn(Optional.of(existing));
        DbSource update = ConnectionFixtures.createProxyConnectionWithDbType(DbType.SNOWFLAKE);
        update.setDatabaseName("has space");

        // When / Then
        assertThatThrownBy(() -> service.updateConnection("user", 5L, update))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("createConnection: PROXY+BigQuery + 유효 catalog databaseName은 통과")
    void createConnection_acceptsValidCatalog() {
        // Given: 유효 식별자 databaseName (fixture는 id=5L 세팅됨)
        DbSource conn = ConnectionFixtures.createProxyConnectionWithDbType(DbType.BIGQUERY);
        conn.setDatabaseName("my-proj");
        when(dbConnectionRepository.save(conn)).thenReturn(conn);

        // When
        DbSourceResponseDto dto = service.createConnection(conn);

        // Then: 검증 통과 → 저장·응답
        assertThat(dto.getDatabaseName()).isEqualTo("my-proj");
    }

    @Test
    @DisplayName("createConnection: 일반 JDBC 연결은 databaseName에 공백이 있어도 검증 대상 아님")
    void createConnection_nonProxyIsNotValidated() {
        // Given: JDBC PostgreSQL — catalog 유도 대상 아님이라 databaseName 형식 검증 안 함
        DbSource conn = ConnectionFixtures.createConnection(7L, DbType.POSTGRESQL);
        conn.setDatabaseName("weird name");
        when(dbConnectionRepository.save(conn)).thenReturn(conn);

        // When / Then: 검증 게이트 제외 → 예외 없음
        assertThatCode(() -> service.createConnection(conn)).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("createConnection: PROXY+BigQuery 의 빈 catalog 는 저장되고 응답에 경고가 실린다")
    void createConnection_emptyCatalogSavesWithWarning() {
        DbSource conn = ConnectionFixtures.createProxyConnectionWithDbType(DbType.BIGQUERY);
        conn.setDatabaseName("");
        when(dbConnectionRepository.save(conn)).thenReturn(conn);

        DbSourceResponseDto dto = service.createConnection(conn);

        assertThat(dto.getWarnings()).containsExactly(DbSourceResponseDto.WARNING_CATALOG_UNQUALIFIED);
    }

    @Test
    @DisplayName("createConnection: 유효 catalog 면 경고가 없다")
    void createConnection_validCatalogHasNoWarning() {
        DbSource conn = ConnectionFixtures.createProxyConnectionWithDbType(DbType.BIGQUERY);
        conn.setDatabaseName("my-proj");
        when(dbConnectionRepository.save(conn)).thenReturn(conn);

        assertThat(service.createConnection(conn).getWarnings()).isEmpty();
    }
}
