package com.daquv.quvi.service;

import com.daquv.quvi.service.universe.UniverseService;

import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.service.sql.JdbcDialectConfig;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sql.BigQueryService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.beans.factory.ObjectProvider;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 도달 불가한 (방언, transport) 조합은 <b>등록 시점에</b> 거부한다. 저장은
 * 성공했는데 첫 질의에서 터지는 상태를 만들지 않는다.
 *
 * <p>케이스를 손으로 열거하지 않고 방언 축 전체를 돈다 — 새 방언을 추가하면서 게이트를 빠뜨리면
 * 그 방언만 조용히 통과하는데, 열거형 목록은 그 누락을 같이 빠뜨린다.
 *
 * Rule: DB-A7, DB-C1, DB-I1, DB-I2, PX-I1
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class DbSourceServiceReachabilityTest {

    @Mock private DbSourceRepository dbConnectionRepository;
    @Mock private SettingService settingService;
    @Mock private BigQueryService bigQueryService;
    @Mock private SlVersionService slVersionService;
    @Mock private UniverseService universeService;

    @Mock
    private CheckpointVersionService versions;

    @InjectMocks
    private DbSourceService service;

    private DbSource jdbcConn(DbType dbType) {
        return DbSource.builder()
                .id(11L)
                .dbType(dbType)
                .connectionType(ConnectionType.JDBC)
                .host("db.internal")
                .port(1234)
                // 파일형 방언은 이 슬롯을 경로로 읽으므로 경로 모양으로 준다.
                .databaseName(dbType != null && dbType.usesFilePathCoordinate() ? "/srv/data/x.duckdb" : "appdb")
                .dbUserId("u")
                .dbUserPw("p")
                .status("ACTIVE")
                .build();
    }

    private void stubSave() {
        lenient().when(dbConnectionRepository.save(any(DbSource.class)))
                .thenAnswer(inv -> inv.getArgument(0));
    }

    @ParameterizedTest
    @EnumSource(DbType.class)
    @DisplayName("직결 드라이버가 없는 방언을 JDBC 로 등록하면 저장 전에 거부된다")
    void createRejectsDialectsWithoutBundledDriver(DbType dbType) {
        stubSave();
        DbSource conn = jdbcConn(dbType);

        // DB2 는 배포처 공급인데 jcc 가 test scope 로 클래스패스에 있어 여기서는 도달 가능하다 — 부재를 가정하지 않고 판정원을 본다.
        if (dbType.hasBundledDirectDriver() || dbType.directDriver() == DbType.DirectDriver.SDK
                || JdbcDialectConfig.hasDirectDriver(dbType)) {
            // BigQuery·Salesforce 는 JDBC 값이면서 SDK·API 로 붙는다 — 드라이버가 없어도 도달 가능하다.
            assertThatCode(() -> service.createConnection(conn))
                    .as("%s 는 도달 가능한데 등록이 거부됐다", dbType)
                    .doesNotThrowAnyException();
        } else {
            assertThatThrownBy(() -> service.createConnection(conn))
                    .as("%s 는 직결 드라이버가 없는데 등록에 성공했다 — 실패가 첫 질의로 미뤄진다", dbType)
                    .isInstanceOf(BusinessException.class)
                    .hasMessageContaining(dbType.name());
        }
    }

    @ParameterizedTest
    @EnumSource(value = DbType.class, names = {"SYBASE", "SAP_IQ"})
    @DisplayName("배포처 공급 드라이버가 없어 거절할 때는 넣을 jar 와 폴더를 알려 준다 — 반입 요청이 답이 아니다")
    void runtimeDriverRejectionNamesTheJar(DbType dbType) {
        stubSave();

        assertThatThrownBy(() -> service.createConnection(jdbcConn(dbType)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("jconn42.jar")
                .hasMessageContaining("/app/drivers");
    }

    @Test
    @DisplayName("Tibero 도 배포처가 jar 를 넣는다 — 거절 메시지가 jar 와 폴더를 알려 준다")
    void tiberoRejectionNamesTheJar() {
        stubSave();

        assertThatThrownBy(() -> service.createConnection(jdbcConn(DbType.TIBERO)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("tibero6-jdbc.jar")
                .hasMessageContaining("/app/drivers");
    }

    @Test
    @DisplayName("Redshift 도 배포처가 jar 를 넣는다 — 거절 메시지가 jar 와 폴더를 알려 준다")
    void redshiftRejectionNamesTheJar() {
        stubSave();

        assertThatThrownBy(() -> service.createConnection(jdbcConn(DbType.REDSHIFT)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("redshift-jdbc42.jar")
                .hasMessageContaining("/app/drivers");
    }

    @ParameterizedTest
    @EnumSource(DbType.class)
    @DisplayName("gateway 위임(PROXY)은 방언을 가리지 않는다 — 실행 수단이 HTTP 라서다")
    void customTransportAcceptsEveryDialect(DbType dbType) {
        stubSave();
        DbSource conn = jdbcConn(dbType);
        conn.setConnectionType(ConnectionType.PROXY);
        // PROXY + 3-part 방언은 databaseName 이 catalog 한정자로 유도돼 별도 규약을 탄다(그 축은 다른 테스트).
        conn.setDatabaseName("catalogname");

        assertThatCode(() -> service.createConnection(conn))
                .as("%s 를 gateway 로 위임하는 것까지 막으면 드라이버 없는 방언의 유일한 경로가 사라진다", dbType)
                .doesNotThrowAnyException();
    }

    @ParameterizedTest
    @EnumSource(ConnectionType.class)
    @DisplayName("DB 종류가 없는 DB Source 는 transport 와 무관하게 등록·수정이 거부된다 — 위임도 첫 질의에서 터진다")
    void dialectlessIsRejectedOnEveryTransport(ConnectionType transport) {
        stubSave();
        DbSource conn = jdbcConn(null);
        conn.setConnectionType(transport);

        assertThatThrownBy(() -> service.createConnection(conn))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("DB 종류");

        when(dbConnectionRepository.findById(11L)).thenReturn(Optional.of(jdbcConn(DbType.POSTGRESQL)));
        DbSource update = jdbcConn(null);
        update.setConnectionType(transport);
        assertThatThrownBy(() -> service.updateConnection("user", 11L, update))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("DB 종류");
    }

    @Test
    @DisplayName("수정으로 도달 불가 조합이 되는 것도 막는다 — 등록만 막으면 우회로가 남는다")
    void updateRejectsUnreachableCombination() {
        DbSource existing = jdbcConn(DbType.POSTGRESQL);
        when(dbConnectionRepository.findById(11L)).thenReturn(Optional.of(existing));
        stubSave();

        DbSource update = jdbcConn(DbType.DATABRICKS);
        update.setConnectionType(ConnectionType.JDBC);

        assertThatThrownBy(() -> service.updateConnection("user", 11L, update))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("DuckDB 드라이버가 실제로 배포물에 들어 있다 — 열거형이 true 라고만 말하면 소용없다")
    void duckDbDriverIsActuallyOnTheClasspath() throws Exception {
        assertThat(DbType.DUCKDB.hasBundledDirectDriver()).isTrue();

        assertThatCode(() -> Class.forName("org.duckdb.DuckDBDriver"))
                .as("열거형은 반입됐다고 말하는데 드라이버 클래스가 없다 — air-gap 반입 목록과 갈렸다")
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("ClickHouse 드라이버가 실제로 배포물에 들어 있다 — 열거형이 true 라고만 말하면 소용없다")
    void clickHouseDriverIsActuallyOnTheClasspath() throws Exception {
        assertThat(DbType.CLICKHOUSE.hasBundledDirectDriver()).isTrue();

        // Class.forName 은 정적 초기화까지 돌린다 — 분류자 all 처럼 반쪽 jar 를 물면 여기서 깨진다
        // (그 상태를 런타임까지 끌고 가면 DriverManager 의 ServiceLoader 훑기가 다른 방언의
        //  DataSource 생성까지 함께 무너뜨린다. pom 의 해당 주석과 같은 얘기다).
        assertThatCode(() -> Class.forName("com.clickhouse.jdbc.ClickHouseDriver"))
                .as("열거형은 반입됐다고 말하는데 드라이버 클래스가 없다 — air-gap 반입 목록과 갈렸다")
                .doesNotThrowAnyException();
    }
}
