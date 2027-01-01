package com.daquv.quring.agent.migration;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import liquibase.change.custom.CustomTaskChange;
import liquibase.database.Database;
import liquibase.database.jvm.JdbcConnection;
import liquibase.exception.CustomChangeException;
import liquibase.exception.SetupException;
import liquibase.exception.ValidationErrors;
import liquibase.resource.ResourceAccessor;
import lombok.extern.slf4j.Slf4j;

/**
 * 앱에서 Universe 를 거두기 전에 줄을 한 번 옮긴다 — 그 열·키를 지우는 단계가 이 이동을 기다린다. 한 걸음({@code part})이 한 changeset 이다.
 *
 * <ul>
 * <li>{@code visibility}: UNIVERSE 로 열린 앱은 그 앱의 옛 Universe 에 닿는 살아 있는 Group 들에게 연 GROUPS 가 된다. 그런 Group 이
 *     없으면 PERSONAL 이다 — 읽는 폭이 넓어지는 줄은 없다.
 * <li>{@code stars}: 한 사람이 Universe 마다 둔 별표 중 가장 늦게 단 하나만 남긴다(같은 때면 작은 앱 id).
 * <li>{@code marks}: 한 사람이 한 앱에 Universe 마다 남긴 자국을 한 줄로 합친다 — 핀은 하나라도 꽂혀 있으면 꽂힌 것(꽂은 때는 가장 이른 것),
 *     연 때는 가장 늦은 것.
 * </ul>
 *
 * <p>계약: 다시 돌려도 결과가 같다. 값은 JDBC 타입으로만 읽고 써서 DBMS 를 가리지 않는다.
 */
@Slf4j
public class AppsWithoutUniverseMigration implements CustomTaskChange {

    private String part;

    public void setPart(String part) {
        this.part = part;
    }

    @Override
    public void execute(Database database) throws CustomChangeException {
        JdbcConnection conn = (JdbcConnection) database.getConnection();
        try {
            switch (part == null ? "" : part) {
                case "visibility" -> visibility(conn);
                case "stars" -> stars(conn);
                case "marks" -> marks(conn);
                default -> throw new CustomChangeException("unknown part '" + part + "'");
            }
        } catch (CustomChangeException e) {
            throw e;
        } catch (Exception e) {
            throw new CustomChangeException("Failed to move apps off the Universe (" + part + ")", e);
        }
    }

