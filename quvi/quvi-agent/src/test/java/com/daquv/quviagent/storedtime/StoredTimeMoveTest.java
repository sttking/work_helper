package com.daquv.quviagent.storedtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;

import javax.sql.DataSource;

import com.daquv.quviagent.coordination.AgentInstance;
import com.daquv.quviagent.settings.DeploymentMarks;
import com.daquv.quviagent.storedvalue.StoredCodes;
import com.zaxxer.hikari.HikariDataSource;

import jakarta.persistence.Column;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import org.hibernate.StatelessSession;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

/**
 * invariant — 옮긴 앞뒤로 앱이 읽는 시각은 모두 같고, 표시를 따르는 칸의 글자만 바뀐다. 한 번만 옮겨지고, 되돌리면 글자까지 처음과 같고, 옮기지
 * 못하면 아무것도 바뀌지 않는다.
 *
 * Rule: DL-I27
 */
@SpringBootTest
@TestPropertySource(properties = {"spring.datasource.url=jdbc:h2:mem:storedtimemove;DB_CLOSE_DELAY=-1",
        "quvi.agent.coordination.heartbeat-ms=86400000"})
class StoredTimeMoveTest {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final LocalDateTime TIME = LocalDateTime.parse("2026-06-15T12:34:56");
    private static final int KEYED_ROWS = 24;
    // 같은 DB 를 쓰는 다른 시험 context 의 인스턴스를 세지 않는다 — 한도가 앞날이면 살아 있는 것이 없다.
    private static final long NOBODY = -3600;

    @Autowired
    private EntityManagerFactory entities;
    @Autowired
    private DataSource dataSource;
    @Autowired
    private StoredTimeJavaType type;
    @Autowired
    private AgentInstance self;
    @Autowired
    private DeploymentMarks marks;
    @Autowired
    private JdbcTemplate jdbc;

    private StoredTimeBasis before;

    @BeforeEach
    void anOldDatabase() {
        before = type.basis();
        type.switchTo(StoredTimeBasis.writtenBy(SEOUL));
        jdbc.update("DELETE FROM quring_deployment_setting WHERE setting_key IN (?, ?)", StoredTimeMark.KEY, StoredTimeMark.MOVED_FROM);
        jdbc.update("INSERT INTO quring_deployment_setting (setting_key, setting_value, updated_by, updated_at)"
                + " VALUES (?, 'jvm:Asia/Seoul', 'system', CURRENT_TIMESTAMP)", StoredTimeMark.KEY);
    }

    @AfterEach
    void putBack() {
        type.switchTo(before);
        jdbc.update("DELETE FROM quring_deployment_setting WHERE setting_key = ?", StoredTimeMark.MOVED_FROM);
        jdbc.update("UPDATE quring_deployment_setting SET setting_value = ? WHERE setting_key = ?", before.mark(), StoredTimeMark.KEY);
    }

    @Test
    void everyTimeReadsTheSameBeforeAndAfter_andMovingBackRestoresTheText() throws Exception {
        for (Class<?> entity : withTimes()) {
            fill(entity);
        }
        Map<String, List<Object>> read = read();
        Map<String, List<Object>> moving = text(true);
        Map<String, List<Object>> staying = text(false);
        assertThat(moving.size()).as("옮길 칸").isGreaterThan(100);
        assertThat(moving.keySet()).allMatch(c -> c.startsWith("quring_"));

        StoredTimeMove.Moved moved = move(NOBODY, SEOUL).move(false, 60);

        assertThat(moved.to()).isEqualTo("utc");
        assertThat(read()).isEqualTo(read);
        assertThat(text(false)).as("DB 시계와 quvi-data 의 벽시계").isEqualTo(staying);
        Map<String, List<Object>> after = text(true);
        moving.forEach((column, times) -> assertThat(after.get(column)).as(column)
                .isEqualTo(times.stream().map(t -> t == null ? null : (Object) ((LocalDateTime) t).plusHours(9)).toList()));

        assertThatThrownBy(() -> move(NOBODY, SEOUL).move(false, 60)).isInstanceOf(StoredTimeRefused.class)
                .hasMessageContaining("already in UTC");
        assertThat(text(true)).isEqualTo(after);

        move(NOBODY, null).move(true, 60);

        assertThat(type.basis().mark()).isEqualTo("jvm:Asia/Seoul");
        assertThat(text(true)).isEqualTo(moving);
        assertThat(read()).isEqualTo(read);
        assertThatThrownBy(() -> move(NOBODY, null).move(true, 60)).isInstanceOf(StoredTimeRefused.class)
                .hasMessageContaining("nothing to move back");
    }

