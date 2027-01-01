package com.daquv.quvi.sqlast;

import com.daquv.quvi.sqlast.dialect.Dialect;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Purpose: boundary — sqlast 의 파싱·이름 해소를 <b>살아있는 sqlglot 26.33.0</b> 과 직접 대조한다.
 *
 * <p>골든 파일이 아니라 프로세스다. 그래서 코퍼스가 인자가 된다 — {@code -Dsqlglot.corpus=/경로.sql}
 * 로 임의의 SQL 뭉치를 그 자리에서 잴 수 있고, 고객 SQL 이 들어오거나 새 방언을 재려 할 때
 * 오라클을 다시 만들 필요가 없다. 골든의 한계가 정확히 이것이었다: 찍힌 1,015 건 밖은 못 쟀다.
 *
 * <p><b>유닛 루프에는 안 들어간다.</b> {@code @Tag("sqlglot")} + Failsafe 라 {@code mvn package}
 * (도커 빌드의 surefire)에 안 걸린다 — 그 이미지엔 파이썬이 없고, 없는 채로 두는 것이 결정이었다.
 * 실행은 {@code script/integration-test.sh sqlglot}.
 *
 * <p><b>여기서 초록인 것과 회귀가 없는 것은 다른 얘기다.</b> 이 스위트는 사람이 부를 때만 도니
 * 매 빌드의 회귀 잠금은 {@link SqlAstGoldenTest} 가 자기 baseline 으로 따로 맡는다.
 *
 * <p>바닥값이 100 이 아닌 것들은 <b>원인이 밝혀진</b> 것이고 아래 상수 javadoc 에 적혀 있다.
 * 목록에 없는 차이가 나오면 그것이 신호다.
 */
@Tag("sqlglot")
@DisplayName("sqlglot diff — 살아있는 상류와의 대조")
class SqlGlotDiffIntegrationTest {

    /**
     * 올리지 않는 핀이다. 어긋난 sqlglot 이 깔리면 상류가 바뀐 것을 우리 회귀로 읽게 되므로
     * <b>조용히 넘어가지 않고 여기서 멈춘다.</b> 근거는 {@code script/requirements.txt}.
     */
    private static final String PINNED_SQLGLOT = "26.33.0";

    /** 실전 분석 질의(TPC-H·TPC-DS). 고객 SQL 의 분포에 가장 가까운 코퍼스라 이쪽이 주 지표다. */
    private static final int TPC_FLOOR_PERCENT = 100;

    /**
     * 상류가 <b>문법을 훑으려고 일부러 쓴</b> 코퍼스라 보조 지표다. 잔여 실패는 sqlast 범위 밖의
     * 문법이 지배한다 — DDL(CREATE TABLE/VIEW) · Hive/Spark 확장({@code LATERAL VIEW} ·
     * {@code ARRAY<T>}·{@code MAP<K,V>} 타입 · {@code TABLESAMPLE} · 람다 {@code a -> b}) ·
     * session 명령({@code SET GLOBAL} · {@code USE ROLE}) · 비트 연산자. <b>이 숫자를 100 으로 올리는 것은
     * 목표가 아니다</b>: 그러려면 상류의 문법 표면 전체를 이식해야 하는데, 그것이 바로 이식
     * 범위에서 뺀 것이다.
     */
    private static final int IDENTITY_FLOOR_PERCENT = 48;

    /** 이름 해소가 어긋나면 "CTE 이름을 실테이블로 오인" 이 조용히 돌아온다. */
    private static final int TPC_SCOPE_FLOOR_PERCENT = 100;

    /**
     * 파싱이 맞은 것 중에서 잰다 — 파싱 실패를 이름 해소의 실패로 세면 두 축이 서로를 가린다.
     * 그래서 <b>건수</b> 래칫이다: 분모가 파서와 함께 자란다.
     *
     * <p>어긋나는 것은 원인이 밝혀진 것들이다 — 별칭 붙은 괄호 조인(상류는 별도 scope 을 만들고
     * 우리는 바깥 블록에 편다) · {@code ((((SELECT …))))} 겹괄호(상류는 안쪽 scope 을 안 만든다) ·
     * 새로 읽게 된 {@code PIVOT}·테이블 함수 자리. 셋 다 별칭이 안쪽 이름을 가리는 경우에만
     * 갈리고, 실측 코퍼스에 그 형태가 없어 미룬다.
     *
     * <p>재귀 CTE 둘도 여기 있는데 <b>이쪽은 우리가 맞다</b>: 몸통 안에서 그 이름이 무엇에
     * 묶이는가에서 상류는 시드 가지({@code Scope:Values})를, 우리는 CTE 전체({@code Scope:Union})를
     * 가리킨다. 이름이 뜻하는 것은 시드가 아니라 시드+재귀단계다.
     *
     * <p>옵티마이저 힌트 둘도 <b>우리가 맞다</b>: 상류는 postgres 에서 {@code /*+ … *}{@code /} 를
     * 그냥 버린다. pg_hint_plan 을 쓰는 배포에서는 그 주석이 실행 계획을 정하므로 우리는 든다.
     * 그래서 그 둘은 파싱이 어긋난 것으로 세어져 이 분모에서 빠진다.
     */
    private static final int IDENTITY_SCOPE_FLOOR_COUNT = 304;

