package com.daquv.quvi.service.sql;

import com.daquv.quvi.dto.connectivity.ConnectivityTestResult;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbTransport;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.sql.analyze.ExpressionCalls;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import jakarta.annotation.PreDestroy;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLTransientConnectionException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

@Slf4j
@Component
@RequiredArgsConstructor
public class JdbcTemplateResolver implements ConnectionPoolHolder {

    @Value("${app.db-pool.maximum-pool-size:10}")
    private int poolMaxSize;

    @Value("${app.db-pool.minimum-idle:2}")
    private int poolMinIdle;

    /**
     * 풀에서 커넥션을 받기까지 기다리는 상한. 짧게 잡는 것이 요점이다 — 풀이 만석일 때 여기서
     * 오래 기다리면 그 대기가 호출 스택을 타고 올라가 web_quvi 의 커넥션까지 함께 묶는다.
     * 만석은 fail-fast 로 드러나야 하고, 상류가 재시도든 오류표시든 스스로 정할 수 있어야 한다.
     */
    @Value("${app.db-pool.connection-timeout-ms:15000}")
    private long poolConnectionTimeout;

    @Value("${app.db-pool.idle-timeout-ms:600000}")
    private long poolIdleTimeout;

    @Value("${app.db-pool.max-lifetime-ms:1800000}")
    private long poolMaxLifetime;

    // query-timeout-seconds(정상으로 허용하는 실행 상한)보다 크게 잡는다 — streaming spill 은
    // 커넥션을 쥔 채 적재까지 돌아 보유 시간이 실행 시간과 같아서, 낮추면 상한 안에서 정상으로
    // 끝난 질의가 leak 으로 보고된다.
    @Value("${app.db-pool.leak-detection-threshold-ms:660000}")
    private long poolLeakDetectionThreshold;

    // 연결 테스트(진단) 전용 fail-fast 타임아웃. 캐시 풀의 connection-timeout 을 쓰면 인터랙티브
    // "Test connection" 이 풀 만석 대기에 끌려가므로, 테스트는 제 타임아웃의 throwaway 풀을 쓴다.
    @Value("${app.db-pool.test-connection-timeout-ms:5000}")
    private long testConnectionTimeout;

    /**
     * {@link SqlExecutor} 와 <b>같은 키</b>를 읽는다 — 여기서 만드는 socket read 상한은 그 statement
     * 상한의 마지막 겹이라, 둘을 따로 설정하면 순서가 뒤집혀 socket 이 먼저 끊는다(그러면 앞의 두 겹은
     * 영영 안 돈다). 파생 관계를 코드에 두고 설정 키는 하나로 유지한다.
     */
    @Value("${app.db-pool.query-timeout-seconds:600}")
    private int queryTimeoutSeconds;

    /** socket read 겹이 statement 상한보다 늦게 터지도록 주는 여유. */
    private static final int SOCKET_READ_GRACE_SECONDS = 60;

    private record Pool(JdbcTemplate template, HikariDataSource dataSource, String description,
                        DbSourceEndpoints.Target target) {}

    private final ConnectionPoolCache<Pool> pools = new ConnectionPoolCache<>("JDBC",
            pool -> {
                if (!pool.dataSource().isClosed()) {
                    pool.dataSource().close();
                }
            },
            pool -> pool.dataSource().isClosed() ? 0 : pool.dataSource().getHikariPoolMXBean().getActiveConnections(),
            // 빌려 간 접속은 socket read 겹 안에 돌아온다 — 실행 상한을 껐으면 leak 으로 보는 시간까지만 기다린다.
            () -> Duration.ofMillis(Math.max(socketReadTimeoutMs(queryTimeoutSeconds), poolLeakDetectionThreshold)),
            Pool::target);

    @Override
    public ConnectionPoolCache<?> connectionPools() {
        return pools;
    }

    /**
     * 스키마 조회(introspection) 전용 입구 — 카탈로그·메타데이터를 읽는 데만 쓴다. 이 입구는 후처리를 거치지
     * 않으므로, 사람이나 에이전트가 낸 문장은 실행문 타입을 받는 {@link SqlExecutor} 로 보낸다.
     */
    public <T> T introspect(DbSource dbConnection, ConnectionCallback<T> action) {
        return getJdbcTemplateByConnection(dbConnection).execute(action);
    }

