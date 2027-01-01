package com.daquv.quvi.config.observability;

import java.io.PrintWriter;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.CallableStatement;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.sql.Statement;
import java.util.Set;
import java.util.logging.Logger;

import javax.sql.DataSource;

import lombok.extern.slf4j.Slf4j;

/**
 * 앱 DB DataSource 를 감싸 <b>커넥션 획득 시간</b>과 <b>개별 쿼리 실행 시간</b>을 잰다.
 * 임계 초과분만 WARN 으로 남기고, 전량은 요청 단위 누적({@link RequestDbStats})으로만 흐른다.
 *
 * <p>why 두 시간을 따로 재는가: 획득만 느리면 풀 고갈이거나 DB 서버가 느린 것이고, 쿼리만 느리면
 * 무거운 질의다. 한 숫자로 합치면 이 둘이 구분되지 않아 원인 추적이 다시 추측으로 돌아간다.
 *
 * <p>의존성을 늘리지 않으려고 JDK 프록시로 직접 감싼다. 성능 계측 라이브러리를 하나 들이는 것보다
 * 이 파일 하나가 싸다는 판단이고, 잰다/안 잰다의 게이트는 두 겹이다:
 * <ul>
 *   <li>{@link SlowLogProperties} 가 아직 없거나 꺼져 있으면 커넥션을 <b>감싸지도 않는다</b> —
 *       Liquibase·Hibernate 부트스트랩이 프록시를 타지 않는다.</li>
 *   <li>{@link #arm()} 전(=ApplicationReadyEvent 전)에는 로깅하지 않는다. 기동 중 changeset 수백
 *       개가 slow query 로그를 도배하는 것을 막는다. 누적은 요청 스코프라 기동과 무관하다.</li>
 * </ul>
 *
 * <p>범위: <b>앱 DB 전용</b>이다. 고객 DB 풀({@code JdbcTemplateResolver} /
 * {@code QueryGuardExecuteDataSourceFactory})은 스프링 컨테이너 밖에서 만들어져 여기 걸리지 않는다 —
 * 그쪽 SQL 계측은 발화 Agent 소관이다.
 */
@Slf4j
final class ObservedDataSource implements DataSource {

    /** SQL 원문은 로그 한 줄을 삼킬 수 있다 — 어느 쿼리인지 알아볼 만큼만 남긴다. */
    private static final int SQL_MAX_CHARS = 500;

    private static final Set<String> EXECUTE_METHODS = Set.of(
            "execute", "executeQuery", "executeUpdate", "executeLargeUpdate",
            "executeBatch", "executeLargeBatch");

    private static volatile boolean armed;

    private final DataSource delegate;

    ObservedDataSource(DataSource delegate) {
        this.delegate = delegate;
    }

    /** 기동이 끝났다 — 이제부터 임계 초과를 로그로 낸다. */
    static void arm() {
        armed = true;
    }

    /** 테스트용 되돌리기. 프로덕션 경로에서 호출하지 않는다. */
    static void disarm() {
        armed = false;
    }

    @Override
    public Connection getConnection() throws SQLException {
        long start = System.nanoTime();
        Connection connection;
        try {
            connection = delegate.getConnection();
        } catch (SQLException | RuntimeException e) {
            // 실패한 획득도 잰다 — 풀 고갈은 커넥션 타임아웃만큼 기다린 뒤 예외로 끝난다. 빼면 요청 줄의
            // acquire 합이 0 에 가까워 풀 고갈이 "앱이 느리다"로 읽힌다.
            recordAcquire(System.nanoTime() - start, true);
            throw e;
        }
        return afterAcquire(connection, System.nanoTime() - start);
    }

    @Override
    public Connection getConnection(String username, String password) throws SQLException {
        long start = System.nanoTime();
        Connection connection;
        try {
            connection = delegate.getConnection(username, password);
        } catch (SQLException | RuntimeException e) {
            recordAcquire(System.nanoTime() - start, true);
            throw e;
        }
        return afterAcquire(connection, System.nanoTime() - start);
    }

    private Connection afterAcquire(Connection connection, long elapsedNanos) {
        if (!recordAcquire(elapsedNanos, false)) {
            return connection;
        }
        return (Connection) Proxy.newProxyInstance(
                ObservedDataSource.class.getClassLoader(),
                new Class<?>[]{Connection.class},
                new ConnectionHandler(connection));
    }

