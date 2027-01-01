package com.daquv.quvi.migration;

import com.daquv.quvi.fixture.LiquibaseApply;
import com.daquv.quvi.service.document.DocumentKey;
import com.daquv.quvi.service.document.DocumentQuerySql;
import liquibase.Liquibase;
import liquibase.database.Database;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.lockservice.LockServiceFactory;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Test;

import java.math.BigInteger;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 비정형 지정을 문서 문장으로 옮겨도 기존 원천은 <b>같은 원천</b>이다.
 *
 * <p>잠그는 주장:
 * <ul>
 *   <li>원천의 id·이름·checksum 이 그대로이고 좌표만 새 문장의 Document Key 로 바뀐다 — 그래야 그 위의 note 가
 *       근거를 잃지 않는다.</li>
 *   <li>옮긴 문장이 옛 열거와 같은 문서 집합을 낸다 — 산문이 빈 행은 여전히 문서가 아니다.</li>
 *   <li>읽기 실패로 은퇴했던 원천은 되살아난다 — 읽기 실패는 더 이상 은퇴 사유가 아니다.</li>
 *   <li>모든 version 에서 산문 컬럼 지정이 사라지고 그 컬럼은 질의 표면에서 가려진 채로 남는다.</li>
 *   <li>이 빌드가 모르는 연결 종류는 못 푼 소스로 다룬다 — 그 원천은 은퇴로 남고 업그레이드는 끝까지 간다.</li>
 *   <li>운영자가 적은 행 키·갱신 시각 컬럼이 식별자를 벗어날 수 있는 값이면 문장으로 조립하지 않는다 — 그 원천은
 *       은퇴로 남고 업그레이드는 끝까지 간다.</li>
 * </ul>
 *
 * <p>master 전체가 아니라 이 version 파일만 적용한다 — 옛 형상은 손으로 세운다.
 */
class UnstructuredDesignationMigrationKeepsOriginsTest {

    private static final String CHANGELOG = "db/changelog/v2.12.5/db.changelog-v2.12.5.xml";

