package com.daquv.quvi.config.observability;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLTransientConnectionException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.datasource.AbstractDataSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: incident — 2026-08-25 admin 슬로우. "어느 구간이 느린가"를 보여주는 상시
 * 신호가 없어 원인(앱/DB 부하/DB 서버)을 가르는 데 반나절이 들었다. 그 신호의 재료가 되는
 * 두 가지를 잠근다: <b>요청당 DB 누적이 실제로 쌓이는가</b>, <b>임계를 넘긴 쿼리가 로그로
 * 나오는가</b>.
 *
 * Rule: OBS-A1, OBS-C1, OBS-I2, OBS-I6
 */
// SlowLogProperties.active 와 ObservedDataSource.armed 는 JVM 에 하나뿐인 static 이다. 클래스 병렬로 돌면
// 옆 클래스가 띄우는 Spring 컨텍스트의 @PostConstruct publish() 가 여기서 0ms 로 둔 임계를 기본값
// (1000ms/100ms)으로 덮어써 H2 의 1ms 미만 쿼리가 로그를 안 낸다.
@Isolated
class ObservedDataSourceTest {

    private static final String CREATE = "CREATE TABLE observed_probe (id INTEGER)";
    private static final String INSERT = "INSERT INTO observed_probe (id) VALUES (1)";
    private static final String SELECT = "SELECT id FROM observed_probe";

    private Logger logger;
    private ListAppender<ILoggingEvent> appender;

    @BeforeEach
    void setUp() {
        // 같은 JVM 에서 먼저 돈 @SpringBootTest 가 ApplicationReadyEvent 로 이미 arm 했을 수 있다.
        ObservedDataSource.disarm();
        logger = (Logger) LoggerFactory.getLogger(ObservedDataSource.class);
        appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(appender);
        ObservedDataSource.disarm();
        SlowLogProperties.reset();
    }

    @Test
    void accumulatesQueryCountAndTimeForTheBoundRequest() throws SQLException {
        enable(1000);
        ObservedDataSource dataSource = observed("accumulates");

        RequestDbStats stats = new RequestDbStats();
        try (RequestDbStats.Binding binding = RequestDbStats.bind(stats)) {
            runProbe(dataSource);
        }

        // create + insert + select = 3
        assertThat(stats.queryCount()).isEqualTo(3);
        assertThat(stats.queryMillis()).isGreaterThanOrEqualTo(0);
        assertThat(stats.maxQueryMillis()).isGreaterThanOrEqualTo(0);
    }

    @Test
    void logsQueryAndAcquireOverThreshold() throws SQLException {
        enable(0);
        ObservedDataSource dataSource = observed("logs");

        runProbe(dataSource);

        assertThat(lines()).anyMatch(line -> line.startsWith("SLOW QUERY") && line.contains("observed_probe"));
        assertThat(lines()).anyMatch(line -> line.startsWith("SLOW ACQUIRE"));
    }

    // 풀 고갈은 커넥션 타임아웃만큼 기다린 뒤 예외로 끝난다. 그 대기가 빠지면 요청 줄이 acquire 0 으로
    // 읽혀 풀 고갈이 "앱이 느리다"로 오인된다.
    @Test
    void countsAndLogsAFailedAcquire() {
        enable(0);
        ObservedDataSource dataSource = new ObservedDataSource(new FailingDataSource(30));

        RequestDbStats stats = new RequestDbStats();
        try (RequestDbStats.Binding binding = RequestDbStats.bind(stats)) {
            assertThatThrownBy(dataSource::getConnection)
                    .isInstanceOf(SQLTransientConnectionException.class);
        }

        assertThat(stats.acquireMillis()).isGreaterThanOrEqualTo(30);
        assertThat(lines()).anyMatch(line -> line.startsWith("SLOW ACQUIRE") && line.contains("획득 실패"));
    }

