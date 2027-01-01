package com.daquv.quviagent.permission;

import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.announcement.AnnouncementPermissions;
import com.daquv.quviagent.apps.AppPermissions;
import com.daquv.quviagent.customcontext.CustomContextPermissions;
import com.daquv.quviagent.group.GroupPermissions;
import com.daquv.quviagent.mcpregistry.McpServerPermissions;
import com.daquv.quviagent.remotedir.RemoteDirPermissions;
import com.daquv.quviagent.support.Ids;

/** 시험의 권한 — 계정과, 그 계정만 가진 Custom Role 에 권한 하나를 묶어 DB 에 둔다. 판단은 제품의 길 그대로다. */
public final class TestPermissions {

    private static final List<String> TABLES = List.of("quring_custom_role_permission",
            "quring_custom_role_idp_mapping", "quring_custom_role_revision",
            "quvi_custom_role_member", "quvi_custom_role", "quvi_role_idp_mapping",
            "quvi_user_role", "quvi_user");

    private TestPermissions() {
    }

    /** 계정·역할·Custom Role 을 모두 지운다. */
    public static void clear(JdbcTemplate jdbc) {
        TABLES.forEach(t -> jdbc.update("DELETE FROM " + t));
        jdbc.update("DELETE FROM quring_text_store WHERE entity_type = 'customRoleRevision'");
    }

    /** 쓸 수 있는 계정 하나 — 이미 있으면 그대로 둔다. */
    public static void account(JdbcTemplate jdbc, String userId) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM quvi_user WHERE user_id = ?", Integer.class,
                userId);
        if (n == 0) {
            jdbc.update("INSERT INTO quvi_user (user_id, user_nm) VALUES (?, ?)", userId, userId);
        }
    }

    public static void role(JdbcTemplate jdbc, String userId, String role) {
        account(jdbc, userId);
        jdbc.update("INSERT INTO quvi_user_role (user_role_id, user_id, role_cd, source_cd, granted_by,"
                + " granted_at) VALUES (?, ?, ?, 'DIRECT', 'test', CURRENT_TIMESTAMP)", Ids.newLong(), userId, role);
    }

    /** quring 이 선언한 권한을 모두 — 옛 시험이 System Admin 이 처음부터 갖는다고 두던 것을 Custom Role 로 준다. */
    public static void grantAll(JdbcTemplate jdbc, String userId) {
        for (String permission : List.of(GroupPermissions.GROUP_RESTRICTION_WRITE,
                CustomContextPermissions.SHARED_CONTEXT_WRITE, McpServerPermissions.MCP_SERVER_REGISTER,
                AppPermissions.APP_PUBLISH, CustomContextPermissions.SHARED_CONTEXT_APPROVE,
                CustomContextPermissions.SHARED_CONTEXT_MAINTAIN, AnnouncementPermissions.ANNOUNCEMENT_WRITE,
                RemoteDirPermissions.DOMAIN_MANAGE, RemoteDirPermissions.BOX_MANAGE)) {
            grant(jdbc, userId, permission);
        }
    }

    public static void grant(JdbcTemplate jdbc, String userId, String permission) {
        account(jdbc, userId);
        long role = Ids.newLong();
        jdbc.update("INSERT INTO quvi_custom_role (custom_role_id, role_nm, created_by, created_at)"
                + " VALUES (?, ?, 'test', CURRENT_TIMESTAMP)", role, permission + " " + userId);
        jdbc.update("INSERT INTO quvi_custom_role_member (custom_role_member_id, custom_role_id, user_id,"
                + " granted_by, granted_at) VALUES (?, ?, ?, 'test', CURRENT_TIMESTAMP)",
                Ids.newLong(), role, userId);
        jdbc.update("INSERT INTO quring_custom_role_permission (custom_role_permission_id, custom_role_id,"
                + " permission_cd, granted_by, granted_at) VALUES (?, ?, ?, 'test', CURRENT_TIMESTAMP)", Ids.newLong(),
                role, permission);
    }
}
