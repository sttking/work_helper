package com.daquv.quvi.sqlast;

import com.daquv.quvi.sqlast.dialect.Dialect;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: refactor-safety — sqlast 가 코퍼스 1,015 건을 <b>지금 어떻게 읽고 어떻게 다시 쓰는지</b>를
 * 통째로 기록해 두고, 말없이 달라지면 잡는다.
 *
 * <p>골든은 <b>우리 자신의 산출물</b>이다. 예전엔 sqlglot 의 덤프였는데, 이식이 끝난 뒤로 그
 * 대조는 우리를 상류의 인자 이름에 영구히 묶는 일이었다 — 우리가 상류와 <b>일부러</b> 갈라선
 * 자리(snowflake 의 {@code NOT IN} 재작성 · {@code IS NOT} 중위형)까지 "불일치" 로 세느라
 * 통과율에 예외 목록이 붙어 자라고 있었다. 살아있는 상류와의 대조는 하네스가 따로 맡는다
 * ({@code SqlGlotDiffIntegrationTest}) — 오라클이 프로세스라 코퍼스 밖도 잰다.
 *
 * <p><b>이 테스트는 옳음을 증명하지 않는다.</b> 지금 동작을 옳다고 <b>선언</b>하고 그것이 바뀌면
 * 알려줄 뿐이다. 옳음의 근거는 랜딩 시점 상류 대조(TPC 121/121)에 있고 그 대조는 하네스로 산다.
 *
 * <p>골든을 다시 만드는 것은 <b>이 테스트 자신</b>이다 — 파이썬도 상류도 필요 없다:
 * <pre>mvn test -Dtest=SqlAstGoldenTest -Dsqlast.golden.regenerate=true</pre>
 * 재생성 후 <b>diff 를 읽는 것이 검토</b>다. 파서를 고쳤으면 그 diff 가 곧 변경 내역이고,
 * 고친 적 없는데 diff 가 나오면 그것이 회귀다.
 */
@DisplayName("sqlast 골든 — 지금 이렇게 읽고 이렇게 다시 쓴다")
class SqlAstGoldenTest {

    /**
     * 방언마다 코퍼스 전체를 다시 읽는다. 같은 SQL 이라도 토크나이저 설정과 방언별 예외가
     * 갈리므로, 한 방언에서만 재면 나머지 아홉의 회귀가 통째로 안 보인다.
     */
    private static final Set<String> TPC_DIALECTS = Set.of(
            "postgres", "oracle", "tsql", "mysql", "bigquery", "snowflake", "databricks", "duckdb", "sybase",
            "sap_iq", "db2", "clickhouse", "cubrid", "sqlite");

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static final boolean REGENERATE = Boolean.getBoolean("sqlast.golden.regenerate");

    @Test
    @DisplayName("TPC-H·TPC-DS 121 질의 — 우리가 가진 방언 전부")
    void tpcMatchesItsGolden() {
        TPC_DIALECTS.forEach(dialect ->
                check("sqlast/golden/tpc." + dialect + ".jsonl", tpc(), dialect));
    }

    @Test
    @DisplayName("상류 identity 코퍼스 894 건")
    void identityMatchesItsGolden() {
        check("sqlast/golden/identity.postgres.jsonl", identity(), "postgres");
    }

    /**
     * 재생성물을 다시 읽으면 같은 트리인가. 골든과 무관한 자기 참조 검사라 <b>바닥값이 100 이다</b> —
     * 여기가 100 이 아니면 재작성 경로가 조용히 질의를 바꾼다(문법은 맞고 의미만 달라지므로
     * 실행해 봐도 걸리지 않는다). 골든이 재생성물을 이미 들고 있어 별도 코퍼스가 필요 없다.
     */
    @Test
    @DisplayName("재생성물을 다시 읽으면 같은 트리다")
    void regeneratedSqlReparsesToTheSameTree() {
        List<String> broken = new ArrayList<>();
        for (String dialectToken : TPC_DIALECTS) {
            Dialect dialect = Dialect.of(dialectToken);
            for (JsonNode record : read("sqlast/golden/tpc." + dialectToken + ".jsonl")) {
                if (!record.has("sql_out")) {
                    continue;
                }
                String regenerated = record.get("sql_out").asText();
                try {
                    String again = AstDump.of(SqlAst.parseOne(regenerated, dialect));
                    if (!again.equals(record.get("dump").asText())) {
                        broken.add(dialectToken + ": " + abbreviate(regenerated));
                    }
                } catch (RuntimeException e) {
                    // 재생성물이 아예 안 읽히는 것도 실패다 — 삼키면 그 질의는 영영 실행 불가다.
                    broken.add(dialectToken + ": " + abbreviate(regenerated) + " — " + e.getMessage());
                }
            }
        }
        assertThat(broken).as("재생성물이 원래 트리로 돌아오지 않는다").isEmpty();
    }

    // ── 하네스 ────────────────────────────────────────────────────────