    private void visibility(JdbcConnection conn) throws Exception {
        Map<String, Long> opened = new LinkedHashMap<>();
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT app_id, owner_universe_id FROM quring_app WHERE visibility = 'UNIVERSE'")) {
            while (rs.next()) {
                long universe = rs.getLong(2);
                opened.put(rs.getString(1), rs.wasNull() ? null : universe);
            }
        }
        int groups = 0;
        int personal = 0;
        for (Map.Entry<String, Long> app : opened.entrySet()) {
            List<Long> linked = app.getValue() == null ? List.of() : liveGroupsOf(conn, app.getValue());
            exec(conn, "DELETE FROM quring_app_share_target WHERE app_id = ?", app.getKey());
            exec(conn, "DELETE FROM quring_app_share_group WHERE app_id = ?", app.getKey());
            int order = 0;
            for (Long group : linked) {
                try (PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO quring_app_share_group (app_id, group_id, sort_order) VALUES (?, ?, ?)")) {
                    ps.setString(1, app.getKey());
                    ps.setLong(2, group);
                    ps.setInt(3, order++);
                    ps.executeUpdate();
                }
            }
            exec(conn, "UPDATE quring_app SET visibility = ? WHERE app_id = ?", linked.isEmpty() ? "PERSONAL" : "GROUPS",
                    app.getKey());
            if (linked.isEmpty()) {
                personal++;
            } else {
                groups++;
            }
        }
        log.info("[AppsWithoutUniverse] visibility: {} apps became GROUPS, {} became PERSONAL", groups, personal);
    }

    private static List<Long> liveGroupsOf(JdbcConnection conn, long universeId) throws Exception {
        List<Long> out = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement("SELECT g.group_id FROM quring_group_universe l"
                + " JOIN quring_group g ON g.group_id = l.group_id WHERE l.universe_id = ? AND g.deleted_at IS NULL"
                + " ORDER BY g.group_id")) {
            ps.setLong(1, universeId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(rs.getLong(1));
                }
            }
        }
        return out;
    }

    private record Star(String userId, long universeId, String appId, Timestamp at) {
    }

    private void stars(JdbcConnection conn) throws Exception {
        Map<String, List<Star>> byUser = new LinkedHashMap<>();
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT user_id, universe_id, app_id, starred_at FROM quring_app_star")) {
            while (rs.next()) {
                byUser.computeIfAbsent(rs.getString(1), k -> new ArrayList<>())
                        .add(new Star(rs.getString(1), rs.getLong(2), rs.getString(3), rs.getTimestamp(4)));
            }
        }
        int removed = 0;
        for (List<Star> own : byUser.values()) {
            if (own.size() < 2) {
                continue;
            }
            Star keep = own.get(0);
            for (Star s : own) {
                int later = s.at().compareTo(keep.at());
                if (later > 0 || later == 0 && (s.appId().compareTo(keep.appId()) < 0
                        || s.appId().equals(keep.appId()) && s.universeId() < keep.universeId())) {
                    keep = s;
                }
            }
            for (Star s : own) {
                if (s != keep) {
                    try (PreparedStatement ps = conn.prepareStatement(
                            "DELETE FROM quring_app_star WHERE user_id = ? AND universe_id = ?")) {
                        ps.setString(1, s.userId());
                        ps.setLong(2, s.universeId());
                        removed += ps.executeUpdate();
                    }
                }
            }
        }
        log.info("[AppsWithoutUniverse] stars: {} extra stars removed", removed);
    }

    private record Mark(String userId, long universeId, String appId, int pinned, Timestamp pinnedAt, Timestamp openedAt) {
    }

    private void marks(JdbcConnection conn) throws Exception {
        Map<String, List<Mark>> byKey = new LinkedHashMap<>();
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT user_id, universe_id, app_id, pinned, pinned_at, last_opened_at"
                     + " FROM quring_app_mark ORDER BY user_id, app_id, universe_id")) {
            while (rs.next()) {
                byKey.computeIfAbsent(rs.getString(1) + '\u0000' + rs.getString(3), k -> new ArrayList<>())
                        .add(new Mark(rs.getString(1), rs.getLong(2), rs.getString(3), rs.getInt(4), rs.getTimestamp(5),
                                rs.getTimestamp(6)));
            }
        }
        int merged = 0;
        for (List<Mark> own : byKey.values()) {
            if (own.size() < 2) {
                continue;
            }
            Mark first = own.get(0);
            boolean pinned = false;
            Timestamp pinnedAt = null;
            Timestamp openedAt = null;
            for (Mark m : own) {
                if (m.pinned() == 1) {
                    pinned = true;
                    if (m.pinnedAt() != null && (pinnedAt == null || m.pinnedAt().before(pinnedAt))) {
                        pinnedAt = m.pinnedAt();
                    }
                }
                if (m.openedAt() != null && (openedAt == null || m.openedAt().after(openedAt))) {
                    openedAt = m.openedAt();
                }
            }
            try (PreparedStatement ps = conn.prepareStatement("UPDATE quring_app_mark SET pinned = ?, pinned_at = ?,"
                    + " last_opened_at = ? WHERE user_id = ? AND universe_id = ? AND app_id = ?")) {
                ps.setInt(1, pinned ? 1 : 0);
                ps.setTimestamp(2, pinned ? pinnedAt : null);
                ps.setTimestamp(3, openedAt);
                ps.setString(4, first.userId());
                ps.setLong(5, first.universeId());
                ps.setString(6, first.appId());
                ps.executeUpdate();
            }
            for (Mark m : own.subList(1, own.size())) {
                try (PreparedStatement ps = conn.prepareStatement(
                        "DELETE FROM quring_app_mark WHERE user_id = ? AND universe_id = ? AND app_id = ?")) {
                    ps.setString(1, m.userId());
                    ps.setLong(2, m.universeId());
                    ps.setString(3, m.appId());
                    merged += ps.executeUpdate();
                }
            }
        }
        log.info("[AppsWithoutUniverse] marks: {} extra rows merged", merged);
    }

    private static void exec(JdbcConnection conn, String sql, String... values) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            for (int i = 0; i < values.length; i++) {
                ps.setString(i + 1, values[i]);
            }
            ps.executeUpdate();
        }
    }

    @Override
    public String getConfirmationMessage() {
        return "Apps moved off the Universe (" + part + ")";
    }

    @Override
    public void setUp() throws SetupException {
    }

    @Override
    public void setFileOpener(ResourceAccessor resourceAccessor) {
    }

    @Override
    public ValidationErrors validate(Database database) {
        return new ValidationErrors();
    }
}