    @Test
    void existingOriginsStayTheSameOrigins_andTheMovedQueryYieldsTheSameDocuments() throws Exception {
        try (Connection conn = DriverManager.getConnection(
                "jdbc:h2:mem:unstructured_to_document_query;DB_CLOSE_DELAY=-1;MODE=PostgreSQL", "sa", "")) {
            createShape(conn);
            exec(conn, "INSERT INTO quvi_universe VALUES (1)");
            exec(conn, "INSERT INTO quvi_db_connections VALUES (10, 'POSTGRESQL', 'JDBC', 'probedb')");
            exec(conn, "INSERT INTO quvi_universe_source VALUES (100, 1, 'DB', 10)");
            exec(conn, "INSERT INTO quvi_layer_version VALUES (1000, 1, 'main', 'ACTIVE'), (1001, 1, 'feature', 'ACTIVE')");
            exec(conn, "INSERT INTO quvi_semantic_model VALUES "
                    + "(5, 1000, 100, NULL, 'memo', '고객 메모', 'id', 'updated_at'), "
                    + "(5, 1001, 100, NULL, 'memo', '고객 메모', 'id', 'updated_at')");
            exec(conn, "INSERT INTO quvi_semantic_element VALUES "
                    + "(50, 1000, 5, 'UNSTRUCTURED', 'body', 'curator'), "
                    + "(51, 1000, 5, 'INCLUDED', 'id', NULL), "
                    + "(50, 1001, 5, 'UNSTRUCTURED', 'body', 'curator')");
            exec(conn, "INSERT INTO quvi_origin VALUES "
                    + "(7, 1, 'memo.body#1.md', 'DB_COLUMN', "
                    + "'{\"universeId\":1,\"universeSourceId\":100,\"tableName\":\"memo\",\"columnName\":\"body\","
                    + "\"rowKey\":[{\"column\":\"id\",\"value\":1}]}', 'hash-1', NULL, NULL, 0), "
                    + "(8, 1, 'memo.body#3.md', 'DB_COLUMN', "
                    + "'{\"universeId\":1,\"universeSourceId\":100,\"tableName\":\"memo\",\"columnName\":\"body\","
                    + "\"rowKey\":[{\"column\":\"id\",\"value\":3}]}', 'hash-3', CURRENT_TIMESTAMP, 'UNREADABLE', 0)");
            // 고객 표 — 산문이 빈 행(2)은 옛 열거에서 문서가 아니었다.
            exec(conn, "CREATE TABLE \"memo\" (\"id\" INT, \"body\" VARCHAR(200), \"updated_at\" TIMESTAMP)");
            exec(conn, "INSERT INTO \"memo\" VALUES (1, 'a', CURRENT_TIMESTAMP), (2, NULL, CURRENT_TIMESTAMP),"
                    + " (3, 'c', CURRENT_TIMESTAMP)");

            apply(conn);

            assertThat(rows(conn, "SELECT origin_id || ':' || name || ':' || raw_hash || ':' || source_type"
                    + " FROM quvi_origin ORDER BY origin_id"))
                    .as("id·이름·checksum 이 바뀌면 그 위의 note 는 다른 원천을 딛는다")
                    .containsExactly("7:memo.body#1.md:hash-1:DOCUMENT_QUERY", "8:memo.body#3.md:hash-3:DOCUMENT_QUERY");

            long queryId = Long.parseLong(rows(conn, "SELECT id FROM quvi_document_query").get(0));
            DocumentKey first = DocumentKey.parse(rows(conn, "SELECT source_ref FROM quvi_origin WHERE origin_id = 7").get(0));
            assertThat(first.queryRef()).isEqualTo(queryId);
            assertThat(first.identityKey()).isEqualTo(DocumentKey.identityKey(queryId, List.of(BigInteger.ONE)));

            assertThat(rows(conn, "SELECT COALESCE(retired_reason, 'active') FROM quvi_origin WHERE origin_id = 8"))
                    .as("읽기 실패는 소멸이 아니다 — 그 사유로 빠진 원천은 돌아온다")
                    .containsExactly("active");

            String sql = rows(conn, "SELECT content FROM quvi_text_store WHERE entity_type = 'DOCUMENT_QUERY'"
                    + " AND entity_id = '" + queryId + "' ORDER BY seq").get(0);
            assertThat(rows(conn, DocumentQuerySql.enumerate(List.of("doc_key"), true).around(sql)))
                    .as("옮긴 문장이 옛 열거와 다른 문서를 내면 원천이 은퇴하거나 엉뚱한 원천이 선다")
                    .containsExactly("1", "3");
            assertThat(rows(conn, "SELECT key_columns || ':' || has_updated_at FROM quvi_document_query"))
                    .containsExactly("doc_key:1");

            assertThat(rows(conn, "SELECT COUNT(*) FROM quvi_semantic_element WHERE element_type = 'UNSTRUCTURED'"))
                    .as("Branch 에 남은 한 줄도 enum 에서 사라진 값이라 읽는 순간 터진다")
                    .containsExactly("0");
            assertThat(rows(conn, "SELECT element_type FROM quvi_semantic_element WHERE column_name = 'body'"))
                    .containsOnly("EXCLUDED");
            assertThat(columnExists(conn, "QUVI_SEMANTIC_MODEL", "UNSTRUCTURED_ROW_KEY_COLUMNS")).isFalse();
            assertThat(columnExists(conn, "QUVI_SEMANTIC_ELEMENT", "UNSTRUCTURED_OPERATOR_USER_ID")).isFalse();
        }
    }

