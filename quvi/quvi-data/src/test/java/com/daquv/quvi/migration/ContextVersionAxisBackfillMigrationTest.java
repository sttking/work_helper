package com.daquv.quvi.migration;

import liquibase.database.core.H2Database;
import liquibase.database.jvm.JdbcConnection;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: boundary — 전역 context 행을 version 축으로 옮기는 일회성 마이그레이션을 실제 JDBC 에 태운다.
 *
 * <p>이 코드에는 두 번째 기회가 없다. 옮기면서 원본을 지우고 배포당 한 번만 도니, 틀리면 되돌릴 값이
 * 남지 않는다. 그런데 <b>다른 어떤 테스트도 이것을 데이터와 함께 돌리지 않는다</b> — 스키마 테스트도
 * dialect IT 도 빈 DB 에 changelog 를 적용하므로 거기서는 옮길 행이 없어 no-op 이다. 게다가 같은
 * changelog 가 끝까지 돌고 나면 {@code version_id} 가 NOT NULL 이라 이관 <b>전</b> 상태를 만들 수조차
 * 없다. 그래서 옛 스키마를 직접 세우고 SQL 을 태운다.
 *
 * <p>잠그는 계약:
 * <ul>
 *   <li>전역 행이 <b>모든</b> 대상 version 으로 복제된다 — active main 만 채우면 과거 커밋으로 되돌릴 때
 *       그 version 이 prompt 0 건으로 태어난다.</li>
 *   <li>Branch 에는 <b>오버레이 값</b>이 실린다 — 전역 값을 그대로 복사하면 작업자가 Branch 에서 한
 *       편집이 지워진다.</li>
 *   <li>본문(text_store)과 pipeline type 링크가 따라온다.</li>
 *   <li>원본 전역 행과 그 부속이 사라진다 — 남으면 뒤따르는 NOT NULL 이 걸리지 않는다. 부속에는
 *       오버레이 행도 든다: 그 표를 걷는 changeset 이 이 뒤라 여기서는 아직 main 을 FK 로 문다.</li>
 *   <li>개인 소유 규칙은 손대지 않는다 — 축 밖이라 {@code version_id} 가 NULL 인 것이 정상이다.</li>
 *   <li>대상 version 이 없으면 아무것도 지우지 않는다 — 그때 전역 행이 유일한 사본이다.</li>
 *   <li>재실행해도 결과가 같다.</li>
 *   <li>SQL 문장 수가 <b>행 수 × version 수</b> 로 붇지 않는다 — 대상 version 은 universe 마다의 main 커밋
 *       이력 전체라 수백이 되고, {@code version_id} 색인은 이 changeset 뒤에 생긴다.</li>
 * </ul>
 */
@DisplayName("context 전역 행 → version 축 이관")
class ContextVersionAxisBackfillMigrationTest {

    private static final long MERGED_MAIN = 101L;
    private static final long ACTIVE_MAIN = 102L;
    private static final long LIVE_BRANCH = 103L;
    private static final long CLOSED_BRANCH = 104L;

    private Connection connection;

