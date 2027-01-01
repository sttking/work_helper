package com.daquv.quviagent.storedtime;

import java.lang.reflect.Field;
import java.lang.reflect.Member;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.zone.ZoneRules;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

import javax.sql.DataSource;

import com.daquv.quviagent.coordination.AgentInstance;
import com.daquv.quviagent.support.QuviDataWallClock;

import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;
import jakarta.persistence.Convert;
import jakarta.persistence.metamodel.Attribute;
import jakarta.persistence.metamodel.EntityType;
import jakarta.persistence.metamodel.SingularAttribute;
import lombok.extern.slf4j.Slf4j;
import org.hibernate.StatelessSession;
import org.hibernate.annotations.JavaType;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.query.MutationQuery;

/**
 * 저장된 시각을 옛 기준에서 UTC 로(또는 거꾸로) 옮긴다. 살아 있는 인스턴스가 자기뿐일 때, 이 프로세스의 DB 접속을 잠깐 막고 모든 값과 표시를 한
 * 트랜잭션에서 바꾼다 — 그동안 요청과 도는 턴은 DB 앞에서 기다린다.
 *
 * <p>계약: 트랜잭션 밖에서 부른다. 부르는 스레드가 DB 접속을 쥐고 있으면 그것이 돌아오기를 기다리다 거절한다. 거절하면 아무것도 바뀌지 않았다.
 */
@Slf4j
public class StoredTimeMove {

    public static final int DEFAULT_LIMIT_SECONDS = 60;
    public static final int MAX_LIMIT_SECONDS = 600;

    private static final Duration DRAIN = Duration.ofSeconds(10);
    private static final Duration SETTLE = Duration.ofSeconds(30);
    // 시각이 기본키에 든 표는 곧바로 옮기면 다른 줄의 옛 값과 겹친다 — 값의 폭보다 멀리 비켰다가 온다. MySQL TIMESTAMP 는 2038년까지다.
    private static final long ASIDE_SECONDS = Duration.ofDays(5 * 366).toSeconds();
    // 표시 앞의 로그인만 옛 버전의 증거다. 표시의 때는 DB 접속의 시간대로 적혀, 그것이 바뀌었을 때의 가장 큰 차만큼 물러서 본다.
    private static final Duration MARK_DOUBT = Duration.ofHours(26);

    private final SessionFactoryImplementor sessions;
    private final DataSource dataSource;
    private final StoredTimeJavaType type;
    private final AgentInstance self;
    private final long staleSeconds;
    private final ZoneId former;

    /**
     * @param basis     지금의 표시
     * @param movedFrom 옮기기 전의 표시. 옮긴 적이 없으면 null
     */
    public record State(String basis, String movedFrom) {
    }

    public record Preview(String from, String to, int tables, int columns, long rows) {
    }

    public record Moved(String from, String to, int tables, long rows, long blockedMillis) {
    }

    private record Times(String entity, List<String> moved, List<String> kept, boolean inKey) {
    }

    /** 한 표의 앞뒤를 견줄 것 — 줄 수와, 칸마다 값의 수·최소·최대. */
    private record Tally(long rows, List<Object> moved, List<Object> kept) {
    }

    StoredTimeMove(SessionFactoryImplementor sessions, DataSource dataSource, StoredTimeJavaType type, AgentInstance self,
                   long staleSeconds, ZoneId former) {
        this.sessions = sessions;
        this.dataSource = dataSource;
        this.type = type;
        this.self = self;
        this.staleSeconds = staleSeconds;
        this.former = former;
    }

    public State state() {
        try (Connection conn = dataSource.getConnection(); StatelessSession session = on(conn)) {
            return new State(type.basis().mark(), setting(session, StoredTimeMark.MOVED_FROM));
        } catch (SQLException e) {
            throw new IllegalStateException("Could not read how stored times are written", e);
        }
    }