    @Test
    void aMoveThatFailsHalfwayChangesNothingAndLetsRequestsOnAgain() {
        marks.mark("moveTest.kept", "x");
        Object stored = jdbc.queryForObject("SELECT updated_at FROM quring_deployment_setting WHERE setting_key = 'moveTest.kept'",
                LocalDateTime.class);
        fillOne("QuringTrigger");
        jdbc.execute("ALTER TABLE quring_trigger ADD CONSTRAINT ck_move_test CHECK (created_at < " + (isMssql() ? "" : "TIMESTAMP ")
                + "'2026-06-15 08:00:00')");
        try {
            assertThatThrownBy(() -> move(NOBODY, SEOUL).move(false, 60)).isInstanceOf(StoredTimeRefused.class);
        } finally {
            jdbc.execute("ALTER TABLE quring_trigger DROP CONSTRAINT ck_move_test");
        }

        assertThat(type.basis().mark()).isEqualTo("jvm:Asia/Seoul");
        assertThat(jdbc.queryForObject("SELECT setting_value FROM quring_deployment_setting WHERE setting_key = ?", String.class,
                StoredTimeMark.KEY)).isEqualTo("jvm:Asia/Seoul");
        assertThat(jdbc.queryForObject("SELECT updated_at FROM quring_deployment_setting WHERE setting_key = 'moveTest.kept'",
                LocalDateTime.class)).isEqualTo(stored);
    }

    @Test
    void whatIsWrittenWhileItMovesIsReadAsItWas() throws Exception {
        AtomicBoolean stop = new AtomicBoolean();
        List<String> keys = new ArrayList<>();
        CompletableFuture<Void> writer = CompletableFuture.runAsync(() -> {
            while (!stop.get()) {
                String key = "moveTest." + UUID.randomUUID();
                marks.mark(key, "x");
                keys.add(key);
            }
        });
        Thread.sleep(300);
        move(NOBODY, SEOUL).move(false, 60);
        Thread.sleep(300);
        stop.set(true);
        writer.join();

        List<LocalDateTime> written = keys.stream().map(key -> jdbc.queryForObject(
                "SELECT updated_at FROM quring_deployment_setting WHERE setting_key = ?",
                (row, n) -> wall(row.getTimestamp(1, utc())), key)).toList();
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        assertThat(written).hasSizeGreaterThan(2)
                .allSatisfy(t -> assertThat(Duration.between(t, now).abs()).isLessThan(Duration.ofMinutes(5)));
    }

    @Test
    void itRefusesBesideAnotherInstanceAndWhileSomeoneHoldsAConnection() throws Exception {
        String other = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO quring_instance (instance_id, boot_id, started_at, seen_at)"
                + " VALUES ('other', ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)", other);
        assertThatThrownBy(() -> move(90, SEOUL).preview(false)).isInstanceOf(StoredTimeRefused.class)
                .hasMessageContaining("other instance");
        assertThatThrownBy(() -> move(90, SEOUL).move(false, 60)).isInstanceOf(StoredTimeRefused.class)
                .hasMessageContaining("other instance");
        jdbc.update("DELETE FROM quring_instance WHERE boot_id = ?", other);