    @BeforeEach
    void setUp() throws Exception {
        connection = DriverManager.getConnection(
                "jdbc:h2:mem:context-version-axis;DB_CLOSE_DELAY=-1;MODE=PostgreSQL;"
                        + "DATABASE_TO_LOWER=TRUE", "sa", "");
        try (Statement st = connection.createStatement()) {
            for (String t : new String[]{"prompt_main", "tool_main", "response_format_main",
                    "agent_custom_context"}) {
                st.execute("CREATE SEQUENCE seq_quvi_" + t + " START WITH 1000 INCREMENT BY 1");
            }
            st.execute("CREATE TABLE quvi_layer_version (version_id BIGINT PRIMARY KEY,"
                    + " universe_id BIGINT NOT NULL, version INT NOT NULL,"
                    + " branch_name VARCHAR(200) NOT NULL, status VARCHAR(20) NOT NULL)");
            st.execute("CREATE TABLE quvi_text_store (entity_type VARCHAR(30) NOT NULL,"
                    + " entity_id VARCHAR(255) NOT NULL, field_name VARCHAR(30) NOT NULL,"
                    + " seq INT NOT NULL, content VARCHAR(4000),"
                    + " PRIMARY KEY (entity_type, entity_id, field_name, seq))");

            st.execute("CREATE TABLE quvi_prompt_main ("
                    + "id BIGINT DEFAULT NEXT VALUE FOR seq_quvi_prompt_main PRIMARY KEY,"
                    + " prompt_name VARCHAR(255) NOT NULL, description VARCHAR(500) NOT NULL,"
                    + " status VARCHAR(20) NOT NULL, created_at TIMESTAMP, updated_at TIMESTAMP,"
                    + " version_id BIGINT)");
            st.execute("CREATE TABLE quvi_prompt_branch (id BIGINT PRIMARY KEY,"
                    + " main_id BIGINT NOT NULL, version_id BIGINT NOT NULL)");
            st.execute("CREATE TABLE quvi_prompt_pipeline_type ("
                    + "prompt_id BIGINT NOT NULL, pipeline_type VARCHAR(32) NOT NULL)");

            st.execute("CREATE TABLE quvi_tool_main ("
                    + "id BIGINT DEFAULT NEXT VALUE FOR seq_quvi_tool_main PRIMARY KEY,"
                    + " tool_name VARCHAR(100) NOT NULL, description VARCHAR(4000),"
                    + " parameters VARCHAR(4000), status VARCHAR(20) NOT NULL,"
                    + " created_at TIMESTAMP, updated_at TIMESTAMP, version_id BIGINT)");
            st.execute("CREATE TABLE quvi_tool_branch (id BIGINT PRIMARY KEY,"
                    + " main_id BIGINT NOT NULL, version_id BIGINT NOT NULL,"
                    + " description VARCHAR(4000), parameters VARCHAR(4000))");
            st.execute("CREATE TABLE quvi_tool_pipeline_type ("
                    + "tool_id BIGINT NOT NULL, pipeline_type VARCHAR(32) NOT NULL)");

            st.execute("CREATE TABLE quvi_response_format_main ("
                    + "id BIGINT DEFAULT NEXT VALUE FOR seq_quvi_response_format_main PRIMARY KEY,"
                    + " format_name VARCHAR(100) NOT NULL, description VARCHAR(4000),"
                    + " schema VARCHAR(4000), status VARCHAR(20) NOT NULL,"
                    + " created_at TIMESTAMP, updated_at TIMESTAMP, version_id BIGINT)");
            st.execute("CREATE TABLE quvi_response_format_branch (id BIGINT PRIMARY KEY,"
                    + " main_id BIGINT NOT NULL, version_id BIGINT NOT NULL,"
                    + " description VARCHAR(4000), schema VARCHAR(4000))");
            st.execute("CREATE TABLE quvi_response_format_pipeline_type ("
                    + "response_format_id BIGINT NOT NULL, pipeline_type VARCHAR(32) NOT NULL)");

            st.execute("CREATE TABLE quvi_agent_custom_context ("
                    + "id BIGINT DEFAULT NEXT VALUE FOR seq_quvi_agent_custom_context PRIMARY KEY,"
                    + " owner_type VARCHAR(20) NOT NULL, owner_key VARCHAR(100) NOT NULL,"
                    + " kind VARCHAR(20) NOT NULL, scope VARCHAR(20) NOT NULL,"
                    + " title VARCHAR(200) NOT NULL, description VARCHAR(500), priority INT NOT NULL,"
                    + " status VARCHAR(20) NOT NULL, created_by VARCHAR(100),"
                    + " created_at TIMESTAMP NOT NULL, updated_at TIMESTAMP, version_id BIGINT)");
            st.execute("CREATE TABLE quvi_agent_custom_context_branch (id BIGINT PRIMARY KEY,"
                    + " main_id BIGINT NOT NULL, version_id BIGINT NOT NULL,"
                    + " status VARCHAR(20) NOT NULL, description VARCHAR(500))");

            // 오버레이 → main FK. 2026-08-20 prod 배포가 여기서 섰다 — 마이그레이션이 오버레이 행을
            // 안 지운 채 main 을 지워 fk_quvi_prompt_branch_main 위반. FK 없이 세우면 재현이 안 된다.
            for (String t : new String[]{"prompt", "tool", "response_format"}) {
                st.execute("ALTER TABLE quvi_" + t + "_branch ADD CONSTRAINT fk_quvi_" + t
                        + "_branch_main FOREIGN KEY (main_id) REFERENCES quvi_" + t + "_main (id)");
            }
            st.execute("ALTER TABLE quvi_agent_custom_context_branch"
                    + " ADD CONSTRAINT fk_quvi_agent_custom_context_branch_main_id"
                    + " FOREIGN KEY (main_id) REFERENCES quvi_agent_custom_context (id)");
        }
    }