    @Test
    void connectionWithDbTypeUnknownToThisBuild_leavesOriginRetired_insteadOfFailingTheUpgrade() throws Exception {
        try (Connection conn = DriverManager.getConnection(
                "jdbc:h2:mem:unstructured_to_document_query_unknown_db_type;DB_CLOSE_DELAY=-1;MODE=PostgreSQL", "sa", "")) {
            createShape(conn);
            exec(conn, "INSERT INTO quvi_universe VALUES (1)");
            exec(conn, "INSERT INTO quvi_db_connections VALUES (10, 'NO_SUCH_DB', 'NO_SUCH_KIND', 'probedb')");
            exec(conn, "INSERT INTO quvi_universe_source VALUES (100, 1, 'DB', 10)");
            exec(conn, "INSERT INTO quvi_layer_version VALUES (1000, 1, 'main', 'ACTIVE')");
            exec(conn, "INSERT INTO quvi_semantic_model VALUES (5, 1000, 100, NULL, 'memo', NULL, 'id', NULL)");
            exec(conn, "INSERT INTO quvi_semantic_element VALUES (50, 1000, 5, 'UNSTRUCTURED', 'body', NULL)");
            exec(conn, "INSERT INTO quvi_origin VALUES "
                    + "(7, 1, 'memo.body#1.md', 'DB_COLUMN', "
                    + "'{\"universeId\":1,\"universeSourceId\":100,\"tableName\":\"memo\",\"columnName\":\"body\","
                    + "\"rowKey\":[{\"column\":\"id\",\"value\":1}]}', 'hash-1', NULL, NULL, 0)");

            apply(conn);

            assertThat(rows(conn, "SELECT COUNT(*) FROM quvi_document_query")).containsExactly("0");
            assertThat(rows(conn, "SELECT source_type || ':' || retired_reason FROM quvi_origin WHERE origin_id = 7"))
                    .as("못 푼 연결의 원천은 가리킬 문장 없이 은퇴로 남는다 — 연결 하나가 기동을 막지 않는다")
                    .containsExactly("DOCUMENT_QUERY:UNDESIGNATED");
            assertThat(rows(conn, "SELECT element_type FROM quvi_semantic_element")).containsOnly("EXCLUDED");
        }
    }

    @Test
    void rowKeyThatWouldEscapeTheQuotedIdentifier_isNotAssembledIntoTheQuery() throws Exception {
        try (Connection conn = DriverManager.getConnection(
                "jdbc:h2:mem:unstructured_to_document_query_unsafe_key;DB_CLOSE_DELAY=-1;MODE=PostgreSQL", "sa", "")) {
            createShape(conn);
            exec(conn, "INSERT INTO quvi_universe VALUES (1)");
            exec(conn, "INSERT INTO quvi_db_connections VALUES (10, 'POSTGRESQL', 'JDBC', 'probedb')");
            exec(conn, "INSERT INTO quvi_universe_source VALUES (100, 1, 'DB', 10)");
            exec(conn, "INSERT INTO quvi_layer_version VALUES (1000, 1, 'main', 'ACTIVE')");
            exec(conn, "INSERT INTO quvi_semantic_model VALUES "
                    + "(5, 1000, 100, NULL, 'memo', NULL, 'id\" AS doc_key, (SELECT 1) AS \"x', NULL), "
                    + "(6, 1000, 100, NULL, '메모', NULL, '번호', '갱신\"; DROP TABLE t; --')");
            exec(conn, "INSERT INTO quvi_semantic_element VALUES "
                    + "(50, 1000, 5, 'UNSTRUCTURED', 'body', NULL), (60, 1000, 6, 'UNSTRUCTURED', '본문', NULL)");
            exec(conn, "INSERT INTO quvi_origin VALUES "
                    + "(7, 1, 'memo.body#1.md', 'DB_COLUMN', "
                    + "'{\"universeId\":1,\"universeSourceId\":100,\"tableName\":\"memo\",\"columnName\":\"body\","
                    + "\"rowKey\":[{\"column\":\"id\",\"value\":1}]}', 'hash-1', NULL, NULL, 0)");

            apply(conn);

            assertThat(rows(conn, "SELECT COUNT(*) FROM quvi_document_query"))
                    .as("인용부호가 든 이름을 감싸 넣으면 그 뒤가 고객 DB 에서 SQL 로 돈다")
                    .containsExactly("0");
            assertThat(rows(conn, "SELECT COUNT(*) FROM quvi_text_store")).containsExactly("0");
            assertThat(rows(conn, "SELECT source_type || ':' || retired_reason FROM quvi_origin WHERE origin_id = 7"))
                    .containsExactly("DOCUMENT_QUERY:UNDESIGNATED");
        }
    }