    /** 쓰지 않고 볼 수 있는 것을 모두 본다. 옮길 수 없으면 거절한다. */
    public Preview preview(boolean back) {
        try (Connection conn = dataSource.getConnection(); StatelessSession session = on(conn)) {
            StoredTimeBasis to = target(session, back);
            if (!back) {
                requireKnownZone(conn, session);
            }
            requireAlone(session);
            List<Times> times = times();
            long rows = 0;
            for (Times t : times) {
                rows += session.createSelectionQuery("SELECT count(*) FROM " + t.entity(), Long.class).getSingleResult();
            }
            return new Preview(type.basis().mark(), to.mark(), times.size(), columns(times), rows);
        } catch (SQLException e) {
            throw new IllegalStateException("Could not look at the stored times", e);
        }
    }

    /**
     * @param limitSeconds 막아 둘 가장 긴 시간 — 넘기면 무르고 거절한다. 무르는 시간은 들지 않는다
     */
    public synchronized Moved move(boolean back, int limitSeconds) {
        HikariDataSource pool = pool();
        try (Connection conn = pool.getConnection()) {
            StoredTimeBasis from = type.basis();
            StoredTimeBasis to;
            try (StatelessSession session = on(conn)) {
                to = target(session, back);
                if (!back) {
                    requireKnownZone(conn, session);
                }
            }
            Instant start = Instant.now();
            pool.getHikariPoolMXBean().suspendPool();
            try {
                awaitOthers(pool.getHikariPoolMXBean());
                long rows = moveAll(pool, conn, from, to, start.plusSeconds(limitSeconds));
                Moved moved = new Moved(from.mark(), to.mark(), times().size(), rows, Duration.between(start, Instant.now()).toMillis());
                log.info("[StoredTime] moved: {}", moved);
                return moved;
            } finally {
                stayAlive(pool, conn);
                pool.getHikariPoolMXBean().resumePool();
            }
        } catch (SQLException e) {
            throw new StoredTimeRefused("The database refused: " + e.getMessage(), e);
        }
    }

    // 막는 동안 heartbeat 도 멈췄다. 접속을 열기 전에 적지 않으면, 먼저 깨어난 스윕이 이 프로세스를 죽은 것으로 보고 도는 턴을 다시 연다.
    private void stayAlive(HikariDataSource pool, Connection held) {
        try {
            // 끝나지 않은 트랜잭션이 남은 채로 자동 커밋을 켜면 옮기다 만 것이 커밋된다.
            if (!held.getAutoCommit()) {
                held.rollback();
                held.setAutoCommit(true);
            }
            StoredTimeMark.refresh(held, self, null);
        } catch (SQLException | RuntimeException broken) {
            log.warn("[StoredTime] the held connection is no longer usable, using a fresh one: {}", broken.toString());
            discard(pool, held);
            try (Connection fresh = fresh(pool)) {
                StoredTimeMark.refresh(fresh, self, null);
            } catch (SQLException e) {
                log.error("[StoredTime] could not record this instance as alive before letting requests on: {}", e.toString());
            }
        }
    }

    // close 가 아니라 abort 다 — Oracle 은 끝나지 않은 트랜잭션을 close 에서 커밋한다. 끊긴 접속의 것은 DB 가 되돌린다.
    private static void discard(HikariDataSource pool, Connection held) {
        try {
            held.abort(Runnable::run);
        } catch (SQLException | RuntimeException e) {
            log.warn("[StoredTime] could not cut the held connection: {}", e.toString());
        }
        pool.evictConnection(held);
    }

    private static Connection fresh(HikariDataSource pool) throws SQLException {
        return DriverManager.getConnection(pool.getJdbcUrl(), pool.getUsername(), pool.getPassword());
    }