    @AfterEach
    void tearDown() throws Exception {
        try (Statement st = connection.createStatement()) {
            st.execute("DROP ALL OBJECTS");
        }
        connection.close();
    }

    @Test
    @DisplayName("모든 main 커밋과 살아 있는 Branch 로 펼치고, 원본은 절단한다")
    void spreadsAcrossVersions_thenRetiresSources() throws Exception {
        seedVersions();
        seedGlobalRows();
        // Branch 는 전역 값이 아니라 자기 오버레이 값을 받아야 한다.
        exec("INSERT INTO quvi_prompt_branch (id, main_id, version_id) VALUES (1, 1, " + LIVE_BRANCH + ")");
        exec("INSERT INTO quvi_text_store (entity_type, entity_id, field_name, seq, content)"
                + " VALUES ('PROMPT_BRANCH', '1', 'content', 0, 'Branch 에서 고친 본문')");
        exec("INSERT INTO quvi_tool_branch (id, main_id, version_id, description, parameters)"
                + " VALUES (1, 2, " + LIVE_BRANCH + ", 'Branch 설명', '{\"branch\":true}')");

        run();

        for (long v : new long[]{MERGED_MAIN, ACTIVE_MAIN}) {
            assertThat(text("PROMPT_MAIN", promptIdAt(v), "content"))
                    .as("versionId=%s 의 prompt 본문", v).isEqualTo("전역 본문");
            assertThat(one("SELECT description FROM quvi_tool_main WHERE version_id = " + v))
                    .isEqualTo("전역 도구 설명");
            assertThat(count("SELECT COUNT(*) FROM quvi_prompt_pipeline_type p"
                    + " JOIN quvi_prompt_main m ON m.id = p.prompt_id WHERE m.version_id = " + v))
                    .as("pipeline type 링크가 따라와야 한다").isEqualTo(1);
        }

        assertThat(text("PROMPT_MAIN", promptIdAt(LIVE_BRANCH), "content"))
                .as("Branch 에는 오버레이 값이 실려야 한다 — 전역 값을 덮으면 작업본이 지워진다")
                .isEqualTo("Branch 에서 고친 본문");
        assertThat(one("SELECT description FROM quvi_tool_main WHERE version_id = " + LIVE_BRANCH))
                .isEqualTo("Branch 설명");

        assertThat(count("SELECT COUNT(*) FROM quvi_prompt_main WHERE version_id = " + CLOSED_BRANCH))
                .as("닫힌 Branch 는 대상이 아니다 — 그 작업본은 이미 버려졌다").isZero();

        assertThat(count("SELECT COUNT(*) FROM quvi_prompt_main WHERE version_id IS NULL")).isZero();
        assertThat(count("SELECT COUNT(*) FROM quvi_tool_main WHERE version_id IS NULL")).isZero();
        assertThat(count("SELECT COUNT(*) FROM quvi_response_format_main WHERE version_id IS NULL"))
                .isZero();
        assertThat(text("PROMPT_MAIN", 1L, "content"))
                .as("원본 본문도 함께 걷혀야 한다").isNull();
        assertThat(count("SELECT COUNT(*) FROM quvi_prompt_pipeline_type WHERE prompt_id = 1"))
                .as("원본의 pipeline type 링크도 함께 걷혀야 한다").isZero();

        assertThat(count("SELECT COUNT(*) FROM quvi_agent_custom_context"
                + " WHERE owner_type = 'GLOBAL' AND version_id IS NULL")).isZero();
        assertThat(count("SELECT COUNT(*) FROM quvi_agent_custom_context"
                + " WHERE owner_type = 'USER' AND version_id IS NULL"))
                .as("개인 규칙은 축 밖이라 손대지 않는다").isEqualTo(1);
    }

