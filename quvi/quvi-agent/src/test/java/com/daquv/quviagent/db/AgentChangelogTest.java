package com.daquv.quviagent.db;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import liquibase.Contexts;
import liquibase.LabelExpression;
import liquibase.Liquibase;
import liquibase.change.Change;
import liquibase.change.core.CreateTableChange;
import liquibase.change.core.ModifyDataTypeChange;
import liquibase.changelog.ChangeSet;
import liquibase.database.Database;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;

/**
 * boundary — agent 의 체인은 quvi-data 가 사람 표·custom context 표를 만들어 둔 DB 에서 끝까지 돌고 그 표의 줄에 손대지 않으며, 그 표가
 * 없는 DB 에서는 멈춘다. 2차 인증·로그인 세션·화면 설정도 quvi-data 의 표가 없으면 멈춘다.
 * 추적 표는 quvi-data 의 것과 이름이 달라 한 스키마를 나눠 써도 섞이지 않고, 다시 돌려도 남는 changeset 이 없다.
 *
 * Rule: PID-A1, ACC-A8, DL-I25
 */
class AgentChangelogTest {

    private static final String CHANGELOG = "db/changelog/db.changelog-master.xml";
    private static final String WITH_QUVI = "db/changelog-with-quvi.xml";
    private static final String TRACKING = "quring_databasechangelog";
    private static final String TRACKING_LOCK = "quring_databasechangeloglock";
    private static final String REPAIR = "v1.1.21-times-keep-what-was-written";

    @Test
    void chainRunsOnQuvisDatabaseUnderItsOwnTrackingTables() throws Exception {
        try (Connection conn = DriverManager.getConnection("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1")) {
            liquibase(conn, WITH_QUVI).update(new Contexts(), new LabelExpression());

            assertThat(tables(conn)).containsExactlyInAnyOrder("QURING_SESSION", "QURING_PERSON_CALL", "QURING_PUSH_DEVICE", "QURING_PUSH_NOTICE", "QURING_PUSH_RECEIPT",
                    "QURING_SESSION_MEMBER", "QURING_SESSION_WAIT", "QURING_WORKFLOW", "QURING_NODE",
                    "QURING_GENERATION", "QURING_EVENT", "QURING_TEXT_STORE",
                    "QURING_WORKFLOW_TOKEN", "QURING_AUDIT_LOG", "QURING_LIMIT_VERSION", "QURING_ALLOWANCE", "QURING_PC_GRANT",
                    "QURING_APP", "QURING_APP_BUNDLE", "QURING_APP_STAR", "QURING_APP_SHARE_GROUP",
                    "QURING_APP_REPORT_VERSION", "QURING_UNIVERSE_SCREEN_TEXT", "QURING_ROOM_FILE", "QURING_MESSAGE_REACTION",
                    "QURING_REPORT_MOVE", "QURING_SANDBOX_PROFILE", "QURING_SANDBOX_PROFILE_ENV", "QURING_SANDBOX_PROFILE_CHOICE",
                    "QURING_INSTANCE", "QURING_ACTIVE_INSTANCE", "QURING_LEASE",
                    "QURING_INSTANCE_MESSAGE", "QURING_CONFIRMATION",
                    "QURING_SANDBOX", "QURING_CLAUDE_ACCOUNT", "QURING_ACCOUNT_USAGE", "QURING_MODEL_USAGE", "QURING_SESSION_MODEL_USAGE", "QURING_NOTIFICATION",
                    "QUVI_USER", "QUVI_USER_ROLE", "QUVI_ROLE_IDP_MAPPING", "QUVI_CUSTOM_ROLE",
                    "QUVI_CUSTOM_ROLE_MEMBER", "QUVI_SIGNUP_CODE", "QUVI_USER_SECOND_FACTOR",
                    "QUVI_USER_RECOVERY_CODE", "QUVI_LOGIN_SESSION", "QUVI_CHAT_USER_SETTING", "QUVI_DEPLOYMENT_SECRET", "QUVI_CONVERSATION_TRIGGER_RUN",
                    "QUVI_CUSTOM_REPORT", "QUVI_REPORT_SHARE_TARGET", "QUVI_DASHBOARD_CONFIG", "QUVI_REPORT_AUTO_REFRESH",
                    "QUVI_SQL_BOOKMARK", "QUVI_DATA_ENDPOINT_SHARE_TARGET", "QUVI_UNIVERSE_SOURCE",
                    "QURING_OAUTH_CODE_USE", "QURING_MCP_OAUTH_GRANT", "QURING_USER_IDP_IDENTITY",
                    "QURING_MCP_CLIENT_GRANT", "QURING_MCP_CLIENT_AUTH",
                    "QURING_SIGNING_KEY", "QURING_DEPLOYMENT_SECRET",
                    "QURING_CUSTOM_ROLE_PERMISSION", "QURING_CUSTOM_ROLE_IDP_MAPPING",
                    "QURING_CUSTOM_ROLE_REVISION", "QURING_CUSTOM_ROLE_IDP_HOLD", "QURING_DEPLOYMENT_SETTING",
                    "QURING_CUSTOM_CONTEXT", "QURING_CUSTOM_CONTEXT_CHANGE",
                    "QURING_APP_CONFIRMATION_USE", "QUVI_AGENT_CUSTOM_CONTEXT",
                    "QUVI_TEXT_STORE",
                    "QUVI_LAYER_VERSION", "QUVI_MCP_SERVER",
                    "QURING_MCP_SERVER_CREDENTIAL", "QURING_SESSION_GROUP", "QURING_SESSION_PC_NET", "QURING_PC_CALL",
                    "QURING_SESSION_REMOTE_DIR", "QURING_DOMAIN_USER", "QURING_BOX_SWITCH",
                    "QURING_PERSON_BOX_SWITCH", "QURING_DOMAIN_ACCOUNT", "QURING_DOMAIN_HOST_KEY", "QURING_DOMAIN_SESSION",
                    "QURING_ALWAYS_ASK_PATTERN",
                    "QURING_LLM_PROVIDER", "QURING_LLM_MODEL", "QURING_GROUP",
                    "QURING_GROUP_MEMBER", "QURING_GROUP_UNIVERSE", "QURING_GROUP_RESTRICTION",
                    "QURING_USER_ATTRIBUTE", "QURING_SIGNUP_CODE_GROUP",
                    "QURING_IDP_ATTRIBUTE_MAPPING", "QURING_SCIM_USER", "QUVI_UNIVERSE",
                    "QUVI_UNIVERSE_CONFIG",
                    "QURING_MARKET_ITEM", "QURING_MARKET_REVISION",
                    "QURING_MARKET_PICK", "QURING_MARKET_PROPOSAL", "QURING_MARKET_USE",
                    "QURING_MCP_SERVER", "QURING_PERSONAL_MCP_SERVER", "QURING_MCP_SERVER_SCOPE",
                    "QURING_TRIGGER", "QURING_TRIGGER_FIRE", "QURING_TRIGGER_TARGET", "QURING_TRIGGER_MOVE", "QURING_APP_SHARE_TARGET",
                    "QURING_APP_MARK",
                    "QURING_TOOL_SCREEN", "QURING_TOOL_SCREEN_VERSION", "QURING_TOOL_RESULT",
                    "QURING_DEFAULT_CHAT", "QURING_SESSION_REPORT",
                    "QURING_ASK_ORDER", "QURING_ASK_ORDER_STEP", "QURING_ASK_ORDER_TOOL", "QURING_HOLIDAY", "QURING_ASK_ORDER_PERSON",
                    "QURING_ASK", "QURING_ASK_STEP", "QURING_ASK_PERSON",
                    "QUVI_SESSION", "QUVI_WORKFLOW", "QUVI_CHAT_MESSAGE", "QUVI_CHAT_TEXT_STORE",
                    TRACKING.toUpperCase(), TRACKING_LOCK.toUpperCase());

            Liquibase again = liquibase(conn, WITH_QUVI);
            assertThat(again.listUnrunChangeSets(new Contexts(), new LabelExpression()))
                    .as("재적용 시 남는 changeset").isEmpty();
        }
    }