    /** @return false 면 계측이 꺼져 있다 — 커넥션을 감싸지 않는다 */
    private static boolean recordAcquire(long elapsedNanos, boolean failed) {
        SlowLogProperties properties = SlowLogProperties.active();
        if (properties == null || !properties.isEnabled()) {
            return false;
        }
        RequestDbStats.recordAcquire(elapsedNanos);
        long elapsedMs = elapsedNanos / 1_000_000L;
        if (armed && elapsedMs >= properties.getAcquireThresholdMs()) {
            log.warn("SLOW ACQUIRE {}ms{} — 풀 고갈이거나 DB 서버가 느린 것이다 (쿼리 자체와 무관)",
                    elapsedMs, failed ? " (획득 실패)" : "");
        }
        return true;
    }

    private static void recordExecution(String sql, long elapsedNanos) {
        RequestDbStats.recordQuery(elapsedNanos);
        SlowLogProperties properties = SlowLogProperties.active();
        long elapsedMs = elapsedNanos / 1_000_000L;
        if (armed && properties != null && elapsedMs >= properties.getQueryThresholdMs()) {
            log.warn("SLOW QUERY {}ms — {}", elapsedMs, truncate(sql));
        }
    }

    private static String truncate(String sql) {
        if (sql == null) {
            return "(sql 미상)";
        }
        String flat = sql.replaceAll("\\s+", " ").strip();
        return flat.length() <= SQL_MAX_CHARS ? flat : flat.substring(0, SQL_MAX_CHARS) + "…";
    }

    /** 리플렉션 호출의 원래 예외를 그대로 올린다 — 프록시가 예외 타입을 바꾸면 호출자 처리가 깨진다. */
    private static Object invoke(Object target, Method method, Object[] args) throws Throwable {
        try {
            return method.invoke(target, args);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }

    private record ConnectionHandler(Connection connection) implements InvocationHandler {

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
            Object result = ObservedDataSource.invoke(connection, method, args);
            if (!(result instanceof Statement statement)) {
                return result;
            }
            // prepare* 는 SQL 이 생성 시점에 고정된다. createStatement 는 execute 인자로 온다.
            String sql = args != null && args.length > 0 && args[0] instanceof String s ? s : null;
            Class<?> iface = statement instanceof CallableStatement ? CallableStatement.class
                    : statement instanceof PreparedStatement ? PreparedStatement.class
                    : Statement.class;
            return Proxy.newProxyInstance(
                    ObservedDataSource.class.getClassLoader(),
                    new Class<?>[]{iface},
                    new StatementHandler(statement, sql));
        }
    }

    private record StatementHandler(Statement statement, String preparedSql) implements InvocationHandler {

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
            if (!EXECUTE_METHODS.contains(method.getName())) {
                return ObservedDataSource.invoke(statement, method, args);
            }
            String sql = args != null && args.length > 0 && args[0] instanceof String s ? s : preparedSql;
            long start = System.nanoTime();
            try {
                return ObservedDataSource.invoke(statement, method, args);
            } finally {
                // 실패한 쿼리도 시간을 쓴다 — 느린 요청의 원인이 예외로 끝난 쿼리인 경우가 있다.
                recordExecution(sql, System.nanoTime() - start);
            }
        }
    }

    /**
     * ⛔ 지우지 말 것 — 이 메서드가 없으면 <b>커넥션 풀이 종료되지 않는다.</b> 스프링은 destroy
     * 메서드를 <em>후처리된 객체</em>에서 이름으로 추론하는데(auto-config 의 DataSource 빈은
     * {@code close} 추론에 기대고 있다), 감싼 쪽에 {@code close()} 가 없으면 추론이 실패하고
     * Hikari 는 종료 훅 없이 남는다.
     */
    public void close() {
        if (delegate instanceof AutoCloseable closeable) {
            try {
                closeable.close();
            } catch (Exception e) {
                log.warn("DataSource close 실패: {}", e.toString());
            }
        }
    }

    // ── 나머지는 순수 위임 ──────────────────────────────────────────

    @Override
    public PrintWriter getLogWriter() throws SQLException {
        return delegate.getLogWriter();
    }

    @Override
    public void setLogWriter(PrintWriter out) throws SQLException {
        delegate.setLogWriter(out);
    }

    @Override
    public void setLoginTimeout(int seconds) throws SQLException {
        delegate.setLoginTimeout(seconds);
    }

    @Override
    public int getLoginTimeout() throws SQLException {
        return delegate.getLoginTimeout();
    }

    @Override
    public Logger getParentLogger() throws SQLFeatureNotSupportedException {
        return delegate.getParentLogger();
    }

    @Override
    public <T> T unwrap(Class<T> iface) throws SQLException {
        return iface.isInstance(this) ? iface.cast(this) : delegate.unwrap(iface);
    }

    @Override
    public boolean isWrapperFor(Class<?> iface) throws SQLException {
        return iface.isInstance(this) || delegate.isWrapperFor(iface);
    }
}
