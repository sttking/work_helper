package com.daquv.quvi.service.pipeline;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: boundary — the statements that keep one run per Pipeline behave the same on each database quvi-data keeps its own
 * rows in. A press's WAITING row and its running mark become visible together, so another connection never sees a
 * WAITING row that holds no mark (MariaDB reads at REPEATABLE READ by default, PostgreSQL at READ COMMITTED). Of two
 * presses that mark the same Pipeline at once, the second waits for the first and then finds the mark taken. A run's
 * own end, racing the closer that marks it UNKNOWN, never overwrites UNKNOWN.
 *
 * <p>문장은 {@code PipelineRepository} · {@code PipelineRunRepository} 의 조건을 건 UPDATE 를 칸 이름 그대로 옮긴 것이다 — 그쪽을
 * 바꾸면 여기도 바꾼다.
 *
 * <p>실행: {@code docker-compose.dialect-it.yml} (postgres · maria 서비스 + Failsafe {@code -Dgroups=dialect}). 서버 주소는 compose
 * 서비스명이 기본값이다. PostgreSQL 은 자기 schema 에서, MariaDB 는 probedb 의 자기 이름 테이블에서 돈다.
 */
@Tag("dialect")
class PipelineRunMarkSeamIntegrationTest {

    private static final String SCHEMA = "pipeline_run_mark";
    private static final String PIPELINE = "pl_mark_pipeline";
    private static final String RUN = "pl_mark_run";

    record Target(String name, String url, String user, String password, String adminUrl) {
        @Override
        public String toString() {
            return name;
        }

        Connection open() throws Exception {
            Connection c = DriverManager.getConnection(url, user, password);
            c.setAutoCommit(false);
            return c;
        }
    }

    static Stream<Target> targets() {
        String pg = System.getenv().getOrDefault("DIALECT_POSTGRES_HOST",
                System.getProperty("dialect.postgres.host", "postgres"));
        List<Target> out = new ArrayList<>();
        out.add(new Target("postgres", "jdbc:postgresql://" + pg + ":5432/testdb?currentSchema=" + SCHEMA, "testuser",
                "testpw", "jdbc:postgresql://" + pg + ":5432/testdb"));
        String maria = System.getProperty("dialect.maria.hosts", "maria-10-6,maria-10-11,maria-11-4");
        for (String host : maria.split(",")) {
            if (host.isBlank()) continue;
            out.add(new Target(host.trim(), "jdbc:mysql://" + host.trim() + ":3306/probedb?useSSL=false"
                    + "&allowPublicKeyRetrieval=true", "probe", "probe_pw", null));
        }
        return out.stream();
    }

