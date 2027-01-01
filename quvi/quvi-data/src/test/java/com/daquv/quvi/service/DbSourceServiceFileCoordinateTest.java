package com.daquv.quvi.service;

import com.daquv.quvi.service.universe.UniverseService;

import com.daquv.quvi.dto.dbsource.DbSourceResponseDto;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sl.manifest.ActiveMainManifestCache;
import com.daquv.quvi.service.sql.BigQueryService;
import com.daquv.quvi.service.sql.SalesforceService;
import com.daquv.quvi.service.sql.ExecuteAsSettingService;
import com.daquv.quvi.service.sql.WriteSettingService;
import com.daquv.quvi.service.sql.JdbcTemplateResolver;
import com.daquv.quvi.service.queryguard.execute.QueryGuardExecuteDataSourceFactory;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.beans.factory.ObjectProvider;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 파일 기반 방언의 접속 좌표는 <b>파일 경로 하나</b>이고, 그 경로는 database
 * 이름 슬롯에 실린다. 주소·포트·자격증명 슬롯은 저장 시점에 비워, 접속에 쓰이지도 않는 값이 남아
 * "무엇으로 붙는지" 애매해지는 것을 막는다 — Oracle 이 SID 를 쓸 때 Service Name 을 비우는 것과 같은 규약.
 *
 * Rule: DB-A1, DB-I4
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class DbSourceServiceFileCoordinateTest {

    @Mock private DbSourceRepository dbConnectionRepository;
    @Mock private SettingService settingService;
    @Mock private BigQueryService bigQueryService;
    @Mock private SlVersionService slVersionService;
    @Mock private UniverseService universeService;

    @Mock
    private CheckpointVersionService versions;

    @InjectMocks
    private DbSourceService service;

    private DbSource duckDbConnection(String path) {
        return DbSource.builder()
                .id(21L)
                .dbType(DbType.DUCKDB)
                .connectionType(ConnectionType.JDBC)
                .host("leftover-host")
                .port(5432)
                .databaseName(path)
                .dbUserId("leftover-user")
                .dbUserPw("leftover-pw")
                .status("ACTIVE")
                .build();
    }

    private void stubSave() {
        lenient().when(dbConnectionRepository.save(any(DbSource.class)))
                .thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    @DisplayName("파일 경로만 남고 주소·포트·자격증명은 비워진다")
    void filePathConnectionKeepsOnlyThePath() {
        stubSave();
        DbSource conn = duckDbConnection("  /srv/data/sales.duckdb  ");

        DbSourceResponseDto saved = service.createConnection(conn);

        assertThat(saved.getDatabaseName())
                .as("경로는 database 이름 슬롯에 그대로 실린다(양끝 공백만 정리)")
                .isEqualTo("/srv/data/sales.duckdb");
        assertThat(saved.getHost()).isNull();
        assertThat(saved.getPort()).isNull();
        assertThat(saved.getDbUserId()).isNull();
        assertThat(saved.getDbUserPw())
                .as("자격증명이 남으면 접속에 쓰이지도 않는 비밀이 계속 저장된다")
                .isNull();
    }

    @Test
    @DisplayName("경로가 비면 거부한다 — 좌표가 통째로 없는 연결이다")
    void blankPathIsRejected() {
        stubSave();

        assertThatThrownBy(() -> service.createConnection(duckDbConnection("   ")))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("경로");
    }

    @Test
    @DisplayName("gateway 위임이면 database 이름 슬롯은 다시 catalog 이름이다 — 경로 규약을 적용하지 않는다")
    void delegatedTransportKeepsCatalogSemantics() {
        stubSave();
        DbSource conn = duckDbConnection("analytics");
        conn.setConnectionType(ConnectionType.PROXY);

        DbSourceResponseDto saved = service.createConnection(conn);

        assertThat(saved.getDatabaseName()).isEqualTo("analytics");
        assertThat(saved.getHost())
                .as("gateway 는 주소로 붙는다 — 파일 규약을 적용하면 그 주소가 지워진다")
                .isEqualTo("leftover-host");
    }

    @Test
    @DisplayName("경로만 바꾼 수정은 비밀번호를 다시 묻지 않는다 — 파일 기반 DB Source 의 자격증명 칸은 늘 비어 있다")
    @SuppressWarnings("unchecked")
    void movingToAnotherFileNeedsNoPassword() {
        DbSource stored = duckDbConnection("/srv/data/sales.duckdb");
        stored.setHost(null);
        stored.setPort(null);
        stored.setDbUserId(null);
        stored.setDbUserPw(null);
        when(dbConnectionRepository.findById(stored.getId())).thenReturn(Optional.of(stored));
        stubSave();
        // ObjectProvider 들이 erasure 로 같은 raw type 이라 @InjectMocks 가 오배선할 수 있어 수동 주입.
        DbSourceService editing = new DbSourceService(dbConnectionRepository, versions,
                settingService, bigQueryService, mock(SalesforceService.class), universeService, mock(JdbcTemplateResolver.class),
                (ObjectProvider<QueryGuardExecuteDataSourceFactory>) mock(ObjectProvider.class),
                new ActiveMainManifestCache(), mock(ExecuteAsSettingService.class),
                mock(WriteSettingService.class));

        // 수정 화면은 비밀번호 칸을 늘 비워 보낸다.
        DbSource edit = DbSource.builder()
                .dbType(DbType.DUCKDB)
                .databaseName("/srv/data/sales_2026.duckdb")
                .dbUserPw("")
                .build();
        DbSourceResponseDto saved = editing.updateConnection("op", stored.getId(), edit);

        assertThat(saved.getDatabaseName()).isEqualTo("/srv/data/sales_2026.duckdb");
        assertThat(saved.getDbUserPw()).isNull();
    }
}
