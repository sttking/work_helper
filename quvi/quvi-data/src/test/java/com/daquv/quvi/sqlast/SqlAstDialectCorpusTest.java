package com.daquv.quvi.sqlast;

import com.daquv.quvi.sqlast.dialect.Dialect;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/**
 * Purpose: boundary — 그 방언에서만 쓰는 문법을 어디까지 읽나. 통과율을 재는 코퍼스
 * (`tpc.sql`)에는 방언 고유 문법이 <b>한 건도</b> 없어서, 방언별 통과율 100% 는 ANSI SQL 을
 * 그 방언 설정으로 읽은 것에 지나지 않는다. 여기가 그 빈자리다.
 *
 * <p>못 읽는 문법을 지우는 것이 목적이 아니다 — 이식 범위는 일부러 좁게 잡았다. 목적은
 * <b>못 읽는 것이 파일에 적혀 있게</b> 하는 것이다. 2026-08-26 의 {@code CONNECT_BY_ROOT}
 * 사고는 문법이 빠져서가 아니라 빠진 줄 아무도 몰라서 커졌다.
 *
 * <p>표시는 두 방향으로 잠근다. 표시 없는 줄이 안 읽히면 회귀고, 표시된 줄이 읽히기
 * 시작하면 표시를 지우라고 실패한다 — 진전도 눈에 띄어야 한다.
 */
@DisplayName("sqlast 방언 코퍼스 — 그 방언에서만 쓰는 문법")
class SqlAstDialectCorpusTest {

    private static final List<String> DIALECTS = List.of(
            "oracle", "tsql", "mysql", "postgres",
            "bigquery", "snowflake", "duckdb", "databricks", "sybase", "sap_iq", "db2", "clickhouse",
            "cubrid", "sqlite", "soql");

    /**
     * 표시된 줄의 총합. <b>올리지 않는다</b> — 올려야 할 상황이 왔다면 그건 코퍼스에 줄을
     * 더한 것이고, 더한 줄이 왜 안 읽히는지가 그 변경의 본론이다.
     */
    private static final int MARKED_CEILING = 0;

    private record Line(String sql, char mark) {
    }

    @Test
    @DisplayName("표시 없는 줄은 읽히고, 다시 써서 다시 읽어도 같은 트리다")
    void unmarkedRoundTrips() {
        for (String token : DIALECTS) {
            Dialect dialect = Dialect.of(token);
            for (Line line : corpus(token)) {
                if (line.mark() != ' ') {
                    continue;
                }
                Expression first = SqlAst.parseOne(line.sql(), dialect);
                assertThat(AstDump.of(SqlAst.parseOne(first.sql(dialect), dialect)))
                        .as("%s — %s", token, line.sql())
                        .isEqualTo(AstDump.of(first));
            }
        }
    }

    @Test
    @DisplayName("`!` 로 표시한 줄이 읽히기 시작했으면 표시를 지운다")
    void markedUnreadableStaysUnreadable() {
        List<String> nowReadable = new ArrayList<>();
        for (String token : DIALECTS) {
            Dialect dialect = Dialect.of(token);
            for (Line line : corpus(token)) {
                if (line.mark() != '!') {
                    continue;
                }
                try {
                    SqlAst.parseOne(line.sql(), dialect);
                    nowReadable.add(token + ": " + line.sql());
                } catch (RuntimeException expected) {
                    // 아직 못 읽는다 — 표시가 맞다.
                }
            }
        }
        assertThat(nowReadable)
                .as("이제 읽힌다. 코퍼스에서 `!` 를 지워 잠글 것")
                .isEmpty();
    }

    /** 파싱까지 막히면 증상이 달라진다 — 조용한 오독이 아니라 정직한 거절이 되므로 표시가 틀린다. */
    @Test
    @DisplayName("`?` 로 표시한 줄은 파싱은 된다 — 그게 이 표시의 뜻이다")
    void markedSilentStillParses() {
        for (String token : DIALECTS) {
            Dialect dialect = Dialect.of(token);
            for (Line line : corpus(token)) {
                if (line.mark() != '?') {
                    continue;
                }
                assertThatCode(() -> SqlAst.parseOne(line.sql(), dialect))
                        .as("%s — %s", token, line.sql())
                        .doesNotThrowAnyException();
            }
        }
    }

    @Test
    @DisplayName("표시된 줄의 수는 늘 수 없다")
    void markedCountRatchets() {
        long marked = DIALECTS.stream()
                .flatMap(token -> corpus(token).stream())
                .filter(line -> line.mark() != ' ')
                .count();

        assertThat(marked)
                .as("못 읽는 문법이 늘었다 — 줄을 더했다면 왜 안 읽히는지가 그 변경의 본론이다")
                .isLessThanOrEqualTo(MARKED_CEILING);
    }

    private static List<Line> corpus(String token) {
        List<Line> lines = new ArrayList<>();
        for (String raw : read(token).split("\n")) {
            String text = raw.strip();
            if (text.isEmpty() || text.startsWith("--")) {
                continue;
            }
            char mark = text.charAt(0) == '!' || text.charAt(0) == '?' ? text.charAt(0) : ' ';
            lines.add(new Line(mark == ' ' ? text : text.substring(1).strip(), mark));
        }
        assertThat(lines).as("코퍼스가 비었다: %s", token).isNotEmpty();
        return lines;
    }

    private static String read(String token) {
        String path = "sqlast/dialect/" + token + ".sql";
        try (InputStream stream = SqlAstDialectCorpusTest.class.getClassLoader().getResourceAsStream(path)) {
            assertThat(stream).as("코퍼스 %s", path).isNotNull();
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("코퍼스를 읽지 못했다: " + path, e);
        }
    }
}