    /**
     * TPC 코퍼스를 방언별로 읽은 통과율의 바닥값. 100 이 아닌 둘은 <b>원인이 밝혀진</b> 것이다:
     * <ul>
     *   <li><b>bigquery 98</b> — {@code UNNEST(…)} 테이블 함수 2 건. 우리 코퍼스에서 UDTF 사용률은
     *       0% 였다(문법 표면 실측). 요청이 실재할 때 넣는다.</li>
     *   <li><b>snowflake 99</b> — 상류는 이 방언에서 {@code a NOT IN (SELECT …)} 를 파싱 시점에
     *       {@code a <> ALL (SELECT …)} 로 <b>바꾼다</b>. 따라가지 않는다: 읽은 것을 그대로 두는
     *       것이 이 파서의 계약이고, 질의 모양을 바꾸는 정규화는 그 계약과 반대다.</li>
     * </ul>
     */
    private static final Map<String, Integer> TPC_FLOORS = Map.of(
            "postgres", 100, "oracle", 100, "tsql", 100, "mysql", 100,
            "bigquery", 98, "snowflake", 99, "databricks", 100, "duckdb", 100);

    private static Oracle oracle;

    @BeforeAll
    static void startOracle() {
        oracle = Oracle.start();
        assumeTrue(oracle != null, "sqlglot " + PINNED_SQLGLOT + " 가 없다 — script/requirements.txt 참고");
    }

    @AfterAll
    static void stopOracle() {
        if (oracle != null) {
            oracle.close();
        }
    }

    // ── 파싱 ──────────────────────────────────────────────────────────

    @Test
    @DisplayName("파싱 — TPC-H·TPC-DS 121 질의를 방언 8 개로")
    void tpcParsesInEveryDialect() {
        TPC_FLOORS.forEach((dialect, floor) ->
                assertFloor("tpc/" + dialect, compare(tpc(), dialect, "dump", Probe.PARSE), floor, true));
    }

    @Test
    @DisplayName("파싱 — 상류 identity 코퍼스")
    void identityParses() {
        assertFloor("identity", compare(identity(), "postgres", "dump", Probe.PARSE),
                IDENTITY_FLOOR_PERCENT, true);
    }

    // ── 이름 해소 ─────────────────────────────────────────────────────

    @Test
    @DisplayName("이름 해소 — 어느 이름이 실테이블이고 어느 이름이 파생인가")
    void tpcScopesResolve() {
        TPC_FLOORS.keySet().forEach(dialect ->
                assertFloor("tpc-scope/" + dialect, compare(tpc(), dialect, "scope", Probe.SCOPE),
                        TPC_SCOPE_FLOOR_PERCENT, true));
    }

    @Test
    @DisplayName("이름 해소 — identity 코퍼스")
    void identityScopesResolve() {
        assertFloor("identity-scope", compare(identity(), "postgres", "scope", Probe.SCOPE),
                IDENTITY_SCOPE_FLOOR_COUNT, false);
    }

    // ── 임의 코퍼스 ───────────────────────────────────────────────────