    /**
     * 한 건의 기록. {@code dump}/{@code scope}/{@code sql_out} 이 없다는 것과 값이 다르다는 것은
     * 다른 사실이라, 못 읽은 질의는 빈 문자열이 아니라 {@code error} 를 든다.
     */
    private static ObjectNode record(String sql, Dialect dialect) {
        ObjectNode node = MAPPER.createObjectNode();
        node.put("sql", sql);
        Expression tree;
        try {
            tree = SqlAst.parseOne(sql, dialect);
        } catch (RuntimeException e) {
            // 못 읽는 것도 기록한다 — 지우면 "새로 읽게 됐다" 와 "원래 안 읽었다" 가 구분되지 않는다.
            node.put("error", e.getClass().getSimpleName());
            return node;
        }
        node.put("dump", AstDump.of(tree));
        try {
            ScopeBuilder.build(tree, dialect).ifPresent(scope -> node.put("scope", ScopeDump.of(scope)));
        } catch (RuntimeException e) {
            // 이름 해소가 <b>터지는</b> 것과 <b>없는</b> 것은 다른 사실이다. 삼키면 둘이 한 칸에
            // 접혀 "이 질의엔 scope 이 없다" 로 읽힌다 — 옛 대조 테스트가 실제로 그랬다.
            node.put("scope_error", e.getClass().getSimpleName());
        }
        try {
            node.put("sql_out", tree.sql(dialect));
        } catch (RuntimeException e) {
            node.put("sql_out_error", e.getClass().getSimpleName());
        }
        return node;
    }

    private static void check(String resource, List<String> corpus, String dialectToken) {
        Dialect dialect = Dialect.of(dialectToken);
        List<ObjectNode> actual = corpus.stream().map(sql -> record(sql, dialect)).toList();

        if (REGENERATE) {
            write(resource, actual);
            return;
        }

        List<JsonNode> expected = read(resource);
        assertThat(actual)
                .as("%s — 코퍼스 건수가 골든과 다르다. 코퍼스를 고쳤으면 재생성한다", resource)
                .hasSameSizeAs(expected);

        List<String> drifted = new ArrayList<>();
        for (int i = 0; i < actual.size(); i++) {
            if (!expected.get(i).equals(actual.get(i))) {
                drifted.add(describe(expected.get(i), actual.get(i)));
            }
        }
        assertThat(drifted)
                .as("%s — 동작이 골든과 다르다. 의도한 변경이면 -Dsqlast.golden.regenerate=true 로 "
                        + "다시 만들고 그 diff 를 검토한다", resource)
                .isEmpty();
    }

    /** 어느 필드가 어떻게 달라졌는지까지 낸다 — "다르다" 만으로는 회귀인지 진전인지 못 읽는다. */
    private static String describe(JsonNode expected, JsonNode actual) {
        StringBuilder text = new StringBuilder(abbreviate(actual.path("sql").asText()));
        for (String field : List.of("error", "dump", "scope", "scope_error", "sql_out", "sql_out_error")) {
            String before = expected.path(field).asText("(없음)");
            String after = actual.path(field).asText("(없음)");
            if (!before.equals(after)) {
                text.append("\n      ").append(field).append(" 골든: ").append(abbreviate(before))
                        .append("\n      ").append(field).append(" 지금: ").append(abbreviate(after));
            }
        }
        return text.toString();
    }

    // ── 코퍼스·파일 ───────────────────────────────────────────────────

    private static List<String> tpc() {
        return split(resource("sqlast/tpc.sql"), true);
    }

    private static List<String> identity() {
        return split(resource("sqlast/identity.sql"), false);
    }

    /** 한 줄 = 한 SQL 인가, 세미콜론으로 끊는가. 코퍼스마다 다르므로 추측하지 않는다. */
    private static List<String> split(String text, boolean semicolon) {
        List<String> queries = new ArrayList<>();
        for (String chunk : text.split(semicolon ? ";" : "\n")) {
            if (!chunk.isBlank()) {
                queries.add(chunk.strip());
            }
        }
        return queries;
    }

    private static List<JsonNode> read(String resource) {
        List<JsonNode> records = new ArrayList<>();
        for (String line : resource(resource).split("\n")) {
            if (!line.isBlank()) {
                try {
                    records.add(MAPPER.readTree(line));
                } catch (IOException e) {
                    throw new UncheckedIOException("골든이 깨졌다: " + resource, e);
                }
            }
        }
        return records;
    }

    /**
     * 재생성은 <b>클래스패스가 아니라 소스 트리</b>에 쓴다 — target/ 에 쓰면 다음 빌드가 지운다.
     * 테스트는 {@code quvi/} 에서 도므로 상대 경로가 그대로 소스 위치다.
     */
    private static void write(String resource, List<ObjectNode> records) {
        Path path = Path.of("src/test/resources").resolve(resource);
        StringBuilder text = new StringBuilder();
        for (ObjectNode node : records) {
            try {
                text.append(MAPPER.writeValueAsString(node)).append('\n');
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        try {
            Files.createDirectories(path.getParent());
            Files.writeString(path, text.toString(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("골든을 쓰지 못했다: " + path, e);
        }
        System.out.println("[sqlast] 재생성 " + path + " (" + records.size() + " 건)");
    }

    private static String resource(String path) {
        try (InputStream stream = SqlAstGoldenTest.class.getClassLoader().getResourceAsStream(path)) {
            assertThat(stream).as("골든/코퍼스 %s", path).isNotNull();
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("읽지 못했다: " + path, e);
        }
    }

    private static String abbreviate(String text) {
        String flat = text.replaceAll("\\s+", " ").strip();
        return flat.length() <= 160 ? flat : flat.substring(0, 160) + "…";
    }
}