    // package-private 인 것이 요점이다 — 공개하면 문장을 아무거나 받는 JdbcTemplate 이 패키지 밖으로 나가
    // 후처리를 안 거친 문장이 고객 DB 에 닿는 길이 다시 열린다.
    JdbcTemplate getJdbcTemplateByConnection(DbSource dbConnection) {
        if (dbConnection == null) {
            throw new IllegalArgumentException("DbSource is required");
        }

        // PROXY transport는 JDBC를 쓰지 않는다 — 단일 chokepoint에서 fail-fast.
        // (PROXY DbSource 가 JDBC template을 얻는 일 자체를 구조적으로 차단: 각 호출부 가드를
        //  우회한 신규 JDBC 경로가 생겨도 여기서 즉시 터진다. ProxyService(SqlExecutor)를 쓸 것.)
        // JDBC 가 아닌 transport 는 SqlExecutor 가 transport 별로 고른다 — 여기 왔다면 라우팅이 빠진 것이다.
        if (dbConnection.transport() != DbTransport.JDBC) {
            throw new UnsupportedOperationException(
                    dbConnection.transport() + " transport 는 JDBC 를 쓰지 않습니다 — SqlExecutor 가 transport 별로 실행합니다.");
        }
        // 비활성 DbSource 으로는 풀을 열지 않는다. 해석 경계에서 이미 거르지만 그 경계를 안 거치는
        // 실행 경로가 있다(체크포인트가 들고 있던 id 로 다시 여는 대화 재개 등) — 실제로 커넥션을
        // 여는 여기가 마지막이자 우회 불가능한 지점이다. testConnection 은 이 메서드를 타지 않으므로
        // 운영자는 비활성 DbSource 도 계속 진단할 수 있다.
        if (!dbConnection.isActive()) {
            // 다른 instance 가 비활성화한 것을 여기서 처음 알 수 있다 — 붙든 유휴 접속도 함께 놓는다.
            evictCache(dbConnection.getId());
            throw new BusinessException(ExceptionMessage.DB_CONNECTION_INACTIVE);
        }

        Pool pool = pools.get(dbConnection, this::createPool);
        log.debug("DB Source ID '{}' 의 JdbcTemplate [{}]", dbConnection.getId(), pool.description());
        return pool.template();
    }

    private Pool createPool(DbSource dbConnection) {
        String logLabel = "연결 ID '" + dbConnection.getId() + "'";
        String connectionInfoStr = describeConnection(dbConnection);
        log.info("🔌 DB Source ID '{}'에 대한 새로운 JdbcTemplate을 생성합니다", dbConnection.getId());

        log.debug("🔌 DB Source - {}, 타입: {}, 데이터베이스: {}", logLabel, dbConnection.getDbType(), dbConnection.getDatabaseName());
        log.debug("DB Source 상세 - 호스트: {}:{}, 사용자: {}, 스키마: {}",
                dbConnection.getHost(), dbConnection.getPort(), dbConnection.getDbUserId(),
                dbConnection.getSchemaName());

        try {
            // host 칸이 이중화 후보 목록이면 앞에서부터 열어 처음 붙는 후보에 풀을 묶는다 — 아니면 한 번이다.
            return DbSourceEndpoints.openFirst(dbConnection,
                    target -> openPool(dbConnection, target, logLabel, connectionInfoStr)).value();
        } catch (Exception e) {
            throw new BusinessException(ExceptionMessage.DB_CONNECTION_FAILED,
                    "Failed to create JdbcTemplate for connection ID: " + dbConnection.getId() + " - " + e.getMessage(), e);
        }
    }

    private Pool openPool(DbSource dbConnection, DbSourceEndpoints.Target target, String logLabel,
                          String connectionInfoStr) {
        HikariConfig config = JdbcDialectConfig.forConnection(dbConnection, target, socketReadTimeoutMs(queryTimeoutSeconds));
        configurePool(config);

        log.debug("🔌 {} HikariDataSource 생성: {}", logLabel, config.getJdbcUrl());
        HikariDataSource dataSource = new HikariDataSource(config);
        // 이중화 후보에 묶인 풀만 접속 획득을 지켜본다 — 이중화가 아니면 풀을 그대로 쓴다.
        JdbcTemplate jdbcTemplate = new JdbcTemplate(DbSourceEndpoints.observed(dataSource, target));

        try {
            jdbcTemplate.queryForObject(JdbcDialectConfig.probeQuery(dbConnection.getDbType()), Integer.class);
            log.debug("✅ {} 연결 테스트 성공", logLabel);
        } catch (Exception testException) {
            dataSource.close();
            throw testException;
        }

        log.info("🔌 {} JdbcTemplate 생성 및 캐시 완료 [{}]", logLabel, connectionInfoStr);
        return new Pool(jdbcTemplate, dataSource, connectionInfoStr, target);
    }

