package com.daquv.quviagent.db;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.ExtensionContext;

/**
 * 클래스를 시작하기 전에 {@code quring_*} 표와 quring 이 함께 쓰는 quvi-data 표의 줄을 지운다. 추적 표(Liquibase)는 두고, 표가
 * 아직 없으면(빈 DB) 아무것도 하지 않는다. quvi-data 의 배포 비밀(복구 코드 키)은 quring 이 읽기만 하는 시험 DB 의 고정 값이라 둔다.
 */
public final class QuringRowsReset implements BeforeAllCallback {

    private static final String PREFIX = "quring_";
    private static final String TRACKING_PREFIX = "quring_databasechangelog";
    private static final Set<String> QUVI_SHARED = Set.of("quvi_user", "quvi_user_role", "quvi_role_idp_mapping",
            "quvi_custom_role", "quvi_custom_role_member", "quvi_signup_code", "quvi_agent_custom_context",
            "quvi_text_store", "quvi_layer_version", "quvi_user_second_factor", "quvi_user_recovery_code",
            "quvi_login_session", "quvi_chat_user_setting");

    @Override
    public void beforeAll(ExtensionContext context) throws Exception {
        try (Connection conn = DriverManager.getConnection(System.getenv("DB_URL"), env("DB_USER", "testuser"),
                env("DB_PASS", "testpw"))) {
            for (String table : quringTables(conn)) {
                try (Statement st = conn.createStatement()) {
                    st.executeUpdate("DELETE FROM " + table);
                }
            }
        }
    }

    // 이름은 DBMS 가 돌려주는 그대로 쓴다 — Oracle 은 대문자지만 따옴표 없는 식별자라 같은 표다.
    private static List<String> quringTables(Connection conn) throws Exception {
        List<String> names = new ArrayList<>();
        try (ResultSet rs = conn.getMetaData().getTables(conn.getCatalog(), conn.getSchema(), "%",
                new String[] {"TABLE"})) {
            while (rs.next()) {
                String name = rs.getString("TABLE_NAME");
                String folded = name.toLowerCase(Locale.ROOT);
                if (folded.startsWith(PREFIX) && !folded.startsWith(TRACKING_PREFIX) || QUVI_SHARED.contains(folded)) {
                    names.add(name);
                }
            }
        }
        return names;
    }

    private static String env(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isEmpty() ? fallback : value;
    }
}
