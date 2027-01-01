package com.daquv.quviagent.storedtime;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

import javax.sql.DataSource;

import com.daquv.quviagent.coordination.AgentInstance;
import com.daquv.quviagent.coordination.InstanceEntry;

import lombok.extern.slf4j.Slf4j;

/**
 * 저장된 시각의 기준을 적은 표시 — {@code quring_deployment_setting} 의 줄 하나다. 표시가 없으면 이 기동이 한 번 정해 적는다: quring 이
 * 돈 적 없는 DB 는 {@code utc}, 표시를 모르는 버전이 쓰던 DB 는 그 버전이 쓰던 JVM 시간대다.
 *
 * <p>계약: 스키마 변경이 끝난 뒤, 첫 엔티티를 읽거나 쓰기 전에 한 번 부른다. 여러 인스턴스가 함께 처음 떠도 기본키가 하나만 남기고, 진
 * 쪽은 이긴 쪽의 표시를 읽는다.
 */
@Slf4j
class StoredTimeMark {

    static final String KEY = "storedTime.basis";
    /** 옮기기 전의 표시 — 있으면 그 기준으로 되돌릴 수 있다. */
    static final String MOVED_FROM = "storedTime.movedFrom";

    // 표시를 모르던 버전도 첫 기동에 배포 비밀을 만들고, 그 뒤로 대화와 감사 줄을 쓴다 — 하나라도 있으면 새 설치가 아니다.
    private static final List<String> USED = List.of("quring_deployment_secret", "quring_audit_log", "quring_session",
            "quring_deployment_setting");

    private final DataSource dataSource;
    private final ZoneId jvm;
    private final ZoneId former;
    private final AgentInstance self;

    /**
     * @param former 운영자가 준, 표시를 모르던 버전이 돌던 시간대. 없으면 null
     */
    StoredTimeMark(DataSource dataSource, ZoneId jvm, ZoneId former, AgentInstance self) {
        this.dataSource = dataSource;
        this.jvm = jvm;
        this.former = former;
        this.self = self;
    }

    StoredTimeBasis read() {
        try (Connection conn = dataSource.getConnection()) {
            String mark = stored(conn);
            if (mark == null) {
                first(conn);
            }
            mark = readAndJoin(conn);
            StoredTimeBasis basis = StoredTimeBasis.parse(mark);
            if (former != null && !basis.equals(StoredTimeBasis.UTC) && !basis.zone().equals(former)) {
                throw new IllegalStateException("quvi.agent.stored-time.former-zone is " + former + ", but this database is marked '"
                        + mark + "'. One of the two is wrong; stored times would be read shifted. Find out which time zone the"
                        + " server ran in, then correct the setting.");
            }
            log.info("[StoredTime] stored times are read and written as '{}' (JVM time zone {})", mark, jvm);
            return basis;
        } catch (SQLException e) {
            throw new IllegalStateException("Could not read how stored times are written", e);
        }
    }

    // 표시를 읽는 것과 살아 있다고 적는 것이 한 트랜잭션이다. 옮기기는 같은 줄을 쥐고 살아 있는 인스턴스를 세므로, 옛 표시를 읽은 인스턴스는
    // 반드시 세어지고 그 뒤에 뜨는 인스턴스는 옮기기가 끝날 때까지 여기서 기다린다.
    private String readAndJoin(Connection conn) throws SQLException {
        return underTheMark(conn, mark -> {
            if (refresh(conn, self, null) == 0) {
                add(conn, null);
            }
            return mark;
        });
    }

    /**
     * 한도를 넘겨 세어지지 않던 이 프로세스를 다시 산 것으로 적는다 — 표시가 그대로일 때만.
     *
     * @param known 이 프로세스가 쓰는 기준. 옮기는 동안 기다린 뒤에 읽게 그때그때 준다
     */
    InstanceEntry.Answer enter(Supplier<StoredTimeBasis> known, String address) {
        try (Connection conn = dataSource.getConnection()) {
            return underTheMark(conn, mark -> {
                // 표시가 없으면 옮긴 적도 없다 — 옮기기는 있는 표시만 바꾼다.
                if (mark != null && !known.get().mark().equals(mark)) {
                    return InstanceEntry.Answer.REFUSED;
                }
                if (refresh(conn, self, address) > 0) {
                    return InstanceEntry.Answer.REFRESHED;
                }
                add(conn, address);
                return InstanceEntry.Answer.ADDED;
            });
        } catch (SQLException e) {
            throw new IllegalStateException("Could not record this instance as alive", e);
        }
    }

