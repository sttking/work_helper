package com.daquv.quvi.migration;

import liquibase.change.custom.CustomTaskChange;
import liquibase.database.Database;
import liquibase.database.jvm.JdbcConnection;
import liquibase.exception.CustomChangeException;
import liquibase.exception.SetupException;
import liquibase.exception.ValidationErrors;
import liquibase.resource.ResourceAccessor;
import lombok.extern.slf4j.Slf4j;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 옛 등급({@code quvi_user.role})만 가진 계정에 그 등급의 역할 묶음을 운영자 행으로 세운다 — 그 column 을 지우기 전에
 * 한 번. 묶음은 이 클래스에만 산다: 이것이 끝나면 등급을 읽는 코드가 없다.
 *
 * <p>둘째 단계: 옛 admin 묶음이 한때 Approver 를 담았다. 그때 이 이전이 세운 Approver 행(부여자 {@value #ACTOR})은
 * Maintainer 로 바꾼다 — 옛 admin 은 자기 변경을 바로 넣던 사람이다. 사람이 준 Approver 행은 부여자가 달라 닿지 않는다.
 *
 * <p>계약 — 재실행해도 결과가 같다(역할 행이 하나라도 있는 계정은 건너뛴다).
 */
@Slf4j
public class LegacyGradeRolesMigration implements CustomTaskChange {

    /** 기동 시 이전이 쓰던 부여자 값 그대로다 — 둘째 단계가 이 값으로 그 행을 알아본다. */
    static final String ACTOR = "migration";

    private static final String DIRECT = "DIRECT";
    private static final String APPROVER = "SL_APPROVER";
    private static final String MAINTAINER = "SL_MAINTAINER";

    // master 묶음에 Semantic Layer 역할이 없는 것이 의도다: System Admin 은 정의를 고치지 않는다. admin 묶음이 Approver 가 아니라
    // Maintainer 인 것도 의도다 — 업그레이드가 그 사람의 일을 바꾸지 않는다.
    private static final Map<String, List<String>> BUNDLES = Map.of(
            "master", List.of("SYSTEM_ADMIN", "ACCESS_ADMIN"),
            "admin", List.of("UNIVERSE_ADMIN", "SL_EDITOR", MAINTAINER));

    private int approversMoved;
    private int accountsMoved;

    @Override
    public void execute(Database database) throws CustomChangeException {
        JdbcConnection conn = (JdbcConnection) database.getConnection();
        try {
            Timestamp now = Timestamp.from(Instant.now());
            moveMigratedApprovers(conn, now);
            grantBundles(conn, now);
            log.info("[LegacyGradeRoles] 완료 — approversMoved={}, accountsMoved={}", approversMoved, accountsMoved);
        } catch (Exception e) {
            throw new CustomChangeException("Failed to move legacy grades onto role rows", e);
        }
    }

    private void moveMigratedApprovers(JdbcConnection conn, Timestamp now) throws Exception {
        List<String> users = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT user_id FROM quvi_user_role WHERE role_cd = ? AND source_cd = ? AND granted_by = ?")) {
            ps.setString(1, APPROVER);
            ps.setString(2, DIRECT);
            ps.setString(3, ACTOR);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) users.add(rs.getString(1));
            }
        }
        for (String userId : users) {
            try (PreparedStatement ps = conn.prepareStatement(
                    "DELETE FROM quvi_user_role WHERE user_id = ? AND role_cd = ? AND source_cd = ? AND granted_by = ?")) {
                ps.setString(1, userId);
                ps.setString(2, APPROVER);
                ps.setString(3, DIRECT);
                ps.setString(4, ACTOR);
                ps.executeUpdate();
            }
            if (!holdsDirect(conn, userId, MAINTAINER)) {
                insert(conn, userId, MAINTAINER, now);
            }
            approversMoved++;
        }
    }

    private void grantBundles(JdbcConnection conn, Timestamp now) throws Exception {
        Set<String> withRoles = new HashSet<>();
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT DISTINCT user_id FROM quvi_user_role")) {
            while (rs.next()) withRoles.add(rs.getString(1));
        }
        Map<String, List<String>> pending = new LinkedHashMap<>();
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT user_id, role FROM quvi_user ORDER BY user_id")) {
            while (rs.next()) {
                String userId = rs.getString(1);
                String grade = rs.getString(2);
                List<String> bundle = grade == null ? null : BUNDLES.get(grade.strip().toLowerCase(Locale.ROOT));
                if (bundle != null && !withRoles.contains(userId)) {
                    pending.put(userId, bundle);
                }
            }
        }
        for (Map.Entry<String, List<String>> e : pending.entrySet()) {
            for (String role : e.getValue()) {
                insert(conn, e.getKey(), role, now);
            }
            accountsMoved++;
        }
    }

    private boolean holdsDirect(JdbcConnection conn, String userId, String role) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT user_id FROM quvi_user_role WHERE user_id = ? AND role_cd = ? AND source_cd = ?")) {
            ps.setString(1, userId);
            ps.setString(2, role);
            ps.setString(3, DIRECT);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    // id 는 column DEFAULT(seq_quvi_user_role)에 맡긴다 — NEXTVAL 문법이 dialect 마다 갈린다.
    private void insert(JdbcConnection conn, String userId, String role, Timestamp now) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO quvi_user_role (user_id, role_cd, source_cd, granted_by, granted_at) VALUES (?, ?, ?, ?, ?)")) {
            ps.setString(1, userId);
            ps.setString(2, role);
            ps.setString(3, DIRECT);
            ps.setString(4, ACTOR);
            ps.setTimestamp(5, now);
            ps.executeUpdate();
        }
    }

    @Override
    public String getConfirmationMessage() {
        return "Legacy grades moved onto role rows";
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