    @Test
    void theChainLeavesQuvisRowsAsTheyAre() throws Exception {
        try (Connection conn = DriverManager.getConnection("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
             Statement st = conn.createStatement()) {
            quvi(conn);
            st.execute("INSERT INTO quvi_user (user_id, user_pwd, user_nm, universe_id) VALUES ('ada', 'p2$1$x', 'Ada', 7)");
            st.execute("INSERT INTO quvi_agent_custom_context (id, owner_type, owner_key, kind, title, priority, status,"
                    + " created_at, agent_types, nodes) VALUES (51, 'USER', 'ada', 'MEMORY', 'terse', 0, 'ACTIVE',"
                    + " CURRENT_TIMESTAMP, 'NL2SQL', 'SQL_AGENT')");
            st.execute("INSERT INTO quvi_text_store (entity_type, entity_id, field_name, seq, content)"
                    + " VALUES ('AGENT_CUSTOM_CONTEXT', '51', 'body', 0, 'be terse')");

            apply(conn);

            try (ResultSet rs = st.executeQuery("SELECT user_nm, user_pwd, universe_id FROM quvi_user WHERE user_id = 'ada'")) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getString(1)).isEqualTo("Ada");
                assertThat(rs.getString(2)).isEqualTo("p2$1$x");
                assertThat(rs.getLong(3)).isEqualTo(7L);
            }
            try (ResultSet rs = st.executeQuery("SELECT c.title, t.content FROM quvi_agent_custom_context c"
                    + " JOIN quvi_text_store t ON t.entity_id = '51' WHERE c.id = 51")) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getString(1)).isEqualTo("terse");
                assertThat(rs.getString(2)).isEqualTo("be terse");
            }
            assertThat(liquibase(conn).listUnrunChangeSets(new Contexts(), new LabelExpression())).isEmpty();
        }
    }

    // quring 은 quvi-data 와 같은 DB 에서만 선다 — 자기 사람 표를 새로 만드는 길은 없다.
    @Test
    void aDatabaseWithoutQuvisPeopleStopsTheChain() throws Exception {
        try (Connection conn = DriverManager.getConnection("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1")) {
            assertThatThrownBy(() -> apply(conn)).hasStackTraceContaining("quvi_user");
            assertThat(tables(conn)).doesNotContain("QUVI_USER");
        }
    }

    // 사람 소유 memory·skill 은 quvi-data 의 custom context 표의 줄이다 — 그 표가 없는 DB 에서는 서지 않는다.
    @Test
    void aDatabaseWithoutQuvisCustomContextStopsTheChain() throws Exception {
        try (Connection conn = DriverManager.getConnection("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1")) {
            liquibase(conn, "db/quvi-people.xml").update(new Contexts(), new LabelExpression());

            assertThatThrownBy(() -> apply(conn)).hasStackTraceContaining("quvi_agent_custom_context");
            assertThat(tables(conn)).doesNotContain("QUVI_AGENT_CUSTOM_CONTEXT");
        }
    }

    // 2차 인증·로그인 세션·화면 설정은 quvi-data 의 표다 — 그 표가 없는 DB 에서는 서지 않는다.
    @Test
    void aDatabaseWithoutQuvisSignInTablesStopsTheChain() throws Exception {
        try (Connection conn = DriverManager.getConnection("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1")) {
            liquibase(conn, "db/quvi-people.xml").update(new Contexts(), new LabelExpression());
            liquibase(conn, "db/quvi-custom-context.xml").update(new Contexts(), new LabelExpression());

            assertThatThrownBy(() -> apply(conn)).hasStackTraceContaining("quvi_login_session");
            assertThat(tables(conn)).doesNotContain("QUVI_LOGIN_SESSION");
        }
    }

    // explicit_defaults_for_timestamp 가 꺼진 MariaDB·MySQL 은 표의 첫 TIMESTAMP 열이 NOT NULL 이고 기본값이 없으면 ON UPDATE
    // CURRENT_TIMESTAMP 를 스스로 붙인다. v1.1.21 이 그때까지의 표를 고쳤고, 뒤에 만드는 표는 첫 시각 열을 ${quring.timestamp.fraction} 으로 적는다.
    @Test
    void noTableIsLeftWithATimeTheServerRewrites() throws Exception {
        Database mariadb = DatabaseFactory.getInstance().openDatabase("offline:mariadb?version=10.6", null, null, null,
                new ClassLoaderResourceAccessor());
        Set<String> rewritten = new TreeSet<>();
        Set<String> repaired = new TreeSet<>();
        for (ChangeSet changeSet : new Liquibase(CHANGELOG, new ClassLoaderResourceAccessor(), mariadb)
                .getDatabaseChangeLog().getChangeSets()) {
            for (Change change : changeSet.getChanges()) {
                if (change instanceof CreateTableChange table) {
                    table.getColumns().stream().filter(c -> c.getType().equalsIgnoreCase("TIMESTAMP")).findFirst()
                            .filter(c -> c.getConstraints() != null
                                    && Boolean.FALSE.equals(c.getConstraints().isNullable())
                                    && c.getDefaultValueObject() == null)
                            .ifPresent(c -> rewritten.add(table.getTableName() + "." + c.getName()));
                } else if (change instanceof ModifyDataTypeChange repair && changeSet.getId().equals(REPAIR)) {
                    repaired.add(repair.getTableName() + "." + repair.getColumnName());
                }
            }
        }

        assertThat(rewritten).contains("quring_model_usage.bucket_start");
        assertThat(rewritten).as("첫 시각 열이 TIMESTAMP NOT NULL 인 표").isEqualTo(repaired);
    }

    private static void quvi(Connection conn) throws Exception {
        liquibase(conn, "db/quvi-people.xml").update(new Contexts(), new LabelExpression());
        liquibase(conn, "db/quvi-custom-context.xml").update(new Contexts(), new LabelExpression());
        liquibase(conn, "db/quvi-sign-in.xml").update(new Contexts(), new LabelExpression());
    }

    private static void apply(Connection conn) throws Exception {
        liquibase(conn).update(new Contexts(), new LabelExpression());
    }

    private static Liquibase liquibase(Connection conn) throws Exception {
        return liquibase(conn, CHANGELOG);
    }

    private static Liquibase liquibase(Connection conn, String changelog) throws Exception {
        Database database = DatabaseFactory.getInstance().findCorrectDatabaseImplementation(new JdbcConnection(conn));
        database.setDatabaseChangeLogTableName(TRACKING);
        database.setDatabaseChangeLogLockTableName(TRACKING_LOCK);
        return new Liquibase(changelog, new ClassLoaderResourceAccessor(), database);
    }

    private static Set<String> tables(Connection conn) throws Exception {
        Set<String> names = new TreeSet<>();
        try (ResultSet rs = conn.getMetaData().getTables(null, "PUBLIC", "%", new String[] {"TABLE"})) {
            while (rs.next()) {
                names.add(rs.getString("TABLE_NAME"));
            }
        }
        return names;
    }
}
