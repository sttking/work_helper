package com.daquv.quvi.service;

import com.daquv.quvi.service.universe.UniverseService;

import com.daquv.quvi.dto.dbsource.DbSourceResponseDto;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.DbSource;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * Purpose: refactor-safety — Oracle SID/Service Name 상호배타 정규화(behavior-level).
 * SID 와 databaseName(Service Name)은 접속 서술자의 <b>같은 슬롯</b>을 채우는 상호 배타적 인코딩이라
 * (sid → {@code @host:port:sid}, databaseName → {@code @host:port/service}), Oracle DbSource 에 SID 가
 * 지정되면 저장 시 databaseName 이 비워져 "무시되는 stale 값"이 남지 않아야 한다(SID 우선). SID 가 없으면
 * databaseName 은 그대로 보존된다. 비-Oracle 은 SID 슬롯을 읽지 않으므로 SID 가 비워지고 databaseName 은
 * 보존된다. verify(mock) 없이 입력→출력(DTO)만 관찰한다.
 *
 * Rule: DB-I4
 */
@ExtendWith(MockitoExtension.class)
class DbSourceServiceOracleSidTest {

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
    @DisplayName("Oracle + SID 지정 시 databaseName(Service Name)을 비운다 (SID 우선)")
    void oracleWithSid_clearsDatabaseName() {
        // Given: Oracle DbSource 에 Service Name(databaseName)과 SID 가 모두 채워짐
        DbSource conn = ConnectionFixtures.createOracleConnection();
        conn.setDatabaseName("ORCLPDB1");   // Service Name
        conn.setSid("ORCLSID");             // SID
        when(dbConnectionRepository.save(any(DbSource.class))).thenAnswer(inv -> inv.getArgument(0));

        // When
        DbSourceResponseDto dto = service.createConnection(conn);

        // Then: SID 접속으로 확정 — databaseName 은 비워지고 SID 는 보존
        assertThat(dto.getSid()).isEqualTo("ORCLSID");
        assertThat(dto.getDatabaseName()).isNull();
    }

    @Test
    @DisplayName("Oracle + SID 없음이면 databaseName(Service Name)을 그대로 유지")
    void oracleWithoutSid_keepsDatabaseName() {
        // Given: SID 미지정(Service Name 접속)
        DbSource conn = ConnectionFixtures.createOracleConnection();
        conn.setDatabaseName("ORCLPDB1");
        conn.setSid(null);
        when(dbConnectionRepository.save(any(DbSource.class))).thenAnswer(inv -> inv.getArgument(0));

        // When
        DbSourceResponseDto dto = service.createConnection(conn);

        // Then: Service Name 보존
        assertThat(dto.getDatabaseName()).isEqualTo("ORCLPDB1");
        assertThat(dto.getSid()).isNull();
    }

    @Test
    @DisplayName("비-Oracle 연결은 SID 를 비우고 databaseName 은 건드리지 않는다 (SID 는 Oracle 만 읽는다)")
    void nonOracleWithSid_clearsSidAndKeepsDatabaseName() {
        // Given: PostgreSQL 인데 SID 필드가 우연히 채워진 경우
        DbSource conn = ConnectionFixtures.createConnection(7L, DbType.POSTGRESQL);
        conn.setDatabaseName("appdb");
        conn.setSid("SHOULD_BE_IGNORED");
        when(dbConnectionRepository.save(any(DbSource.class))).thenAnswer(inv -> inv.getArgument(0));

        // When
        DbSourceResponseDto dto = service.createConnection(conn);

        // Then: 비-Oracle 이므로 databaseName 보존, 읽히지 않는 SID 는 남지 않는다
        assertThat(dto.getDatabaseName()).isEqualTo("appdb");
        assertThat(dto.getSid()).isNull();
    }
}
