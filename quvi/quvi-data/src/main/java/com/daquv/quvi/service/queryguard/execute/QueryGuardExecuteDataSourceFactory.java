package com.daquv.quvi.service.queryguard.execute;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbTransport;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.sql.ConnectionPoolCache;
import com.daquv.quvi.service.sql.ConnectionPoolHolder;
import com.daquv.quvi.service.sql.DbSourceEndpoints;
import com.daquv.quvi.service.sql.JdbcDialectConfig;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;

import javax.sql.DataSource;

/**
 * Query Guard execute 단계 전용 DataSource 팩토리.
 *
 * <p>일반 user-DB 풀({@code JdbcTemplateResolver})은 고객 NL2SQL 실행·predict-timeout gate 등
 * 다른 워크로드와 공유된다. execute 단계는 분포 샘플링 fetch 가 무한 hang 할 수 있는데
 * (Oracle 의 {@code execute()} 는 parse+cursor open 만 하고 통과, 실제 정렬/조인 연산은 첫
 * {@code ResultSet.next()} 에서 일어나며 {@code setQueryTimeout} 은 fetch 에 미적용), 그걸 끊을
 * socket read timeout 은 고객 질의의 상한보다 <b>훨씬 짧아야</b> 한다 — 공유 풀의 값을 줄이면 고객
 * 쿼리가 먼저 끊긴다. 그래서 execute 만의 격리된 작은 풀을 connection 단위로 캐시하고 제 상한을 건다.
 * 갈리는 것은 <b>풀 파라미터뿐</b>이고 방언 설정은 {@link JdbcDialectConfig} 를 공유한다.</p>
 *
 * <p>⛔ 이 자리를 {@code stmt.cancel()} 로 대체하지 말 것 — Oracle thin 의 cancel BREAK 가 connection 자체를
 * closed 로 만든다(참고: {@code DomainValueProbe}). cancel 은 그 부작용을 감수할 최후 수단으로만
 * 쓰인다({@code QueryGuardExecuteService} 의 hard-cap watchdog 이 cancel 후 곧바로 abort 한다).</p>
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "quvi.query-guard.enabled", havingValue = "true")
public class QueryGuardExecuteDataSourceFactory implements ConnectionPoolHolder {

    /** fetch/socket read timeout (ms). execute 의 {@code setQueryTimeout} 보다 여유 있게 둬 안전망으로만 발화. */
    @Value("${quvi.query-guard.execute.read-timeout-ms:60000}")
    private int readTimeoutMs;

    @Value("${quvi.query-guard.execute.pool.max-size:2}")
    private int maxPoolSize;

    @Value("${quvi.query-guard.execute.pool.min-idle:0}")
    private int minIdle;

    @Value("${quvi.query-guard.execute.pool.connection-timeout-ms:10000}")
    private long connectionTimeoutMs;

    @Value("${quvi.query-guard.execute.pool.idle-timeout-ms:30000}")
    private long idleTimeoutMs;

    @Value("${quvi.query-guard.execute.pool.max-lifetime-ms:600000}")
    private long maxLifetimeMs;

    private record Pool(HikariDataSource hikari, DataSource observed, DbSourceEndpoints.Target target) {}

    private final ConnectionPoolCache<Pool> cache = new ConnectionPoolCache<>("query-guard-execute",
            pool -> {
                if (!pool.hikari().isClosed()) {
                    pool.hikari().close();
                }
            },
            pool -> pool.hikari().isClosed() ? 0 : pool.hikari().getHikariPoolMXBean().getActiveConnections(),
            // execute 는 hard-cap watchdog 이 SQL 을 끊어 접속이 곧 돌아온다 — 접속 수명 상한이면 넉넉하다.
            () -> Duration.ofMillis(maxLifetimeMs),
            Pool::target);

    @Override
    public ConnectionPoolCache<?> connectionPools() {
        return cache;
    }

    /**
     * 주어진 DbSource 에 대한 execute 전용 DataSource 반환. BigQuery 는 JDBC 미사용이므로 null 반환 —
     * caller 가 {@code UnsupportedOperationException} 으로 처리해 기존 동작(공유 resolver)과 동일.
     */
    public DataSource getOrCreate(DbSource conn) {
        if (conn == null || conn.transport() != DbTransport.JDBC) return null;
        // 야간 사이클도 고객 DB 로 실제 SQL 을 보낸다 — 운영자가 내려둔 DbSource 에 밤에만 예외를 두면
        // "쓰지 말라"는 결정이 낮에만 지켜진다.
        if (!conn.isActive()) {
            evict(conn.getId());
            throw new BusinessException(ExceptionMessage.DB_CONNECTION_INACTIVE);
        }
        return cache.get(conn, this::build).observed();
    }

    private Pool build(DbSource conn) {
        // host 칸이 이중화 후보 목록이면 앞에서부터 열어 검증 질의에 답하는 첫 후보에 풀을 묶는다 — 아니면 한 번이다.
        return DbSourceEndpoints.openFirst(conn, target -> open(conn, target)).value();
    }

    private Pool open(DbSource conn, DbSourceEndpoints.Target target) {
        HikariConfig cfg = JdbcDialectConfig.forConnection(conn, target, readTimeoutMs);
        cfg.setPoolName("query-guard-execute-" + conn.getId());
        cfg.setMaximumPoolSize(maxPoolSize);
        cfg.setMinimumIdle(minIdle);
        cfg.setConnectionTimeout(connectionTimeoutMs);
        cfg.setIdleTimeout(idleTimeoutMs);
        cfg.setMaxLifetime(maxLifetimeMs);
        cfg.setLeakDetectionThreshold(0); // execute 는 SQL 1건 당 connection 을 장시간 점유할 수 있어 비활성
        log.info("[QueryGuardExecuteDataSourceFactory] create pool={} max={} readTimeoutMs={} url={}",
                cfg.getPoolName(), maxPoolSize, readTimeoutMs, cfg.getJdbcUrl());
        HikariDataSource hikari = new HikariDataSource(cfg);
        DataSource observed = DbSourceEndpoints.observed(hikari, target);
        // 붙기만 하고 질의를 받지 않는 후보에 묶이면 조회 풀과 다른 서버로 간다 — 조회 풀과 같은 검증 질의로 거른다.
        try {
            new JdbcTemplate(observed).queryForObject(JdbcDialectConfig.probeQuery(conn.getDbType()), Integer.class);
        } catch (RuntimeException e) {
            hikari.close();
            throw e;
        }
        return new Pool(hikari, observed, target);
    }

    /** connection 수정·비활성화 시 호출. idempotent — 캐시 미스면 no-op. */
    public void evict(Long dbConnectionId) {
        cache.evict(dbConnectionId);
    }

    @PreDestroy
    public void close() {
        cache.clear();
    }
}