    /**
     * {@code -Dsqlglot.corpus=/경로.sql} 이 있을 때만 돈다. <b>바닥값이 없다</b> — 처음 보는 SQL 에
     * 대해 옳은 통과율을 미리 알 수는 없으므로, 잠그는 대신 diff 를 인쇄한다. 새 방언·고객 SQL 을
     * 재는 자리가 여기다({@code -Dsqlglot.dialect=} 로 방언 지정, 기본 postgres).
     *
     * <p>{@code src/test/resources/sqlast/dialect/*.sql} 을 그대로 물릴 수 있게 주석과 표시
     * 접두({@code !}·{@code ?})를 걷어낸다. 그 코퍼스가 "우리가 못 읽는 것" 을 들고 있으므로,
     * 상류가 그것을 어떻게 읽는지 보려면 여기로 흘려보내는 것이 다음 수순이다.
     */
    @Test
    @DisplayName("파싱 — 임의 코퍼스(-Dsqlglot.corpus)")
    void arbitraryCorpusReportsItsDiff() throws IOException {
        String corpus = System.getProperty("sqlglot.corpus");
        assumeTrue(corpus != null, "-Dsqlglot.corpus 가 없다 — 이 테스트는 요청이 있을 때만 돈다");
        String dialect = System.getProperty("sqlglot.dialect", "postgres");
        // 한 줄 = 한 SQL 인 코퍼스도 있다(identity 가 그렇다). 추측하면 조용히 엉뚱한 것을 잰다.
        boolean semicolon = !"lines".equals(System.getProperty("sqlglot.split", "semicolon"));
        List<String> queries = split(Files.readString(Path.of(corpus)), semicolon).stream()
                .filter(query -> !query.startsWith("--"))
                .map(query -> query.startsWith("!") || query.startsWith("?") ? query.substring(1).strip() : query)
                .toList();
        // 부모 방언을 고를 때 먼저 볼 숫자는 일치율이 아니라 <b>읽히는 줄 수</b>다 — 일치율의 분모는
        // 상류가 읽은 것뿐이라, 양쪽 다 못 읽는 줄이 많은 코퍼스일수록 일치율이 높게 보인다.
        Dialect ours = Dialect.of(dialect);
        long oursParsed = queries.stream().filter(sql -> parses(sql, ours)).count();
        long upstreamParsed = queries.stream().filter(sql -> oracle.ask(sql, dialect).has("dump")).count();
        System.out.printf("[sqlglot] corpus:%s 읽힘 — 우리 %d/%d, 상류 %d/%d%n",
                corpus, oursParsed, queries.size(), upstreamParsed, queries.size());
        for (String sql : queries) {
            if (!parses(sql, ours)) {
                System.out.println("  못 읽음: " + abbreviate(sql));
            }
        }
        assertFloor("corpus:" + corpus, compare(queries, dialect, "dump", Probe.PARSE), 0, true);
        assertFloor("corpus-scope:" + corpus, compare(queries, dialect, "scope", Probe.SCOPE), 0, false);
    }

