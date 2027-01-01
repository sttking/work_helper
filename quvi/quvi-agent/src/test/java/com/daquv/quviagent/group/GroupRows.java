package com.daquv.quviagent.group;

import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.support.Ids;

/**
 * 시험의 Group — 계정이 Universe 에 닿게 하는 quring group 줄을 DB 에 바로 둔다. 판단(구성원·Universe·제한)은 제품의 길 그대로다.
 * Universe 마다 Group 하나를 쓰고, 같은 Universe 에 다시 부르면 그 Group 에 구성원만 더한다.
 */
public final class GroupRows {

    private static final List<String> TABLES = List.of("quring_group_member", "quring_group_universe",
            "quring_group_restriction", "quring_signup_code_group", "quring_user_attribute",
            "quring_group");

    private GroupRows() {
    }

    public static void clear(JdbcTemplate jdbc) {
        TABLES.forEach(t -> jdbc.update("DELETE FROM " + t));
    }

    /** 그 계정을 그 Universe 에 닿게 한다 — 그 Universe 하나에 닿는 Group 의 직접 구성원으로. */
    public static long reach(JdbcTemplate jdbc, String userId, long universeId) {
        String name = "Universe " + universeId;
        List<Long> found = jdbc.queryForList("SELECT group_id FROM quring_group WHERE group_nm = ?"
                + " AND deleted_at IS NULL", Long.class, name);
        long group = found.isEmpty() ? group(jdbc, name, universeId) : found.get(0);
        member(jdbc, group, userId);
        return group;
    }

    /** quring group 하나 — {@code universes} 에 닿는다(없으면 어느 Universe 에도 닿지 않는다). */
    public static long group(JdbcTemplate jdbc, String name, Long... universes) {
        long id = Ids.newLong();
        jdbc.update("INSERT INTO quring_group (group_id, group_nm, source_cd, created_by, created_at,"
                + " updated_by, updated_at) VALUES (?, ?, 'QURING', 'test', CURRENT_TIMESTAMP, 'test',"
                + " CURRENT_TIMESTAMP)", id, name);
        for (Long u : universes) {
            jdbc.update("INSERT INTO quring_group_universe (group_id, universe_id) VALUES (?, ?)", id, u);
        }
        return id;
    }

    /** quvi-data 의 Universe 한 줄 — 계정에 그 Universe 를 적는 길이 읽는다. 부른 시험이 {@link #clearUniverses} 로 치운다. */
    public static void universe(JdbcTemplate jdbc, long id) {
        jdbc.update("INSERT INTO quvi_universe (universe_id, name) VALUES (?, ?)", id, "Universe " + id);
    }

    public static void clearUniverses(JdbcTemplate jdbc) {
        jdbc.update("DELETE FROM quvi_universe");
    }

    public static void member(JdbcTemplate jdbc, long groupId, String userId) {
        jdbc.update("INSERT INTO quring_group_member (group_id, user_id, source_cd, added_by, added_at)"
                + " VALUES (?, ?, 'DIRECT', 'test', CURRENT_TIMESTAMP)", groupId, userId);
    }

    public static void leave(JdbcTemplate jdbc, long groupId, String userId) {
        jdbc.update("DELETE FROM quring_group_member WHERE group_id = ? AND user_id = ?", groupId, userId);
    }

    public static void restrict(JdbcTemplate jdbc, long groupId, String kind, String value) {
        jdbc.update("INSERT INTO quring_group_restriction (group_id, kind_cd, restriction_value)"
                + " VALUES (?, ?, ?)", groupId, kind, value);
    }
}