    private long moveAll(HikariDataSource pool, Connection conn, StoredTimeBasis from, StoredTimeBasis to, Instant deadline) {
        long shift = shift(from, to);
        long rows = 0;
        try (StatelessSession session = on(conn)) {
            session.beginTransaction();
            boolean committing = false;
            try {
                if (mark(session, StoredTimeMark.KEY, from.mark(), to.mark()) != 1) {
                    throw new StoredTimeRefused("The mark of how stored times are written is no longer '" + from.mark()
                            + "'. Nothing was changed; restart this server.");
                }
                requireAlone(session);
                for (Times t : times()) {
                    rows += moveOne(session, t, shift, deadline);
                }
                remember(session, from, to);
                committing = true;
                session.getTransaction().commit();
                type.switchTo(to);
                return rows;
            } catch (RuntimeException | Error e) {
                if (committing) {
                    discard(pool, conn);
                    if (settled(pool).equals(to)) {
                        type.switchTo(to);
                        return rows;
                    }
                } else {
                    rollback(session);
                }
                log.warn("[StoredTime] not moved: {}", e.toString());
                if (e instanceof Error error) {
                    throw error;
                }
                throw e instanceof StoredTimeRefused r ? r : new StoredTimeRefused("Stored times were not moved, and everything is as"
                        + " before: " + e.getMessage() + ". When it ran out of time, give a longer limit.", e);
            }
        }
    }

    private long moveOne(StatelessSession session, Times t, long shift, Instant deadline) {
        Tally before = tally(session, t, deadline);
        if (before.rows() == 0) {
            return 0;
        }
        if (t.inKey()) {
            add(session, t, ASIDE_SECONDS, before.rows(), deadline);
            add(session, t, shift - ASIDE_SECONDS, before.rows(), deadline);
        } else {
            add(session, t, shift, before.rows(), deadline);
        }
        Tally after = tally(session, t, deadline);
        List<Object> expected = before.moved().stream()
                .map(v -> v instanceof LocalDateTime time ? (Object) time.plusSeconds(shift) : v).toList();
        if (!expected.equals(after.moved()) || !before.kept().equals(after.kept())) {
            throw new StoredTimeRefused("The stored times of " + t.entity() + " did not come out as they should. Everything was put back"
                    + " as it was; tell the people who make this product.");
        }
        return before.rows();
    }

    private static void add(StatelessSession session, Times t, long seconds, long rows, Instant deadline) {
        MutationQuery update = session.createMutationQuery("UPDATE " + t.entity() + " e SET " + t.moved().stream()
                .map(c -> "e." + c + " = e." + c + " + (:seconds) second").collect(Collectors.joining(", ")));
        int touched = update.setParameter("seconds", seconds).setTimeout(left(deadline)).executeUpdate();
        if (touched != rows) {
            throw new StoredTimeRefused(t.entity() + " changed while its times were moved (" + rows + " rows, " + touched + " moved)."
                    + " Everything was put back as it was; something else writes to this database.");
        }
    }

    private static Tally tally(StatelessSession session, Times t, Instant deadline) {
        List<String> columns = new ArrayList<>(t.moved());
        columns.addAll(t.kept());
        Object[] row = session.createSelectionQuery("SELECT count(*), " + columns.stream()
                        .map(c -> "count(e." + c + "), min(e." + c + "), max(e." + c + ")").collect(Collectors.joining(", "))
                        + " FROM " + t.entity() + " e", Object[].class)
                .setTimeout(left(deadline)).getSingleResult();
        List<Object> values = Arrays.asList(row).subList(1, row.length);
        int split = t.moved().size() * 3;
        return new Tally((Long) row[0], values.subList(0, split), values.subList(split, values.size()));
    }

    private static int left(Instant deadline) {
        long seconds = Duration.between(Instant.now(), deadline).toSeconds();
        if (seconds < 1) {
            throw new StoredTimeRefused("Moving the stored times took longer than the limit. Everything was put back as it was; give a"
                    + " longer limit, at an hour when people can wait that long.");
        }
        return (int) seconds;
    }

    private StoredTimeBasis target(StatelessSession session, boolean back) {
        StoredTimeBasis now = type.basis();
        StoredTimeBasis to;
        if (back) {
            String movedFrom = setting(session, StoredTimeMark.MOVED_FROM);
            if (movedFrom == null || !now.equals(StoredTimeBasis.UTC)) {
                throw new StoredTimeRefused("Stored times were not moved in this database, so there is nothing to move back.");
            }
            to = StoredTimeBasis.parse(movedFrom);
        } else {
            if (now.equals(StoredTimeBasis.UTC)) {
                throw new StoredTimeRefused("Stored times are already in UTC.");
            }
            to = StoredTimeBasis.UTC;
        }
        shift(now, to);
        // MySQL·MariaDB 의 TIMESTAMP 셈은 접속의 시간대, 곧 이 JVM 의 것을 탄다.
        requireNoSummerTime(ZoneId.systemDefault());
        return to;
    }