    @Test
    void staysSilentBeforeStartupCompletes() throws SQLException {
        new SlowLogProperties(true, 0, 0, 0, 0).publish();     // arm() 은 하지 않는다 = 기동 중
        ObservedDataSource dataSource = observed("silent");

        RequestDbStats stats = new RequestDbStats();
        try (RequestDbStats.Binding binding = RequestDbStats.bind(stats)) {
            runProbe(dataSource);
        }

        // 누적은 기동과 무관하게 돈다. 로그만 잠긴다 — Liquibase changeset 도배 방지.
        assertThat(stats.queryCount()).isEqualTo(3);
        assertThat(lines()).isEmpty();
    }

    @Test
    void doesNothingWhenDisabled() throws SQLException {
        new SlowLogProperties(false, 0, 0, 0, 0).publish();
        ObservedDataSource.arm();
        ObservedDataSource dataSource = observed("disabled");

        RequestDbStats stats = new RequestDbStats();
        try (RequestDbStats.Binding binding = RequestDbStats.bind(stats)) {
            runProbe(dataSource);
        }

        assertThat(stats.queryCount()).isZero();
        assertThat(lines()).isEmpty();
    }

    // ── helpers ──────────────────────────────────────────────────

    private void enable(long thresholdMs) {
        new SlowLogProperties(true, thresholdMs, thresholdMs, thresholdMs, 0).publish();
        ObservedDataSource.arm();
    }

    private ObservedDataSource observed(String dbName) {
        JdbcDataSource h2 = new JdbcDataSource();
        h2.setURL("jdbc:h2:mem:" + dbName + ";DB_CLOSE_DELAY=-1");
        h2.setUser("sa");
        return new ObservedDataSource(h2);
    }

    /** 풀 고갈을 흉내 낸다 — 타임아웃만큼 기다린 뒤 실패한다. */
    private static final class FailingDataSource extends AbstractDataSource {

        private final long waitMs;

        private FailingDataSource(long waitMs) {
            this.waitMs = waitMs;
        }

        @Override
        public Connection getConnection() throws SQLException {
            try {
                Thread.sleep(waitMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            throw new SQLTransientConnectionException("Connection is not available, request timed out");
        }

        @Override
        public Connection getConnection(String username, String password) throws SQLException {
            return getConnection();
        }
    }

    /** ANSI SQL only — 벤더 종속 구문을 쓰지 않는다 (CLAUDE.md DB compatibility). */
    private void runProbe(ObservedDataSource dataSource) throws SQLException {
        try (Connection connection = dataSource.getConnection()) {
            try (Statement statement = connection.createStatement()) {
                statement.execute(CREATE);
                statement.executeUpdate(INSERT);
            }
            try (PreparedStatement statement = connection.prepareStatement(SELECT);
                 ResultSet resultSet = statement.executeQuery()) {
                assertThat(resultSet.next()).isTrue();
            }
        }
    }

    /**
     * 이 스레드가 낸 줄만 센다. appender 가 걸리는 logger 는 JVM 에 하나뿐인데, 먼저 뜬 Spring
     * 컨텍스트는 캐시로 살아 있어 그쪽 스레드가 낸 줄이 함께 담길 수 있다. 잠그려는 주장은
     * "내 probe 가 로그를 냈나" 이지 "로거에 몇 줄이 오나" 가 아니다.
     */
    private List<String> lines() {
        String thisThread = Thread.currentThread().getName();
        // 옆 스레드가 읽는 도중에도 append 한다. AppenderBase.doAppend 가 appender 를 잠그므로
        // 같은 잠금 안에서 떠야 ConcurrentModificationException 이 안 난다.
        List<ILoggingEvent> events;
        synchronized (appender) {
            events = new ArrayList<>(appender.list);
        }
        return events.stream()
                .filter(e -> thisThread.equals(e.getThreadName()))
                .map(ILoggingEvent::getFormattedMessage)
                .toList();
    }
}