    private static void prepare(Target t) throws Exception {
        if (t.adminUrl() != null) {
            try (Connection admin = DriverManager.getConnection(t.adminUrl(), t.user(), t.password())) {
                exec(admin, "DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
                exec(admin, "CREATE SCHEMA " + SCHEMA);
            }
        }
        try (Connection c = DriverManager.getConnection(t.url(), t.user(), t.password())) {
            exec(c, "DROP TABLE IF EXISTS " + PIPELINE);
            exec(c, "DROP TABLE IF EXISTS " + RUN);
            exec(c, "CREATE TABLE " + PIPELINE + " (pipeline_id BIGINT NOT NULL PRIMARY KEY, running_run_id BIGINT,"
                    + " running_owner_instance_id VARCHAR(255), revision BIGINT DEFAULT 0 NOT NULL)");
            exec(c, "CREATE TABLE " + RUN + " (pipeline_run_id BIGINT NOT NULL PRIMARY KEY, pipeline_id BIGINT NOT NULL,"
                    + " state_cd VARCHAR(20) NOT NULL)");
            exec(c, "INSERT INTO " + PIPELINE + " (pipeline_id) VALUES (1)");
        }
    }

    // PipelineRunner.start 의 한 트랜잭션: WAITING 행을 넣고 실행 중 표시를 건다. 지면 넣은 행을 지운다.
    private static int press(Connection c, long runId) throws Exception {
        update(c, "INSERT INTO " + RUN + " (pipeline_run_id, pipeline_id, state_cd) VALUES (?, 1, 'WAITING')", runId);
        int marked = update(c, "UPDATE " + PIPELINE + " SET running_run_id = ?, revision = revision + 1"
                + " WHERE pipeline_id = 1 AND running_run_id IS NULL", runId);
        if (marked != 1) update(c, "DELETE FROM " + RUN + " WHERE pipeline_run_id = ?", runId);
        return marked;
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("targets")
    void aPressThatLostLeavesNoWaitingRowAnyoneCouldPromote(Target t) throws Exception {
        prepare(t);
        ExecutorService second = Executors.newSingleThreadExecutor();
        try (Connection first = t.open(); Connection other = t.open(); Connection reader = t.open()) {
            assertThat(press(first, 101)).isEqualTo(1);
            Future<Integer> lost = second.submit(() -> press(other, 102));

            assertThat(waiting(reader)).isEmpty();
            reader.commit();

            first.commit();
            assertThat(lost.get(60, TimeUnit.SECONDS)).isZero();
            other.commit();

            assertThat(waiting(reader)).containsExactly(101L);
            assertThat(update(reader, "UPDATE " + PIPELINE + " SET running_owner_instance_id = 'i2'"
                    + " WHERE pipeline_id = 1 AND running_run_id = ?", 102L)).isZero();
            assertThat(update(reader, "UPDATE " + PIPELINE + " SET running_owner_instance_id = 'i2'"
                    + " WHERE pipeline_id = 1 AND running_run_id = ?", 101L)).isEqualTo(1);
            reader.commit();
        } finally {
            second.shutdownNow();
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("targets")
    void aRunsOwnEndNeverOverwritesTheUnknownItWasClosedWith(Target t) throws Exception {
        prepare(t);
        try (Connection c = t.open()) {
            update(c, "INSERT INTO " + RUN + " (pipeline_run_id, pipeline_id, state_cd) VALUES (?, 1, 'RUNNING')", 201L);
            c.commit();
        }
        ExecutorService ender = Executors.newSingleThreadExecutor();
        try (Connection closer = t.open(); Connection thread = t.open()) {
            assertThat(update(closer, "UPDATE " + RUN + " SET state_cd = 'UNKNOWN'"
                    + " WHERE pipeline_run_id = ? AND state_cd IN ('WAITING', 'RUNNING')", 201L)).isEqualTo(1);
            Future<Integer> end = ender.submit(() -> {
                int n = update(thread, "UPDATE " + RUN + " SET state_cd = 'FAILED'"
                        + " WHERE pipeline_run_id = ? AND state_cd = 'RUNNING'", 201L);
                thread.commit();
                return n;
            });
            closer.commit();

            assertThat(end.get(60, TimeUnit.SECONDS)).isZero();
            try (PreparedStatement ps = closer.prepareStatement("SELECT state_cd FROM " + RUN
                    + " WHERE pipeline_run_id = 201"); ResultSet rs = ps.executeQuery()) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getString(1)).isEqualTo("UNKNOWN");
            }
            closer.commit();
        } finally {
            ender.shutdownNow();
        }
    }

    private static List<Long> waiting(Connection c) throws Exception {
        List<Long> out = new ArrayList<>();
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery(
                "SELECT pipeline_run_id FROM " + RUN + " WHERE state_cd = 'WAITING' ORDER BY pipeline_run_id")) {
            while (rs.next()) out.add(rs.getLong(1));
        }
        return out;
    }

    private static int update(Connection c, String sql, long id) throws Exception {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setLong(1, id);
            return ps.executeUpdate();
        }
    }

    private static void exec(Connection c, String sql) throws Exception {
        try (Statement st = c.createStatement()) {
            st.execute(sql);
        }
    }
}