    private static long shift(StoredTimeBasis from, StoredTimeBasis to) {
        return offset(from.zone()) - offset(to.zone());
    }

    private static long offset(ZoneId zone) {
        requireNoSummerTime(zone);
        return zone.getRules().getOffset(Instant.now()).getTotalSeconds();
    }

    // quring 이 처음 나오기 전의 시각은 저장돼 있지 않다 — 그 뒤로 UTC 차가 바뀌지 않는 시간대면 한 값이 한 시각만 뜻한다.
    private static void requireNoSummerTime(ZoneId zone) {
        ZoneRules rules = zone.getRules();
        if (rules.nextTransition(Instant.parse("2020-01-01T00:00:00Z")) != null) {
            throw new StoredTimeRefused("The time zone " + zone + " changes its offset within the year, so one stored time can mean two"
                    + " moments. Stored times cannot be moved here; the server keeps reading them as it does now.");
        }
    }

    private void requireKnownZone(Connection conn, StatelessSession session) throws SQLException {
        ZoneId zone = type.basis().zone();
        if (zone.equals(former)) {
            return;
        }
        Number age = session.createSelectionQuery("SELECT timestampdiff(second, s.updatedAt, current_timestamp) FROM DeploymentSetting s"
                + " WHERE s.settingKey = :key", Number.class).setParameter("key", StoredTimeMark.KEY).getSingleResult();
        FormerZoneEvidence.Verdict verdict = FormerZoneEvidence.verdict(conn, zone,
                LocalDateTime.now(QuviDataWallClock.QUVI_DATA_ZONE).minusSeconds(age.longValue()).minus(MARK_DOUBT));
        String name = " Find out which time zone the server ran in, name it with QUVI_AGENT_STORED_TIME_FORMER_ZONE and restart.";
        if (verdict.other() != null) {
            throw new StoredTimeRefused("Stored times are marked as written in " + zone + ", but some stored logins point to UTC"
                    + verdict.other() + "." + name);
        }
        if (verdict.agreeing() == 0) {
            throw new StoredTimeRefused("No stored login shows that this server really ran in " + zone + " before." + name);
        }
    }

    private void requireAlone(StatelessSession session) {
        long others = session.createSelectionQuery("SELECT count(*) FROM QuringInstance i WHERE i.bootId <> :boot"
                        + " AND i.seenAt >= current_timestamp - (:stale) second", Long.class)
                .setParameter("boot", self.bootId()).setParameter("stale", staleSeconds).getSingleResult();
        if (others > 0) {
            throw new StoredTimeRefused(others + " other instance(s) of this server run on this database or ended less than "
                    + staleSeconds + " seconds ago. Wait until this is the only one, then try again.");
        }
    }

    private static void awaitOthers(HikariPoolMXBean pool) {
        Instant until = Instant.now().plus(DRAIN);
        while (pool.getActiveConnections() > 1) {
            if (Instant.now().isAfter(until)) {
                throw new StoredTimeRefused("Work in the database did not come to rest within " + DRAIN.toSeconds()
                        + " seconds. Nothing was changed; try again.");
            }
            try {
                Thread.sleep(20);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new StoredTimeRefused("Interrupted before anything was changed.");
            }
        }
    }

    // 커밋의 답을 받지 못했다 — 옮겨졌는지 모르는 채로 접속을 열면 시각이 섞인다. 새 접속으로 표시를 읽고, 못 읽으면 프로세스를 끝낸다.
    private static StoredTimeBasis settled(HikariDataSource pool) {
        Instant until = Instant.now().plus(SETTLE);
        while (Instant.now().isBefore(until)) {
            try (Connection fresh = fresh(pool)) {
                return StoredTimeBasis.parse(StoredTimeMark.settled(fresh, (int) SETTLE.toSeconds()));
            } catch (SQLException e) {
                log.warn("[StoredTime] could not read the mark after a commit without an answer: {}", e.toString());
                try {
                    Thread.sleep(1000);
                } catch (InterruptedException interrupted) {
                    break;
                }
            }
        }
        log.error("[StoredTime] it is not known whether the stored times were moved; stopping so that the next start reads the mark");
        Runtime.getRuntime().halt(1);
        throw new IllegalStateException("halted");
    }

