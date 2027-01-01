package com.daquv.quvi.migration;

import liquibase.Liquibase;
import liquibase.database.Database;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.lockservice.LockServiceFactory;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.fixture.LiquibaseApply;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — v2.18.1 의 workflow·node id 길이 정리가 문장 중간에 멈춰도(DDL 이 transaction 밖인 DBMS),
 *          다음 기동은 손으로 table 을 고치지 않고 끝까지 간다. 되돌리는 changeset 은 v2.18.1 이 미적용일 때만
 *          움직이고, 다 적용된 배포에서는 아무것도 바꾸지 않는다.
 *
 *          master 순서대로 v2.18.5 → v2.18.1 파일만 적용한다. 멈춘 모양은 v2.18.1 의 앞 문장을 손으로 실행해 세운다.
 *
 * Rule: DL-I16
 */
class WorkflowNodeIdShrinkResumeChangesetTest {

    private static final String RESUME = "db/changelog/v2.18.5/001-resume-workflow-node-id-shrink.xml";
    private static final String SHRINK = "db/changelog/v2.18.1/001-shrink-workflow-node-ids.xml";

    // SHRINK 안 changeset 순서: 0 drop-fk-generation · 1 drop-fk-node · 2 shrink-node · 3 not-null-node ·
    // 4 pk-node · 5 shrink-workflow · 6 not-null-workflow · 7 pk-workflow · 8·9 fk 다시 걸기
    private static final int SHRINK_CHANGESETS = 10;

    @Test
    void nodeShrinkStoppedAfterDroppingItsIndex() throws Exception {
        assertResumes("shrink_resume_node_index", 2,
                "DROP INDEX idx_quvi_node_workflow_id");
    }

    @Test
    void nodeShrinkStoppedAfterReTypingNodeIdWhichClearedNotNull() throws Exception {
        // MSSQL 의 ALTER COLUMN 은 NOT NULL 을 푼다 — 그 column 엔 PK 를 다시 걸 수 없다
        assertResumes("shrink_resume_node_retype", 2,
                "DROP INDEX idx_quvi_node_workflow_id",
                "ALTER TABLE quvi_node DROP PRIMARY KEY",
                "ALTER TABLE quvi_node ALTER COLUMN node_id SET DATA TYPE VARCHAR(255)",
                "ALTER TABLE quvi_node ALTER COLUMN node_id SET NULL");
    }

    @Test
    void nodePkStoppedAfterAddingThePrimaryKey() throws Exception {
        assertResumes("shrink_resume_node_pk", 4,
                "ALTER TABLE quvi_node ADD CONSTRAINT pk_quvi_node PRIMARY KEY (node_id)");
    }

    @Test
    void workflowShrinkStoppedAfterDroppingItsFirstIndex() throws Exception {
        assertResumes("shrink_resume_workflow_index", 5,
                "DROP INDEX idx_quvi_workflow_status_start");
    }

    @Test
    void workflowShrinkStoppedBeforeRestoringTheStatusDefault() throws Exception {
        assertResumes("shrink_resume_workflow_retype", 5,
                "DROP INDEX idx_quvi_workflow_status_start",
                "DROP INDEX idx_quvi_workflow_owner_instance_workflow_status",
                "ALTER TABLE quvi_workflow DROP PRIMARY KEY",
                "ALTER TABLE quvi_workflow ALTER COLUMN workflow_id SET DATA TYPE VARCHAR(255)",
                "ALTER TABLE quvi_workflow ALTER COLUMN workflow_id SET NULL",
                "ALTER TABLE quvi_workflow ALTER COLUMN workflow_status DROP DEFAULT",
                "ALTER TABLE quvi_workflow ALTER COLUMN workflow_status SET DATA TYPE VARCHAR(50)");
    }