    private interface Work<T> {
        T with(String mark) throws SQLException;
    }

    /** 표시를 쥔 트랜잭션이 끝나기를 기다린 뒤의 표시 — 그냥 읽으면 아직 도는 커밋의 앞을 볼 수 있다. */
    static String settled(Connection conn, int waitSeconds) throws SQLException {
        return underTheMark(conn, waitSeconds, mark -> mark);
    }

    private static <T> T underTheMark(Connection conn, Work<T> work) throws SQLException {
        return underTheMark(conn, 0, work);
    }

    private static <T> T underTheMark(Connection conn, int waitSeconds, Work<T> work) throws SQLException {
        boolean autoCommit = conn.getAutoCommit();
        conn.setAutoCommit(false);
        try {
            try (PreparedStatement lock = conn.prepareStatement(
                    "UPDATE quring_deployment_setting SET setting_value = setting_value WHERE setting_key = ?")) {
                lock.setQueryTimeout(waitSeconds);
                lock.setString(1, KEY);
                lock.executeUpdate();
            }
            T out = work.with(stored(conn));
            conn.commit();
            return out;
        } catch (SQLException | RuntimeException | Error e) {
            conn.rollback();
            throw e;
        } finally {
            conn.setAutoCommit(autoCommit);
        }
    }

    /** @return 0 이면 행이 없다 */
    static int refresh(Connection conn, AgentInstance self, String address) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("UPDATE quring_instance SET seen_at = CURRENT_TIMESTAMP"
                + (address == null ? "" : ", address = ?") + " WHERE instance_id = ? AND boot_id = ?")) {
            int i = 1;
            if (address != null) {
                ps.setString(i++, address);
            }
            ps.setString(i++, self.instanceId());
            ps.setString(i, self.bootId());
            return ps.executeUpdate();
        }
    }

    private void add(Connection conn, String address) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("INSERT INTO quring_instance (instance_id, boot_id, started_at, seen_at,"
                + " address) VALUES (?, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, ?)")) {
            ps.setString(1, self.instanceId());
            ps.setString(2, self.bootId());
            ps.setString(3, address);
            ps.executeUpdate();
        }
    }

    private void first(Connection conn) throws SQLException {
        StoredTimeBasis basis = used(conn) ? StoredTimeBasis.writtenBy(formerZone(conn)) : StoredTimeBasis.UTC;
        String mark = basis.mark();
        // updated_at 은 이 표시 자신의 기준을 타지 않게 DB 시계로 적는다.
        try (PreparedStatement ps = conn.prepareStatement("INSERT INTO quring_deployment_setting"
                + " (setting_key, setting_value, updated_by, updated_at) VALUES (?, ?, 'system', CURRENT_TIMESTAMP)")) {
            ps.setString(1, KEY);
            ps.setString(2, mark);
            ps.executeUpdate();
            if (!conn.getAutoCommit()) {
                conn.commit();
            }
        } catch (SQLException raced) {
            if (!conn.getAutoCommit()) {
                conn.rollback();
            }
            if (stored(conn) == null) {
                throw raced;
            }
        }
    }

    // 운영자가 준 것이 먼저다 — 없으면 지금 JVM 의 시간대로 보되, DB 에 남은 로그인이 다른 시간대를 가리키면 추측하지 않고 멈춘다.
    private ZoneId formerZone(Connection conn) throws SQLException {
        if (former != null) {
            return former;
        }
        Optional<ZoneOffset> other = FormerZoneEvidence.against(conn, jvm);
        if (other.isPresent()) {
            throw new IllegalStateException("This server now runs in the time zone " + jvm + ", but the logins stored in this database"
                    + " were written by one that ran at UTC" + other.get() + ". Stored times would be read shifted, so it does"
                    + " not start. Set the time zone back (TZ), or name the zone it ran in before with"
                    + " quvi.agent.stored-time.former-zone (QUVI_AGENT_STORED_TIME_FORMER_ZONE).");
        }
        return jvm;
    }

    static String stored(Connection conn) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT setting_value FROM quring_deployment_setting WHERE setting_key = ?")) {
            ps.setString(1, KEY);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getString(1) : null;
            }
        }
    }

    private static boolean used(Connection conn) throws SQLException {
        for (String table : USED) {
            try (Statement st = conn.createStatement()) {
                st.setMaxRows(1);
                try (ResultSet rs = st.executeQuery("SELECT 1 FROM " + table)) {
                    if (rs.next()) {
                        return true;
                    }
                }
            }
        }
        return false;
    }
}