    @Test
    @DisplayName("대상 version 이 없으면 원본을 지우지 않는다")
    void withoutAnyVersion_leavesSourcesAlone() throws Exception {
        seedGlobalRows();

        run();

        assertThat(count("SELECT COUNT(*) FROM quvi_prompt_main WHERE version_id IS NULL"))
                .as("옮길 자리가 없으면 원본이 유일한 사본이다 — 지우면 데이터를 잃는다").isEqualTo(1);
        assertThat(text("PROMPT_MAIN", 1L, "content")).isEqualTo("전역 본문");
    }

    @Test
    @DisplayName("재실행해도 결과가 같다")
    void isIdempotent() throws Exception {
        seedVersions();
        seedGlobalRows();

        run();
        long afterFirst = count("SELECT COUNT(*) FROM quvi_prompt_main");
        run();

        assertThat(count("SELECT COUNT(*) FROM quvi_prompt_main")).isEqualTo(afterFirst);
    }

    @Test
    @DisplayName("문장 수가 행 수 × version 수로 붇지 않는다")
    void doesNotFireOneStatementPerRowPerVersion() throws Exception {
        // 2026-08-20 prod 배포가 여기서 분 단위로 늘어졌다 — version 당 prompt 하나씩 5 방을 쐈고,
        // 그 조회가 전부 색인 없는 full scan 이라 비용이 version 수의 제곱으로 붙었다.
        int versions = 10;
        int prompts = 20;
        for (int v = 0; v < versions; v++) {
            exec("INSERT INTO quvi_layer_version VALUES (" + (200 + v) + ", 1, " + (v + 1)
                    + ", 'main', 'MERGED')");
        }
        for (int p = 0; p < prompts; p++) {
            exec("INSERT INTO quvi_prompt_main (id, prompt_name, description, status)"
                    + " VALUES (" + (300 + p) + ", 'p" + p + "', 'default', 'ACTIVE')");
            exec("INSERT INTO quvi_text_store (entity_type, entity_id, field_name, seq, content)"
                    + " VALUES ('PROMPT_MAIN', '" + (300 + p) + "', 'content', 0, '본문')");
        }

        AtomicInteger statements = new AtomicInteger();
        run(counting(connection, statements));

        assertThat(count("SELECT COUNT(*) FROM quvi_prompt_main WHERE version_id IS NOT NULL"))
                .as("먼저 실제로 다 옮겼는지 확인한다 — 아무것도 안 하면 문장 수도 0 이다")
                .isEqualTo((long) versions * prompts);
        assertThat(statements.get())
                .as("version 당 상수 방이어야 한다 — 행마다 쏘면 여기의 몇 배가 된다")
                .isLessThan(versions * prompts);
    }

    // ===== fixture =====