        try (Connection held = dataSource.getConnection()) {
            assertThat(held.isValid(1)).isTrue();
            assertThatThrownBy(() -> move(NOBODY, SEOUL).move(false, 60)).isInstanceOf(StoredTimeRefused.class)
                    .hasMessageContaining("come to rest");
        }
        assertThat(type.basis().mark()).isEqualTo("jvm:Asia/Seoul");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_instance", Long.class)).as("접속이 다시 열렸다").isNotNull();
    }

    /** 되돌리기까지 실패해도 옮기다 만 것이 남지 않는다 — 남으면 표시와 값이 어긋나 모든 시각이 틀어진다. */
    @Test
    void whatStopsHalfwayLeavesTheMarkAndTheTimes_evenWhenUndoingFails() throws Exception {
        fillOne("QuringTrigger");
        fillOne("QuringAccountUsage");
        Map<String, List<Object>> stored = text(true);
        for (Throwable failure : List.of(new SQLException("cut"), new StackOverflowError("cut"))) {
            for (boolean undoes : new boolean[] {true, false}) {
                AtomicBoolean reached = new AtomicBoolean();
                assertThatThrownBy(() -> move(failing(failure, undoes, reached), NOBODY, SEOUL).move(false, 60))
                        .isInstanceOf(failure instanceof Error ? StackOverflowError.class : StoredTimeRefused.class);

                String as = failure.getClass().getSimpleName() + (undoes ? "" : ", 되돌리기 실패");
                assertThat(reached).as(as).isTrue();
                assertThat(type.basis().mark()).as(as).isEqualTo("jvm:Asia/Seoul");
                assertThat(jdbc.queryForObject("SELECT setting_value FROM quring_deployment_setting WHERE setting_key = ?",
                        String.class, StoredTimeMark.KEY)).as(as).isEqualTo("jvm:Asia/Seoul");
                assertThat(text(true)).as(as).isEqualTo(stored);
            }
        }
        assertThat(move(NOBODY, SEOUL).move(false, 60).to()).as("다시 옮길 수 있다").isEqualTo("utc");
    }

    // 표시와 앞의 표들을 옮긴 뒤 quring_trigger 의 UPDATE 에서 실패하는 접속.
    private DataSource failing(Throwable failure, boolean undoes, AtomicBoolean reached) throws SQLException {
        HikariDataSource real = dataSource.unwrap(HikariDataSource.class);
        HikariDataSource pool = mock(HikariDataSource.class, delegatesTo(real));
        Connection conn = real.getConnection();
        doReturn(true).when(pool).isAllowPoolSuspension();
        doAnswer(inv -> {
            real.evictConnection(conn);
            return null;
        }).when(pool).evictConnection(any());
        doReturn(Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] {Connection.class}, (self, method, args) -> {
            if (method.getName().equals("prepareStatement")
                    && ((String) args[0]).toLowerCase(Locale.ROOT).matches("(?s)update\\s.*quring_trigger\\b.*")) {
                reached.set(true);
                throw failure;
            }
            if (method.getName().equals("rollback") && reached.get() && !undoes) {
                throw new SQLException("no undo");
            }
            try {
                return method.invoke(conn, args);
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
        })).when(pool).getConnection();
        DataSource source = mock(DataSource.class);
        when(source.unwrap(HikariDataSource.class)).thenReturn(pool);
        return source;
    }

    /** 막는 동안 heartbeat 가 멈춘다 — 늦은 채로 열면 스윕이 이 프로세스를 죽은 것으로 보고 도는 턴을 한 번 더 연다. */
    @Test
    void thisInstanceIsAliveWhenRequestsGoOn_movedOrPutBack() throws Exception {
        for (boolean moves : new boolean[] {false, true}) {
            jdbc.update("DELETE FROM quring_instance WHERE boot_id = ?", self.bootId());
            jdbc.update("INSERT INTO quring_instance (instance_id, boot_id, started_at, seen_at) VALUES (?, ?, ?, ?)",
                    self.instanceId(), self.bootId(), TIME, TIME);
            String other = UUID.randomUUID().toString();
            if (!moves) {
                jdbc.update("INSERT INTO quring_instance (instance_id, boot_id, started_at, seen_at)"
                        + " VALUES ('other', ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)", other);
                assertThatThrownBy(() -> move(90, SEOUL).move(false, 60)).isInstanceOf(StoredTimeRefused.class);
                jdbc.update("DELETE FROM quring_instance WHERE boot_id = ?", other);
            } else {
                move(NOBODY, SEOUL).move(false, 60);
            }
            assertThat(jdbc.queryForObject("SELECT seen_at FROM quring_instance WHERE boot_id = ?", LocalDateTime.class,
                    self.bootId())).as(moves ? "옮긴 뒤" : "되돌린 뒤").isAfter(TIME.plusDays(1));
        }
    }

    @Test
    void aZoneNothingShowsOrStoredLoginsContradictIsNotMoved() {
        jdbc.update("DELETE FROM quvi_login_session");
        assertThatThrownBy(() -> move(NOBODY, null).preview(false)).isInstanceOf(StoredTimeRefused.class)
                .hasMessageContaining("QUVI_AGENT_STORED_TIME_FORMER_ZONE");

        LocalDateTime recent = LocalDateTime.now(ZoneOffset.UTC).withNano(0).minusHours(1);
        login("late", recent, 9);
        assertThatThrownBy(() -> move(NOBODY, null).preview(false)).as("표시 뒤의 로그인은 증거가 아니다")
                .isInstanceOf(StoredTimeRefused.class).hasMessageContaining("No stored login");

        login("ada", recent.minusDays(3), 9);
        assertThat(move(NOBODY, null).preview(false).to()).isEqualTo("utc");

        login("ben", recent.minusDays(9), 0);
        assertThatThrownBy(() -> move(NOBODY, null).preview(false)).isInstanceOf(StoredTimeRefused.class)
                .hasMessageContaining("point to UTC");
        assertThat(move(NOBODY, SEOUL).preview(false).to()).as("운영자가 준 것이 먼저다").isEqualTo("utc");
    }

    private StoredTimeMove move(long staleSeconds, ZoneId former) {
        return move(dataSource, staleSeconds, former);
    }

    private StoredTimeMove move(DataSource source, long staleSeconds, ZoneId former) {
        return new StoredTimeMove(entities.unwrap(SessionFactoryImplementor.class), source, type, self, staleSeconds, former);
    }

    // 한 로그인이 남기는 두 줄 — 로그인 세션은 quvi-data 의 벽시계, 감사 줄은 그때의 JVM 시간대만큼 이르다.
    private void login(String who, LocalDateTime utc, int jvmHours) {
        String user = who + UUID.randomUUID();
        jdbc.update("INSERT INTO quvi_login_session (login_session_id, user_id, opened_at, touched_at, idle_seconds)"
                + " VALUES (?, ?, ?, ?, 60)", UUID.randomUUID().toString(), user, utc.plusHours(9), utc.plusHours(9));
        jdbc.update("INSERT INTO quring_audit_log (audit_log_id, logged_at, actor, verb, allowed) VALUES (?, ?, ?, 'LOGIN', 1)",
                UUID.randomUUID().toString(), utc.minusHours(jvmHours), user);
    }

    private boolean isMssql() {
        return entities.unwrap(SessionFactoryImplementor.class).getJdbcServices().getDialect().getClass().getSimpleName()
                .startsWith("SQLServer");
    }

    private List<Class<?>> withTimes() {
        List<Class<?>> out = new ArrayList<>();
        entities.getMetamodel().getEntities().forEach(e -> {
            if (!times(e.getJavaType(), f -> true).isEmpty()) {
                out.add(e.getJavaType());
            }
        });
        return out;
    }

    private static List<Field> fields(Class<?> type) {
        List<Field> out = new ArrayList<>();
        for (Class<?> c = type; c != Object.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (!Modifier.isStatic(f.getModifiers()) && !f.isAnnotationPresent(Transient.class)) {
                    f.setAccessible(true);
                    out.add(f);
                }
            }
        }
        return out;
    }

    private static List<Field> times(Class<?> type, Predicate<Field> which) {
        return fields(type).stream().filter(f -> f.getType() == LocalDateTime.class).filter(which).toList();
    }

    private void fillOne(String entity) {
        entities.getMetamodel().getEntities().stream().filter(e -> e.getName().equals(entity)).findFirst()
                .ifPresent(e -> fill(e.getJavaType()));
    }

    private void fill(Class<?> type) {
        boolean keyed = times(type, f -> f.isAnnotationPresent(Id.class)).size() > 0;
        try (StatelessSession session = entities.unwrap(SessionFactoryImplementor.class).openStatelessSession()) {
            session.beginTransaction();
            if (type.getSimpleName().equals("DeploymentSetting")) {
                session.createMutationQuery("DELETE FROM DeploymentSetting s WHERE s.settingKey = 'x'").executeUpdate();
            } else {
                session.createMutationQuery("DELETE FROM " + type.getSimpleName()).executeUpdate();
            }
            for (int i = 0; i < (keyed ? KEYED_ROWS : 1); i++) {
                LocalDateTime at = TIME.plusHours(i);
                session.insert(row(type, at));
                for (Field f : times(type, f -> f.isAnnotationPresent(Column.class) && !f.getAnnotation(Column.class).insertable())) {
                    session.createMutationQuery("UPDATE " + type.getSimpleName() + " SET " + f.getName() + " = :at")
                            .setParameter("at", at).executeUpdate();
                }
            }
            session.getTransaction().commit();
        }
    }

    private static Object row(Class<?> type, LocalDateTime at) {
        try {
            Constructor<?> constructor = type.getDeclaredConstructor();
            constructor.setAccessible(true);
            Object row = constructor.newInstance();
            for (Field f : fields(type)) {
                Object value = value(f, at);
                if (value != null) {
                    f.set(row, value);
                }
            }
            return row;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(type.getName(), e);
        }
    }

    private static Object value(Field f, LocalDateTime at) {
        Class<?> t = f.getType();
        if (f.isAnnotationPresent(GeneratedValue.class)) {
            return null;
        }
        if (t == String.class) {
            StoredCodes codes = f.getAnnotation(StoredCodes.class);
            return codes == null || codes.value().length == 0 ? "x" : codes.value()[0];
        }
        if (t == LocalDateTime.class) {
            return at;
        }
        if (t == Long.class || t == long.class) {
            return 7L;
        }
        if (t == Integer.class || t == int.class) {
            return 7;
        }
        if (t == Boolean.class || t == boolean.class) {
            return true;
        }
        if (t == Double.class || t == double.class) {
            return 1.0;
        }
        if (t == byte[].class) {
            return new byte[] {1};
        }
        return t.isEnum() ? t.getEnumConstants()[0] : null;
    }

    // 앱이 읽는 시각 — 엔티티.칸마다 정렬한 값. 같은 DB 를 쓰는 다른 시험 context 의 heartbeat 가 자기 인스턴스 행을 언제든 적으므로,
    // 인스턴스는 fill 이 넣은 행만 본다.
    private Map<String, List<Object>> read() {
        Map<String, List<Object>> out = new TreeMap<>();
        try (StatelessSession session = entities.unwrap(SessionFactoryImplementor.class).openStatelessSession()) {
            for (Class<?> type : withTimes()) {
                for (Field f : times(type, any -> true)) {
                    if (f.getDeclaringClass().getSimpleName().equals("DeploymentSetting")) {
                        continue;
                    }
                    out.put(type.getSimpleName() + "." + f.getName(), session.createSelectionQuery("SELECT e." + f.getName()
                            + " FROM " + type.getSimpleName() + " e"
                            + (type.getSimpleName().equals("QuringInstance") ? " WHERE e.bootId = 'x'" : "")
                            + " ORDER BY e." + f.getName(), Object.class).getResultList());
                }
            }
        }
        return out;
    }

    // DB 에 적힌 글자 — 표.칸마다 정렬한 값.
    private Map<String, List<Object>> text(boolean moving) {
        Map<String, List<Object>> out = new TreeMap<>();
        for (Class<?> type : withTimes()) {
            String table = type.getAnnotation(Table.class).name();
            for (Field f : times(type, f -> StoredTimeMove.followsTheMark(f) == moving)) {
                String column = f.getAnnotation(Column.class).name();
                if (table.equals("quring_deployment_setting")) {
                    continue;
                }
                out.put(table + "." + column, new ArrayList<>(jdbc.query("SELECT " + column + " FROM " + table
                                + (type.getSimpleName().equals("QuringInstance") ? " WHERE boot_id = 'x'" : "") + " ORDER BY " + column,
                        (row, n) -> wall(row.getTimestamp(1, utc())))));
            }
        }
        return out;
    }

    private static LocalDateTime wall(Timestamp stored) {
        return stored == null ? null : LocalDateTime.ofInstant(stored.toInstant(), ZoneOffset.UTC);
    }

    private static Calendar utc() {
        return Calendar.getInstance(TimeZone.getTimeZone("UTC"));
    }
}