    @Test
    void workflowPkStoppedBeforeItsLastIndex() throws Exception {
        assertResumes("shrink_resume_workflow_pk", 7,
                "ALTER TABLE quvi_workflow ADD CONSTRAINT pk_quvi_workflow PRIMARY KEY (workflow_id)",
                "CREATE INDEX idx_quvi_workflow_workflow_status_workflow_start "
                        + "ON quvi_workflow (workflow_status, workflow_start)");
    }

    @Test
    void appliedDeploymentIsLeftAsItIs() throws Exception {
        try (Connection conn = freshDatabase("shrink_resume_applied")) {
            createPreShrinkShape(conn);
            apply(conn, RESUME);
            apply(conn, SHRINK);
            List<String> before = schemaObjects(conn);

            apply(conn, RESUME);
            apply(conn, SHRINK);

            assertThat(schemaObjects(conn)).isEqualTo(before);
            assertShrunk(conn);
        }
    }

    // ===== helpers =====

    /**
     * 앞 changeset {@code appliedBefore} 개를 적용하고 다음 changeset 의 앞 문장만 손으로 실행한 모양에서,
     * v2.18.1 만 다시 돌리면 멈추고 v2.18.5 를 먼저 돌리면 끝까지 가는지 본다.
     */
    private static void assertResumes(String db, int appliedBefore, String... stoppedMidway) throws Exception {
        try (Connection conn = freshDatabase(db)) {
            createPreShrinkShape(conn);
            // 첫 기동: master 순서대로 v2.18.5 가 먼저 MARK_RAN 으로 지나간 뒤 v2.18.1 이 멈춘다
            apply(conn, RESUME);
            applyFirst(conn, SHRINK, appliedBefore);
            for (String sql : stoppedMidway) {
                exec(conn, sql);
            }

            assertThatThrownBy(() -> apply(conn, SHRINK),
                    "되돌리지 않으면 멈춘 changeset 의 첫 문장이 다시 실패한다 — 이 모양이 실제 장애다");

            assertThatCode(() -> {
                apply(conn, RESUME);
                apply(conn, SHRINK);
            }).doesNotThrowAnyException();
            assertShrunk(conn);
        }
    }

    private static void assertShrunk(Connection conn) throws Exception {
        assertThat(rows(conn, "SELECT COUNT(*) FROM databasechangelog WHERE filename = '" + SHRINK + "'"))
                .containsExactly(String.valueOf(SHRINK_CHANGESETS));
        assertThat(rows(conn, "SELECT LOWER(table_name) FROM information_schema.table_constraints "
                + "WHERE constraint_type = 'PRIMARY KEY' AND LOWER(table_name) IN ('quvi_node', 'quvi_workflow') "
                + "ORDER BY 1"))
                .containsExactly("quvi_node", "quvi_workflow");
        assertThat(rows(conn, "SELECT LOWER(index_name) FROM information_schema.indexes "
                + "WHERE LOWER(table_name) IN ('quvi_node', 'quvi_workflow') AND index_type_name <> 'PRIMARY KEY' "
                + "AND LOWER(index_name) LIKE 'idx_%' ORDER BY 1"))
                .containsExactly("idx_quvi_node_workflow_id",
                        "idx_quvi_workflow_owner_instance_workflow_status",
                        "idx_quvi_workflow_workflow_status_workflow_start");
        assertThat(rows(conn, "SELECT LOWER(column_name) || ':' || character_maximum_length || ':' || is_nullable "
                + "FROM information_schema.columns WHERE LOWER(table_name) IN ('quvi_node', 'quvi_workflow') "
                + "AND LOWER(column_name) IN ('node_id', 'workflow_id', 'workflow_status') "
                + "ORDER BY LOWER(table_name), 1"))
                .containsExactly("node_id:255:NO", "workflow_id:255:NO",
                        "workflow_id:255:NO", "workflow_status:50:YES");
    }