    /**
     * 주어진 (미저장 포함) JDBC DbSource 가 실제로 붙어 trivial query 를 실행할 수 있는지 진단한다.
     *
     * <p><b>캐시를 건드리지 않는다</b> — 진단 결과가 캐시 풀에 영향을 주면 안 되고, 미저장
     * 편집값(id 없음)도 검증 대상이라 캐시 키가 없다.</p>
     *
     * <p>실패 시 원인 예외를 그대로 throw 한다 — 호출부(ConnectionTester)가 잡아 메시지를 뽑는다.
     * JDBC 전용: PROXY/BigQuery 는 각 executor 로 라우팅되므로 여기 오면 fail-fast.</p>
     *
     * @return 붙기는 했지만 운영자가 알아야 할 것 — 없으면 빈 목록
     */
    public List<String> testConnection(DbSource dbConnection) {
        if (dbConnection == null) {
            throw new IllegalArgumentException("DbSource is required");
        }
        if (dbConnection.transport() != DbTransport.JDBC) {
            throw new UnsupportedOperationException(
                    dbConnection.transport() + " 는 JDBC 연결 테스트 대상이 아닙니다 — ConnectionTester 가 transport 별로 고릅니다.");
        }

        // host 칸이 이중화 후보 목록이면 후보마다 붙어 본다 — 하나라도 붙으면 통과하고, 못 붙은 후보는 운영자가 알아야 할 것으로 싣는다.
        List<DbSourceEndpoints.Target> targets = DbSourceEndpoints.targets(dbConnection);
        if (targets.isEmpty()) {
            return testConnection(dbConnection, null);
        }
        List<String> notes = new ArrayList<>();
        RuntimeException lastFailure = null;
        int reached = 0;
        for (DbSourceEndpoints.Target target : targets) {
            try {
                notes.addAll(testConnection(dbConnection, target));
                reached++;
            } catch (RuntimeException e) {
                lastFailure = e;
                notes.add("이중화 후보 " + target.host() + ":" + target.port() + " 에 붙지 못했습니다: "
                        + ConnectivityTestResult.rootMessage(e));
            }
        }
        if (reached == 0) {
            throw lastFailure;
        }
        return notes.stream().distinct().toList();
    }

    List<String> testConnection(DbSource dbConnection, DbSourceEndpoints.Target target) {
        // socket read 상한은 걸지 않는다 — 아래 짧은 connection/validation 타임아웃이 이 풀의 상한이다.
        HikariConfig config = JdbcDialectConfig.forConnection(dbConnection, target, 0);
        String jdbcUrl = config.getJdbcUrl();

        // fail-fast 단발 풀: 1커넥션, 짧은 connection 타임아웃. leak-detection 등 캐시 풀 설정은 불필요.
        config.setPoolName("conn-test-" + (dbConnection.getId() != null ? dbConnection.getId() : "transient"));
        config.setMaximumPoolSize(1);
        config.setMinimumIdle(0);
        config.setConnectionTimeout(testConnectionTimeout);
        // 풀을 세우며 붙어 보지 않는다 — Hikari 의 시작 검사는 실패한 시도마다 1초를 쉬고 다시 시도해 한도를 넘긴다.
        // 한도는 아래 연결을 받는 대기(connectionTimeout)가 지킨다.
        config.setInitializationFailTimeout(-1);
        JdbcDialectConfig.applyConnectTimeout(config, dbConnection.getDbType(), testConnectionTimeout);
        config.setValidationTimeout(Math.max(250L, testConnectionTimeout - 1000L));

        String testQuery = JdbcDialectConfig.probeQuery(dbConnection.getDbType());

        log.info("🔌 연결 테스트 시작 - type: {}, url: {}", dbConnection.getDbType(), jdbcUrl);
        try (HikariDataSource dataSource = new HikariDataSource(config)) {
            new JdbcTemplate(dataSource).queryForObject(testQuery, Integer.class);
            log.info("✅ 연결 테스트 성공 - {}", jdbcUrl);
            return hasExpressionFunction(dataSource)
                    ? List.of("이 DB 에 " + ExpressionCalls.FUNCTION + " 라는 함수가 있습니다 — quvi 는 스키마 없이 쓴 "
                            + ExpressionCalls.FUNCTION + "('…') 를 Semantic Layer expression 호출로 읽으므로, 그 함수는 "
                            + "스키마를 붙여(스키마." + ExpressionCalls.FUNCTION + "(…)) 불러야 합니다.")
                    : List.of();
        } catch (CannotGetJdbcConnectionException e) {
            // 드라이버가 낸 실패(거절·인증)가 있으면 Hikari 가 원인으로 싣는다 — 원인이 없으면 한도 안에 답이 없었던 것이다.
            if (e.getCause() instanceof SQLTransientConnectionException waited && waited.getCause() == null) {
                log.debug("연결 테스트가 한도 안에 연결을 받지 못했다", e);
                throw new DataAccessResourceFailureException(
                        "연결 테스트 한도(" + testConnectionTimeout + "ms) 안에 DB 가 답하지 않았습니다.");
            }
            throw e;
        }
    }

