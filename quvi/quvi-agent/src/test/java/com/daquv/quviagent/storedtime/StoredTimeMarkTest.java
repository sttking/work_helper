package com.daquv.quviagent.storedtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import com.daquv.quviagent.coordination.AgentInstance;
import com.daquv.quviagent.coordination.InstanceEntry;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * invariant — 저장된 시각의 기준은 DB 마다 한 번 정해지고, 그 뒤의 기동은 JVM 시간대가 무엇이든 그것을 따른다. 정할 근거가 서로
 * 어긋나거나 모르는 표시면 추측하지 않고 기동을 멈춘다.
 *
 * Rule: DL-I26
 */
class StoredTimeMarkTest {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final ZoneId UTC = ZoneId.of("UTC");

    private DriverManagerDataSource db;
    private JdbcTemplate jdbc;

    @BeforeEach
    void schema() {
        db = new DriverManagerDataSource("jdbc:h2:mem:mark" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        jdbc = new JdbcTemplate(db);
        jdbc.execute("CREATE TABLE quring_deployment_setting (setting_key VARCHAR(64) PRIMARY KEY, setting_value VARCHAR(255)"
                + " NOT NULL, updated_by VARCHAR(100) NOT NULL, updated_at TIMESTAMP NOT NULL)");
        jdbc.execute("CREATE TABLE quring_deployment_secret (secret_name VARCHAR(64) PRIMARY KEY)");
        jdbc.execute("CREATE TABLE quring_session (session_id VARCHAR(64) PRIMARY KEY)");
        jdbc.execute("CREATE TABLE quring_audit_log (actor VARCHAR(100), verb VARCHAR(64), logged_at TIMESTAMP)");
        jdbc.execute("CREATE TABLE quring_instance (instance_id VARCHAR(64), boot_id VARCHAR(64), started_at TIMESTAMP,"
                + " seen_at TIMESTAMP, address VARCHAR(255), PRIMARY KEY (instance_id, boot_id))");
        jdbc.execute("CREATE TABLE quvi_login_session (user_id VARCHAR(255), opened_at TIMESTAMP)");
    }

    @Test
    void aNewDatabaseIsOnUtcAndStaysSo() {
        assertThat(read(SEOUL, null)).isEqualTo("utc");
        used();
        assertThat(read(SEOUL, null)).isEqualTo("utc");
        assertThat(read(UTC, null)).isEqualTo("utc");
    }

    @Test
    void aDatabaseAnEarlierVersionUsedKeepsItsZoneWhenTheJvmMoves() {
        used();
        assertThat(read(SEOUL, null)).isEqualTo("jvm:Asia/Seoul");
        assertThat(read(UTC, null)).as("TZ 를 바꿔도 저장된 시각은 그대로 읽힌다").isEqualTo("jvm:Asia/Seoul");
    }

    @Test
    void storedLoginsThatPointToAnotherZoneStopTheStartUntilSomeoneNamesIt() {
        used();
        login("ada", "2026-06-15T21:00:00", "2026-06-15T03:00:00");

        assertThatThrownBy(() -> read(UTC, null)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("UTC+09:00").hasMessageContaining("QUVI_AGENT_STORED_TIME_FORMER_ZONE");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_deployment_setting", Long.class)).isZero();

        assertThat(read(UTC, SEOUL)).isEqualTo("jvm:Asia/Seoul");
    }

    @Test
    void storedLoginsThatAgreeOrTellNothingDoNotStopTheStart() {
        used();
        login("ada", "2026-06-15T21:00:00", "2026-06-15T03:00:10");
        login("ben", "2026-06-15T22:00:00", "2026-06-15T09:07:00");

        assertThat(read(SEOUL, null)).isEqualTo("jvm:Asia/Seoul");
    }

    @Test
    void aSettingAgainstTheMarkAndAnUnknownMarkStopTheStart() {
        used();
        read(SEOUL, null);
        assertThatThrownBy(() -> read(SEOUL, UTC)).isInstanceOf(IllegalStateException.class).hasMessageContaining("former-zone");

        jdbc.update("UPDATE quring_deployment_setting SET setting_value = 'tai'");
        assertThatThrownBy(() -> read(SEOUL, null)).isInstanceOf(IllegalStateException.class).hasMessageContaining("tai");
    }

    @Test
    void instancesThatStartTogetherAgree() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            List<Callable<String>> starts = IntStream.range(0, 4)
                    .<Callable<String>>mapToObj(i -> () -> read(i % 2 == 0 ? SEOUL : UTC, null)).toList();
            for (var start : pool.invokeAll(starts)) {
                assertThat(start.get()).isEqualTo("utc");
            }
        } finally {
            pool.shutdownNow();
        }
    }

    /** 옮기기는 표시 줄을 쥔 채 산 인스턴스를 센다 — 옛 표시를 읽은 기동이 거기서 빠지면 그 인스턴스는 옮긴 뒤에도 옛 기준으로 쓴다. */
    @Test
    void aStartWaitsForAMoveAndIsCountedOnceItHasRead() throws Exception {
        read(SEOUL, null);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_instance", Long.class)).isEqualTo(1);
        jdbc.execute("SET DEFAULT_LOCK_TIMEOUT 10000");
        try (Connection moving = db.getConnection(); Statement st = moving.createStatement()) {
            moving.setAutoCommit(false);
            st.executeUpdate("UPDATE quring_deployment_setting SET setting_value = 'jvm:Asia/Seoul'");
            CompletableFuture<String> start = CompletableFuture.supplyAsync(() -> read(SEOUL, null));
            Thread.sleep(300);
            assertThat(start).isNotDone();
            moving.commit();
            assertThat(start.get(10, TimeUnit.SECONDS)).isEqualTo("jvm:Asia/Seoul");
        }
    }

    /** 표시를 읽고 첫 heartbeat 까지 한도를 넘긴 기동은 세어지지 않아, 그 사이 옮겨졌을 수 있다. */
    @Test
    void anInstanceThatWasNotCountedComesBackOnlyOnTheSameMark() {
        used();
        AgentInstance late = AgentInstance.boot("late");
        StoredTimeMark mark = new StoredTimeMark(db, SEOUL, null, late);
        StoredTimeBasis known = mark.read();

        assertThat(mark.enter(() -> known, "http://a:1")).isEqualTo(InstanceEntry.Answer.REFRESHED);
        assertThat(jdbc.queryForObject("SELECT address FROM quring_instance", String.class)).isEqualTo("http://a:1");
        jdbc.update("DELETE FROM quring_instance");
        assertThat(mark.enter(() -> known, "http://a:1")).isEqualTo(InstanceEntry.Answer.ADDED);

        jdbc.update("DELETE FROM quring_instance");
        jdbc.update("UPDATE quring_deployment_setting SET setting_value = 'utc'");
        assertThat(mark.enter(() -> known, "http://a:1")).isEqualTo(InstanceEntry.Answer.REFUSED);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_instance", Long.class)).isZero();
    }

    private String read(ZoneId jvm, ZoneId former) {
        return new StoredTimeMark(db, jvm, former, AgentInstance.boot("test")).read().mark();
    }

    private void used() {
        jdbc.update("INSERT INTO quring_deployment_secret VALUES ('signing')");
    }

    private void login(String user, String opened, String logged) {
        jdbc.update("INSERT INTO quvi_login_session VALUES (?, ?)", user, LocalDateTime.parse(opened));
        jdbc.update("INSERT INTO quring_audit_log VALUES (?, 'LOGIN', ?)", user, LocalDateTime.parse(logged));
    }
}