    private void seedVersions() throws Exception {
        exec("INSERT INTO quvi_layer_version VALUES (" + MERGED_MAIN + ", 1, 1, 'main', 'MERGED')");
        exec("INSERT INTO quvi_layer_version VALUES (" + ACTIVE_MAIN + ", 1, 2, 'main', 'ACTIVE')");
        exec("INSERT INTO quvi_layer_version VALUES (" + LIVE_BRANCH + ", 1, 1, 'work', 'ACTIVE')");
        exec("INSERT INTO quvi_layer_version VALUES (" + CLOSED_BRANCH + ", 1, 1, 'dead', 'CLOSED')");
    }

    private void seedGlobalRows() throws Exception {
        exec("INSERT INTO quvi_prompt_main (id, prompt_name, description, status)"
                + " VALUES (1, 'schema_linking', 'default', 'ACTIVE')");
        exec("INSERT INTO quvi_text_store (entity_type, entity_id, field_name, seq, content)"
                + " VALUES ('PROMPT_MAIN', '1', 'content', 0, '전역 본문')");
        exec("INSERT INTO quvi_prompt_pipeline_type VALUES (1, 'NL2SQL')");

        exec("INSERT INTO quvi_tool_main (id, tool_name, description, parameters, status)"
                + " VALUES (2, 'GetTable', '전역 도구 설명', '{}', 'ACTIVE')");
        exec("INSERT INTO quvi_response_format_main (id, format_name, description, schema, status)"
                + " VALUES (3, 'metadata_label', '설명', '{}', 'ACTIVE')");

        exec("INSERT INTO quvi_agent_custom_context (id, owner_type, owner_key, kind, scope, title,"
                + " priority, status, created_at) VALUES (4, 'GLOBAL', '*', 'MEMORY', 'STRATEGY',"
                + " '전략', 0, 'ACTIVE', CURRENT_TIMESTAMP)");
        exec("INSERT INTO quvi_text_store (entity_type, entity_id, field_name, seq, content)"
                + " VALUES ('AGENT_CUSTOM_CONTEXT', '4', 'body', 0, '전략 본문')");
        exec("INSERT INTO quvi_agent_custom_context (id, owner_type, owner_key, kind, scope, title,"
                + " priority, status, created_at) VALUES (5, 'USER', 'kim', 'MEMORY', 'PRESENTATION',"
                + " '내 표기', 0, 'ACTIVE', CURRENT_TIMESTAMP)");
    }

    private void run() throws Exception {
        run(connection);
    }

    private void run(Connection target) throws Exception {
        H2Database database = new H2Database();
        database.setConnection(new JdbcConnection(target));
        new ContextVersionAxisBackfillMigration().execute(database);
    }

    /** 마이그레이션이 실제로 연 문장 수를 센다 — 라운드트립이 비용이라 행 수가 아니라 문장 수를 본다. */
    private static Connection counting(Connection target, AtomicInteger statements) {
        return (Connection) Proxy.newProxyInstance(
                Connection.class.getClassLoader(), new Class<?>[]{Connection.class},
                (proxy, method, args) -> {
                    if (method.getName().startsWith("prepareStatement")
                            || method.getName().equals("createStatement")) {
                        statements.incrementAndGet();
                    }
                    return method.invoke(target, args);
                });
    }

    // ===== 조회 =====

    private void exec(String sql) throws Exception {
        try (Statement st = connection.createStatement()) {
            st.executeUpdate(sql);
        }
    }

    private long count(String sql) throws Exception {
        try (Statement st = connection.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            return rs.next() ? rs.getLong(1) : -1;
        }
    }

    private String one(String sql) throws Exception {
        try (Statement st = connection.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            return rs.next() ? rs.getString(1) : null;
        }
    }

    private Long promptIdAt(long versionId) throws Exception {
        String id = one("SELECT id FROM quvi_prompt_main WHERE version_id = " + versionId);
        return id == null ? null : Long.valueOf(id);
    }

    private String text(String entityType, Long entityId, String field) throws Exception {
        if (entityId == null) return null;
        return one("SELECT content FROM quvi_text_store WHERE entity_type = '" + entityType
                + "' AND entity_id = '" + entityId + "' AND field_name = '" + field + "'");
    }
}