    // 표준 메타데이터라 방언을 타지 않는다. 구현하지 않은 드라이버는 "모른다" 로 넘긴다 — 연결 시험을 실패시키지 않는다.
    private static boolean hasExpressionFunction(HikariDataSource dataSource) {
        try (Connection connection = dataSource.getConnection()) {
            DatabaseMetaData metaData = connection.getMetaData();
            for (String name : List.of(ExpressionCalls.FUNCTION, ExpressionCalls.FUNCTION.toLowerCase(Locale.ROOT))) {
                try (ResultSet functions = metaData.getFunctions(null, null, name)) {
                    if (functions.next()) return true;
                }
            }
            return false;
        } catch (SQLException | RuntimeException | AbstractMethodError e) {
            log.debug("함수 목록을 읽지 못했다 — 이름 겹침 확인을 건너뛴다: {}", e.toString());
            return false;
        }
    }

    private void configurePool(HikariConfig config) {
        config.setMaximumPoolSize(poolMaxSize);
        config.setMinimumIdle(poolMinIdle);
        config.setConnectionTimeout(poolConnectionTimeout);
        config.setIdleTimeout(poolIdleTimeout);
        config.setMaxLifetime(poolMaxLifetime);
        config.setLeakDetectionThreshold(poolLeakDetectionThreshold);
        log.debug("🔌 Connection Pool 설정 - MaxPool: {}, MinIdle: {}, ConnTimeout: {}ms",
                config.getMaximumPoolSize(), config.getMinimumIdle(), config.getConnectionTimeout());
    }

    /**
     * <b>함정</b>: 이 값은 "쿼리 하나의 최대 시간"이 아니라 <b>read 하나가 블로킹될 수 있는 최대
     * 시간</b>이다. statement 상한보다 짧게 잡으면 정상적으로 오래 도는 쿼리가 여기서 먼저 끊기고
     * 앞의 두 겹({@code setQueryTimeout} · watchdog {@code cancel()}, {@link SqlExecutor})은 한 번도
     * 돌지 않는다. 그래서 값을 직접 받지 않고 statement 상한에서 파생시킨다.
     */
    static long socketReadTimeoutMs(int queryTimeoutSeconds) {
        if (queryTimeoutSeconds <= 0) {
            return 0;
        }
        return ((long) queryTimeoutSeconds + SOCKET_READ_GRACE_SECONDS) * 1000L;
    }

    /** 로그용 DbSource 식별 문자열 — 파일형은 주소·포트 슬롯이 비어 있어 경로로 적는다. */
    private String describeConnection(DbSource connection) {
        String schema = connection.getSchemaName() != null ? connection.getSchemaName() : "default";
        if (connection.usesFilePathCoordinate()) {
            return String.format("%s:%s@%s", connection.getDbType().name(),
                    connection.getDatabaseName(), schema);
        }
        return String.format("%s://%s:%d/%s@%s", connection.getDbType().name(),
                connection.getHost(), connection.getPort(), connection.getDatabaseName(), schema);
    }

    /**
     * 특정 connection 의 캐시된 JdbcTemplate/DataSource 를 evict/close 한다. connection 수정·비활성화 시 호출 —
     * 캐시된 {@link HikariDataSource} 는 생성 시점의 schema(search_path/USE/defaultSchema)·host·credential 을 config 에
     * baked-in 한다. idempotent — 캐시 미스면 no-op.
     */
    public void evictCache(Long dbConnectionId) {
        pools.evict(dbConnectionId);
    }

    @PreDestroy
    public void clearCache() {
        log.info("🔌 모든 캐시된 DataSource를 정리합니다");
        pools.clear();
    }
}
