package com.daquv.quvi.migration;

import liquibase.change.custom.CustomTaskChange;
import liquibase.database.Database;
import liquibase.database.jvm.JdbcConnection;
import liquibase.exception.CustomChangeException;
import liquibase.exception.SetupException;
import liquibase.exception.ValidationErrors;
import liquibase.resource.ResourceAccessor;
import lombok.extern.slf4j.Slf4j;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 옛 pipeline 의 node 행을 설정별 node config 행으로 옮긴다. 이미 같은 (setting_id, node_type) 행이 있으면 건너뛴다.
 *
 * <p>id 를 {@code MAX+n} 으로 채번하는 이유: 이 표의 PK 는 컬럼 DEFAULT 가 없어(Hibernate 가 nextval 을
 * 부른다) INSERT 가 값을 줘야 하는데, {@code NEXTVAL} 문법은 dialect 마다 갈린다. 뒤처진 시퀀스는
 * {@code SequenceSyncRunner} 가 기동 때 MAX 기준으로 보정한다.
 */
@Slf4j
public class PipelineToNodeConfigMigration implements CustomTaskChange {

    private static final String[] FK_COLUMNS = {
            "nl2sql_pipeline_id", "bot_pipeline_id", "supervisor_pipeline_id",
            "analytics_pipeline_id", "utils_pipeline_id"
    };

    private static final String[] TOOL_CALLING_NODES = {
            "SQL_AGENT", "QUVI_BOT", "CUSTOM_REPORT_GENERATE", "CUSTOM_REPORT_REFINE"
    };

    @Override
    public void execute(Database database) throws CustomChangeException {
        JdbcConnection conn = (JdbcConnection) database.getConnection();
        try {
            if (!tableExists(conn, "quvi_pipeline_node")) {
                log.info("[PipelineToNodeConfig] quvi_pipeline_node 가 없다 — 옮길 것 없음");
                return;
            }

            int nodeCount = migrateNodes(conn);
            int toolCount = migrateToolNames(conn);
            log.info("[PipelineToNodeConfig] 완료 - nodes={}, toolNames={}", nodeCount, toolCount);

            if (nodeCount > 0 || toolCount > 0) {
                conn.commit();
            }
        } catch (Exception e) {
            throw new CustomChangeException("Agent → NodeConfig 마이그레이션 실패", e);
        }
    }

    private int migrateNodes(JdbcConnection conn) throws Exception {
        long nextId = maxNodeConfigId(conn) + 1;
        int count = 0;
        for (String fkCol : FK_COLUMNS) {
            String sql = "SELECT s.id AS setting_id, pn.node_type, pn.context_name, " +
                    "pn.user_prompt_description, pn.system_prompt_description " +
                    "FROM quvi_setting s " +
                    "JOIN quvi_pipeline_node pn ON pn.pipeline_id = s." + fkCol + " " +
                    "WHERE s." + fkCol + " IS NOT NULL " +
                    "AND (pn.status IS NULL OR pn.status = 'ACTIVE')";

            String insertSql = "INSERT INTO quvi_node_config " +
                    "(id, setting_id, node_type, context_name, user_prompt_description, " +
                    "system_prompt_description, created_at, updated_at) " +
                    "VALUES (?, ?, ?, ?, ?, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)";

            String checkSql = "SELECT 1 FROM quvi_node_config WHERE setting_id = ? AND node_type = ?";

            try (Statement st = conn.createStatement();
                 ResultSet rs = st.executeQuery(sql);
                 PreparedStatement insert = conn.prepareStatement(insertSql);
                 PreparedStatement check = conn.prepareStatement(checkSql)) {

                while (rs.next()) {
                    int settingId = rs.getInt("setting_id");
                    String nodeType = rs.getString("node_type");

                    check.setInt(1, settingId);
                    check.setString(2, nodeType);
                    try (ResultSet exists = check.executeQuery()) {
                        if (exists.next()) continue;
                    }

                    insert.setLong(1, nextId++);
                    insert.setInt(2, settingId);
                    insert.setString(3, nodeType);
                    insert.setString(4, rs.getString("context_name"));
                    insert.setString(5, rs.getString("user_prompt_description"));
                    insert.setString(6, rs.getString("system_prompt_description"));
                    insert.executeUpdate();
                    count++;
                }
            }
        }
        return count;
    }

    private long maxNodeConfigId(JdbcConnection conn) throws Exception {
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT COALESCE(MAX(id), 0) FROM quvi_node_config")) {
            return rs.next() ? rs.getLong(1) : 0L;
        }
    }

    private int migrateToolNames(JdbcConnection conn) throws Exception {
        int count = 0;
        for (String nodeType : TOOL_CALLING_NODES) {
            List<String> toolNames = resolveToolNames(conn, nodeType);
            if (toolNames.isEmpty()) continue;

            String jsonArray = toJsonArray(toolNames);

            String updateSql = "UPDATE quvi_node_config SET tool_names = ? " +
                    "WHERE node_type = ? AND tool_names IS NULL";
            try (PreparedStatement ps = conn.prepareStatement(updateSql)) {
                ps.setString(1, jsonArray);
                ps.setString(2, nodeType);
                count += ps.executeUpdate();
            }
        }
        return count;
    }

    private List<String> resolveToolNames(JdbcConnection conn, String nodeType) throws Exception {
        String sql = "SELECT DISTINCT t.tool_name FROM quvi_pipeline_node_tool t " +
                "JOIN quvi_pipeline_node pn ON pn.id = t.pipeline_node_id " +
                "WHERE pn.node_type = ? ORDER BY t.tool_name";
        List<String> names = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, nodeType);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    names.add(rs.getString("tool_name"));
                }
            }
        }
        return names;
    }

    // 존재를 SELECT 의 성패로 가리면 연결·권한 오류도 "없음" 이 되어, changeset 이 RAN 으로 남고 옛 설정이 조용히
    // 사라진다. 메타데이터로 묻고, 묻지 못하면 던져 changeset 을 실패시킨다(다음 기동이 다시 시도한다).
    // 식별자 케이스는 DBMS 마다 갈린다(PostgreSQL 소문자·Oracle/H2 대문자) — 둘 다 물어본다.
    private boolean tableExists(JdbcConnection conn, String tableName) throws Exception {
        Connection jdbc = conn.getUnderlyingConnection();
        DatabaseMetaData meta = jdbc.getMetaData();
        for (String candidate : List.of(tableName, tableName.toUpperCase(Locale.ROOT))) {
            try (ResultSet rs = meta.getTables(jdbc.getCatalog(), jdbc.getSchema(), candidate, new String[] {"TABLE"})) {
                if (rs.next()) return true;
            }
        }
        return false;
    }

    private String toJsonArray(List<String> items) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) sb.append(",");
            sb.append("\"").append(items.get(i).replace("\"", "\\\"")).append("\"");
        }
        sb.append("]");
        return sb.toString();
    }

    @Override
    public String getConfirmationMessage() {
        return "Agent → NodeConfig 마이그레이션 완료";
    }

    @Override
    public void setUp() throws SetupException {}

    @Override
    public void setFileOpener(ResourceAccessor resourceAccessor) {}

    @Override
    public ValidationErrors validate(Database database) {
        return new ValidationErrors();
    }
}