    private static void rollback(StatelessSession session) {
        try {
            session.getTransaction().rollback();
        } catch (RuntimeException e) {
            log.warn("[StoredTime] rollback failed; the connection is cut before requests go on: {}", e.toString());
        }
    }

    // 표시 자신의 updated_at 은 DB 시계다 — 함께 옮겨진 것을 되적는다.
    private static void remember(StatelessSession session, StoredTimeBasis from, StoredTimeBasis to) {
        session.createMutationQuery("DELETE FROM DeploymentSetting s WHERE s.settingKey = :key")
                .setParameter("key", StoredTimeMark.MOVED_FROM).executeUpdate();
        if (to.equals(StoredTimeBasis.UTC)) {
            session.createMutationQuery("INSERT INTO DeploymentSetting (settingKey, settingValue, updatedBy, updatedAt)"
                            + " VALUES (:key, :value, 'system', current_timestamp)")
                    .setParameter("key", StoredTimeMark.MOVED_FROM).setParameter("value", from.mark()).executeUpdate();
        }
        mark(session, StoredTimeMark.KEY, to.mark(), to.mark());
    }

    private static int mark(StatelessSession session, String key, String from, String to) {
        return session.createMutationQuery("UPDATE DeploymentSetting s SET s.settingValue = :to, s.updatedAt = current_timestamp"
                        + " WHERE s.settingKey = :key AND s.settingValue = :from")
                .setParameter("to", to).setParameter("key", key).setParameter("from", from).executeUpdate();
    }

    private static String setting(StatelessSession session, String key) {
        return session.createSelectionQuery("SELECT s.settingValue FROM DeploymentSetting s WHERE s.settingKey = :key", String.class)
                .setParameter("key", key).getSingleResultOrNull();
    }

    private StatelessSession on(Connection conn) {
        return sessions.withStatelessOptions().connection(conn).openStatelessSession();
    }

    private HikariDataSource pool() {
        try {
            HikariDataSource pool = dataSource.unwrap(HikariDataSource.class);
            if (!pool.isAllowPoolSuspension()) {
                throw new StoredTimeRefused("spring.datasource.hikari.allow-pool-suspension is off, so requests cannot be held.");
            }
            return pool;
        } catch (SQLException e) {
            throw new StoredTimeRefused("The connection pool is not one that can hold requests.", e);
        }
    }

    private static int columns(List<Times> times) {
        return times.stream().mapToInt(t -> t.moved().size()).sum();
    }

    /** 표시를 따르는 칸이 있는 표마다 한 줄 — 엔티티에서 읽으므로 새 칸도 저절로 든다. */
    private List<Times> times() {
        List<Times> out = new ArrayList<>();
        for (EntityType<?> entity : sessions.getMetamodel().getEntities()) {
            List<String> moved = new ArrayList<>();
            List<String> kept = new ArrayList<>();
            boolean inKey = false;
            for (Attribute<?, ?> a : entity.getAttributes()) {
                if (a.getJavaType() != LocalDateTime.class) {
                    continue;
                }
                if (followsTheMark(a.getJavaMember())) {
                    moved.add(a.getName());
                    inKey |= a instanceof SingularAttribute<?, ?> s && s.isId();
                } else {
                    kept.add(a.getName());
                }
            }
            if (!moved.isEmpty()) {
                out.add(new Times(entity.getName(), moved, kept, inKey));
            }
        }
        out.sort(Comparator.comparing(Times::entity));
        return out;
    }

    static boolean followsTheMark(Member member) {
        Field field = (Field) Objects.requireNonNull(member);
        return field.getAnnotation(Convert.class) == null && field.getAnnotation(JavaType.class) == null;
    }
}