    private static List<String> schemaObjects(Connection conn) throws Exception {
        List<String> out = new ArrayList<>(rows(conn, "SELECT LOWER(index_name) FROM information_schema.indexes "
                + "WHERE LOWER(table_name) IN ('quvi_node', 'quvi_workflow', 'quvi_generation') ORDER BY 1"));
        out.addAll(rows(conn, "SELECT LOWER(constraint_name) FROM information_schema.table_constraints "
                + "WHERE LOWER(table_name) IN ('quvi_node', 'quvi_workflow', 'quvi_generation') ORDER BY 1"));
        return out;
    }

    /** v2.18.1 직전 배포의 모양 — 4000 짜리 id 와 그 위의 PK·index·FK, 옛 이름 그대로. */
    private static void createPreShrinkShape(Connection conn) throws Exception {
        exec(conn, "CREATE TABLE quvi_workflow (workflow_id VARCHAR(4000) NOT NULL, "
                + "workflow_status VARCHAR(4000) DEFAULT 'active', workflow_start TIMESTAMP, "
                + "owner_instance VARCHAR(255), PRIMARY KEY (workflow_id))");
        exec(conn, "CREATE INDEX idx_quvi_workflow_status_start ON quvi_workflow (workflow_status, workflow_start)");
        exec(conn, "CREATE INDEX idx_quvi_workflow_owner_instance_workflow_status "
                + "ON quvi_workflow (owner_instance, workflow_status)");
        exec(conn, "CREATE TABLE quvi_node (node_id VARCHAR(4000) NOT NULL, workflow_id VARCHAR(4000) NOT NULL, "
                + "PRIMARY KEY (node_id))");
        exec(conn, "CREATE INDEX idx_quvi_node_workflow_id ON quvi_node (workflow_id)");
        exec(conn, "ALTER TABLE quvi_node ADD CONSTRAINT fk_quvi_node_workflow "
                + "FOREIGN KEY (workflow_id) REFERENCES quvi_workflow (workflow_id)");
        exec(conn, "CREATE TABLE quvi_generation (id BIGINT NOT NULL PRIMARY KEY, node_id VARCHAR(255))");
        exec(conn, "ALTER TABLE quvi_generation ADD CONSTRAINT fk2qnq3hsa10jp74npnyhoxtton "
                + "FOREIGN KEY (node_id) REFERENCES quvi_node (node_id)");
        exec(conn, "INSERT INTO quvi_workflow (workflow_id, workflow_status) VALUES ('w-1', 'completed')");
        exec(conn, "INSERT INTO quvi_node (node_id, workflow_id) VALUES ('n-1', 'w-1')");
        exec(conn, "INSERT INTO quvi_generation (id, node_id) VALUES (1, 'n-1')");
    }

    private static Connection freshDatabase(String name) throws Exception {
        return DriverManager.getConnection(
                "jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=-1;MODE=PostgreSQL", "sa", "");
    }

    private static void apply(Connection conn, String changelog) throws Exception {
        applyFirst(conn, changelog, -1);
    }

    /** 같은 커넥션에 여러 번 불린다 — 호출마다 Database 가 새로 만들어져 락 장부가 이어지지 않으므로 먼저 푼다. */
    private static void applyFirst(Connection conn, String changelog, int count) throws Exception {
        Database database = DatabaseFactory.getInstance()
                .findCorrectDatabaseImplementation(new JdbcConnection(conn));
        LiquibaseApply.serialized(() -> {
            LockServiceFactory.getInstance().getLockService(database).forceReleaseLock();
            Liquibase liquibase = new Liquibase(changelog, new ClassLoaderResourceAccessor(), database);
            if (count < 0) {
                liquibase.update("");
            } else if (count > 0) {
                liquibase.update(count, "");
            }
        });
    }

    private static void exec(Connection conn, String sql) throws Exception {
        try (Statement st = conn.createStatement()) {
            st.execute(sql);
        }
    }

    private static List<String> rows(Connection conn, String sql) throws Exception {
        List<String> out = new ArrayList<>();
        try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                out.add(rs.getString(1));
            }
        }
        return out;
    }
}