    // ===== helpers =====

    /** ⚠️ 적용 전에 락을 강제 해제한다 — 호출마다 Database 를 새로 만들어 락 장부가 이어지지 않는다. */
    private static void apply(Connection conn) throws Exception {
        Database database = DatabaseFactory.getInstance()
                .findCorrectDatabaseImplementation(new JdbcConnection(conn));
        // 락 해제도 Liquibase Scope 를 탄다 — 직렬화 밖에서 부르면 병렬로 도는 다른 update 와 Scope 가 엉킨다.
        LiquibaseApply.serialized(() -> {
            LockServiceFactory.getInstance().getLockService(database).forceReleaseLock();
            new Liquibase(CHANGELOG, new ClassLoaderResourceAccessor(), database).update("");
        });
    }

    /** 이 version 이 읽고 쓰는 옛 형상만 세운다. */
    private static void createShape(Connection conn) throws Exception {
        exec(conn, "CREATE TABLE quvi_universe (universe_id BIGINT PRIMARY KEY)");
        exec(conn, "CREATE TABLE quvi_db_connections (id BIGINT, db_type VARCHAR(30), connection_type VARCHAR(30),"
                + " database_name VARCHAR(200))");
        exec(conn, "CREATE TABLE quvi_universe_source (universe_source_id BIGINT, universe_id BIGINT,"
                + " source_kind VARCHAR(16), source_id BIGINT)");
        exec(conn, "CREATE TABLE quvi_layer_version (version_id BIGINT, universe_id BIGINT, branch_name VARCHAR(200),"
                + " status VARCHAR(20))");
        exec(conn, "CREATE TABLE quvi_semantic_model (model_id BIGINT, version_id BIGINT, universe_source_id BIGINT,"
                + " schema_name VARCHAR(255), table_name VARCHAR(255), description VARCHAR(4000),"
                + " unstructured_row_key_columns VARCHAR(1000), unstructured_updated_at_column VARCHAR(255))");
        exec(conn, "CREATE TABLE quvi_semantic_element (element_id BIGINT, version_id BIGINT, model_id BIGINT,"
                + " element_type VARCHAR(20), column_name VARCHAR(4000), unstructured_operator_user_id VARCHAR(100),"
                + " CONSTRAINT ck_quvi_semantic_element_element_type"
                + " CHECK (element_type IN ('INCLUDED', 'EXCLUDED', 'DEPRECATED', 'UNSTRUCTURED')))");
        exec(conn, "CREATE TABLE quvi_origin (origin_id BIGINT, universe_id BIGINT, name VARCHAR(200),"
                + " source_type VARCHAR(32), source_ref VARCHAR(1024), raw_hash VARCHAR(64), retired_at TIMESTAMP,"
                + " retired_reason VARCHAR(32), gone_streak INT)");
        exec(conn, "CREATE TABLE quvi_text_store (entity_type VARCHAR(30), entity_id VARCHAR(255),"
                + " field_name VARCHAR(30), seq INT, content VARCHAR(4000))");
    }

    private static boolean columnExists(Connection conn, String table, String column) throws Exception {
        return !rows(conn, "SELECT column_name FROM information_schema.columns WHERE table_name = '" + table
                + "' AND column_name = '" + column + "'").isEmpty();
    }

    private static void exec(Connection conn, String sql) throws Exception {
        try (Statement s = conn.createStatement()) {
            s.execute(sql);
        }
    }

    private static List<String> rows(Connection conn, String sql) throws Exception {
        List<String> out = new ArrayList<>();
        try (Statement s = conn.createStatement(); ResultSet rs = s.executeQuery(sql)) {
            while (rs.next()) {
                out.add(String.valueOf(rs.getObject(1)));
            }
        }
        return out;
    }
}