    private static boolean parses(String sql, Dialect dialect) {
        try {
            SqlAst.parseOne(sql, dialect);
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    // ── 하네스 ────────────────────────────────────────────────────────

    /** 우리 쪽 답을 무엇으로 내나. {@code null} 이면 이 케이스는 분모에서 뺀다. */
    private enum Probe {
        PARSE {
            @Override
            String of(Expression tree, Dialect dialect) {
                return AstDump.of(tree);
            }
        },
        SCOPE {
            @Override
            String of(Expression tree, Dialect dialect) {
                return ScopeBuilder.build(tree, dialect).map(ScopeDump::of).orElse("");
            }
        };

        abstract String of(Expression tree, Dialect dialect);
    }

    private record Outcome(int total, int passed, List<String> firstFailures) {
        int percent() {
            return total == 0 ? 0 : passed * 100 / total;
        }
    }

    /**
     * <b>분모에 유의한다.</b> scope 지표는 "파싱이 이미 맞은 케이스" 만 센다 — 파싱이 틀린
     * 케이스의 이름 해소 실패는 이름 해소의 문제가 아니고, 섞으면 두 축이 서로를 가린다.
     */
    private Outcome compare(List<String> queries, String token, String field, Probe probe) {
        Dialect dialect = Dialect.of(token);
        int total = 0;
        int passed = 0;
        List<String> failures = new ArrayList<>();

        for (String sql : queries) {
            JsonNode upstream = oracle.ask(sql, token);
            // 상류가 못 읽은 것은 오라클이 없다는 뜻이다.
            if (!upstream.has(field)) {
                continue;
            }
            Expression tree;
            try {
                tree = SqlAst.parseOne(sql, dialect);
            } catch (RuntimeException e) {
                if (probe == Probe.SCOPE) {
                    continue;   // 파싱 실패는 파싱 지표가 이미 세었다.
                }
                total++;
                addFailure(failures, sql, upstream.get(field).asText(),
                        e.getClass().getSimpleName() + ": " + e.getMessage());
                continue;
            }
            if (probe == Probe.SCOPE && !AstDump.of(tree).equals(upstream.get("dump").asText())) {
                continue;       // 파싱 불일치도 같은 이유로 분모 밖이다.
            }
            String actual;
            try {
                actual = probe.of(tree, dialect);
            } catch (RuntimeException e) {
                actual = e.getClass().getSimpleName() + ": " + e.getMessage();
            }
            total++;
            String expected = upstream.get(field).asText().trim();
            if (expected.equals(actual)) {
                passed++;
            } else {
                addFailure(failures, sql, expected, actual);
            }
        }
        return new Outcome(total, passed, failures);
    }

    private static void addFailure(List<String> failures, String sql, String expected, String actual) {
        if (failures.size() < 5) {
            failures.add(abbreviate(sql) + "\n      상류: " + abbreviate(expected)
                    + "\n      우리: " + abbreviate(actual));
        }
    }

    /**
     * 비율이냐 건수냐: 파싱이 맞은 것 <b>중에서</b> 재는 지표는 건수로 잡는다. 비율로 잡으면
     * 파서가 좋아질 때 바닥값이 깨진다 — 새로 읽게 된 질의가 아직 정확하지 않으면 분모만 커져
     * 비율이 내려가고, 래칫이 진전을 회귀로 신고한다.
     */
    private static void assertFloor(String label, Outcome outcome, int floor, boolean asPercent) {
        System.out.printf("[sqlglot] %s: %d/%d (%d%%)%n",
                label, outcome.passed(), outcome.total(), outcome.percent());
        for (String failure : outcome.firstFailures()) {
            System.out.println("  " + failure);
        }
        assertThat(asPercent ? outcome.percent() : outcome.passed())
                .as("%s — 바닥값이 내려갔다. 회귀이거나, 바닥값을 올려야 한다", label)
                .isGreaterThanOrEqualTo(floor);
    }

    // ── 코퍼스 ────────────────────────────────────────────────────────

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

    private static String resource(String path) {
        try (InputStream stream = SqlGlotDiffIntegrationTest.class.getClassLoader().getResourceAsStream(path)) {
            assertThat(stream).as("코퍼스 %s", path).isNotNull();
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("코퍼스를 읽지 못했다: " + path, e);
        }
    }

    private static String abbreviate(String text) {
        String flat = text.replaceAll("\\s+", " ").strip();
        return flat.length() <= 160 ? flat : flat.substring(0, 160) + "…";
    }

    /**
     * 파이썬 짝({@code script/sqlast_port/ast_dump.py})을 하나 띄워 붙잡고 있는다.
     *
     * <p>질의당 프로세스를 띄우면 1,015 건 × 방언 8 개에 프로세스 기동이 지배적이 된다.
     * stdout 은 답 스트림이라 <b>stderr 를 섞지 않는다</b> — 상류가 내는 경고 한 줄이 JSON
     * 스트림에 끼면 그 뒤가 통째로 어긋난다.
     */
    private static final class Oracle implements AutoCloseable {

        private static final ObjectMapper MAPPER = new ObjectMapper();

        private final Process process;
        private final BufferedWriter sink;
        private final BufferedReader source;

        private Oracle(Process process) {
            this.process = process;
            this.sink = new BufferedWriter(new OutputStreamWriter(process.getOutputStream(), StandardCharsets.UTF_8));
            this.source = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8));
        }

        /** @return 파이썬이나 sqlglot 이 없으면 {@code null} — 이 스위트는 그때 SKIP 된다. */
        static Oracle start() {
            Path script = repoRoot().resolve("script/sqlast_port/ast_dump.py");
            Path python = python();
            if (python == null || !Files.exists(script)) {
                return null;
            }
            try {
                ProcessBuilder builder = new ProcessBuilder(python.toString(), script.toString());
                builder.redirectError(ProcessBuilder.Redirect.INHERIT);
                Oracle oracle = new Oracle(builder.start());
                String handshake = oracle.source.readLine();
                assertThat(handshake).as("파이썬 짝이 handshake 를 내지 않았다").isNotNull();
                assertThat(MAPPER.readTree(handshake).path("sqlglot").asText())
                        .as("sqlglot 핀이 어긋나면 상류가 바뀐 것을 우리 회귀로 읽는다")
                        .isEqualTo(PINNED_SQLGLOT);
                return oracle;
            } catch (IOException e) {
                return null;
            }
        }

        private static Path python() {
            // 컨테이너 러너는 전용 venv 를 만들고 이 변수로 가리킨다. 로컬은 공용 script/.venv.
            String configured = System.getenv("SQLGLOT_PYTHON");
            Path candidate = configured != null
                    ? Path.of(configured)
                    : repoRoot().resolve("script/.venv/bin/python");
            return Files.isExecutable(candidate) ? candidate : null;
        }

        /** 테스트는 {@code quvi/} 에서 돈다 — 스크립트는 monorepo 루트 밑에 있다. */
        private static Path repoRoot() {
            Path cwd = Path.of("").toAbsolutePath();
            return Files.isDirectory(cwd.resolve("script")) ? cwd : cwd.getParent();
        }

        JsonNode ask(String sql, String dialect) {
            try {
                ObjectNode request = MAPPER.createObjectNode();
                request.put("sql", sql);
                request.put("dialect", dialect);
                sink.write(MAPPER.writeValueAsString(request));
                sink.newLine();
                sink.flush();
                String answer = source.readLine();
                if (answer == null) {
                    throw new IllegalStateException("파이썬 짝이 죽었다 (exit=" + process.exitValue() + ")");
                }
                return MAPPER.readTree(answer);
            } catch (IOException e) {
                throw new IllegalStateException("오라클과 통신하지 못했다", e);
            }
        }

        @Override
        public void close() {
            process.destroy();
        }
    }
}
