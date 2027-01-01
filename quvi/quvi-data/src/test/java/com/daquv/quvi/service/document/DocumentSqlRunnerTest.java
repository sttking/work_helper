package com.daquv.quvi.service.document;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Isolated;

import com.daquv.quvi.dto.query.SqlResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: boundary — 서버가 푼 문서 함수 문장이 실제 in-memory DuckDB 에서 돌고, agent 가 그 결과를 SQL 로 더 가공할 수 있으며,
 * 파일시스템으로 나가는 문장은 막히고 문장이 메모리 상한을 바꿀 수 없다.
 *
 * <p>문장의 저자가 agent 이므로 결과 행 수와 실행 시간에도 상한이 있어, 한 문장이 힙을 채우거나 스레드를 붙들지 못한다.
 *
 * Rule: DOC-C2, DOC-C4, FED-I22
 */
// 경과시간 상한을 단언한다 — 다른 테스트와 CPU 를 나눠 쓰면 상한이 부하 측정이 된다.
@Isolated
class DocumentSqlRunnerTest {

    private final DocumentIndexService index = mock(DocumentIndexService.class);
    private final DocumentFunctions functions = new DocumentFunctions(index);
    private final DocumentSqlRunner runner = new DocumentSqlRunner("256MB", 100, 500);

    @Test
    @DisplayName("풀린 검색 문장이 돌고, 결과를 SQL 로 좁히고 정렬할 수 있다")
    void expandedSearchRunsAndCanBeRefinedBySql() {
        when(index.find(1L, null, "환불", null)).thenReturn(List.of(
                new DocumentSearch.Hit("환불 규정 v3", "기간과 예외", 1.0),
                new DocumentSearch.Hit("2026년 3분기 회의록", null, 0.3333)));

        SqlResult rows = runner.run(functions.expand(1L, null,
                "SELECT name, score FROM DOCUMENT_SEARCH('환불') WHERE description IS NOT NULL ORDER BY score DESC", 5000));

        assertThat(rows.rows()).hasSize(1);
        assertThat(rows.rows().get(0)[0]).isEqualTo("환불 규정 v3");
        assertThat(((Number) rows.rows().get(0)[1]).doubleValue()).isEqualTo(1.0);
    }

    @Test
    @DisplayName("찾은 것이 없어도 같은 컬럼의 빈 결과가 돌아온다")
    void emptySearchKeepsItsColumns() {
        when(index.find(1L, null, "없는", null)).thenReturn(List.of());

        SqlResult rows = runner.run(functions.expand(1L, null, "SELECT name, description, score FROM DOCUMENT_SEARCH('없는')", 5000));

        assertThat(rows.rows()).isEmpty();
        assertThat(rows.columns()).hasSize(3);
    }

    @Test
    @DisplayName("읽기 결과 본문을 SQL 문자열 함수로 가공할 수 있다")
    void readTextCanBeProcessedBySql() {
        when(index.read(1L, null, "a", 0, null, 5000))
                .thenReturn(new DocumentIndexService.Slice("a", 0, 13, 13, null, "제1조 목적 제2조 정의"));

        SqlResult rows = runner.run(functions.expand(1L, null,
                "SELECT length(text) AS n, next_offset FROM DOCUMENT_READ('a')", 5000));

        assertThat(((Number) rows.rows().get(0)[0]).intValue()).isEqualTo(13);
        assertThat(rows.rows().get(0)[1]).isNull();
    }

    @Test
    @DisplayName("파일을 읽는 문장은 external access 차단으로 거절되고 이유가 문장 오류로 돌아온다")
    void filesystemAccessIsBlocked() {
        assertThatThrownBy(() -> runner.run("SELECT * FROM read_csv('/etc/passwd')"))
                .isInstanceOf(DocumentSqlException.class);
    }

    // 2026-12-03 — external access 를 닫아도 sniff_csv 는 로컬 파일을 읽어 존재와 열 이름을 돌려줬다. 문서 함수를 함께 부르면 이
    // 연결로 왔다 (#8889).
    @Test
    @DisplayName("sniff_csv 도 로컬 파일을 읽지 못한다 — 문서 함수와 한 문장에 섞어도, 파일시스템을 다시 켜려 해도")
    void sniffCsvCannotReadLocalFiles(@TempDir Path dir) throws Exception {
        Path csv = Files.writeString(dir.resolve("export.csv"), "customer_secret_col,amount\n1,2\n");
        when(index.hasDocuments(1L)).thenReturn(true);
        when(index.find(1L, null, "x", null)).thenReturn(List.of(new DocumentSearch.Hit("a", null, 1.0)));
        when(index.execute(anyString())).thenAnswer(call -> runner.run(call.getArgument(0)));
        DocumentFunctionRunner documentRunner = new DocumentFunctionRunner(functions, index);

        assertThatThrownBy(() -> runner.run("SELECT Columns FROM sniff_csv('" + csv + "')"))
                .isInstanceOf(DocumentSqlException.class).hasMessageNotContaining("customer_secret_col");
        assertThatThrownBy(() -> documentRunner.run(1L, null, "SELECT s.Columns FROM sniff_csv('" + csv + "') s"
                + " WHERE EXISTS (SELECT 1 FROM DOCUMENT_SEARCH('x'))", 5000))
                .isInstanceOf(DocumentFunctionRunner.Refusal.class).hasMessageNotContaining("customer_secret_col");
        assertThatThrownBy(() -> runner.run("SET disabled_filesystems = ''; SELECT Columns FROM sniff_csv('" + csv + "')"))
                .isInstanceOf(DocumentSqlException.class).hasMessageNotContaining("customer_secret_col");
    }

    @Test
    @DisplayName("문장이 SET 으로 메모리 상한이나 thread 수를 올리려 하면 거절된다")
    void statementCannotLiftTheMemoryCeiling() {
        assertThatThrownBy(() -> runner.run("SET memory_limit = '8GB'; SELECT current_setting('memory_limit')"))
                .isInstanceOf(DocumentSqlException.class);
        assertThatThrownBy(() -> runner.run("SET threads = 8; SELECT current_setting('threads')"))
                .isInstanceOf(DocumentSqlException.class);
        assertThat(runner.run("SELECT current_setting('memory_limit')").rows().get(0)[0].toString())
                .doesNotContain("GiB");
    }

    @Test
    @DisplayName("문장은 디스크 spill 경로가 없는 연결에서 돌고 그 설정을 바꿀 수 없다")
    void statementRunsWithoutASpillDirectoryAndCannotSetOne() {
        assertThat(runner.run("SELECT current_setting('temp_directory')").rows().get(0)[0]).isEqualTo("");
        assertThatThrownBy(() -> runner.run("SET temp_directory = '/tmp'; SELECT 1"))
                .isInstanceOf(DocumentSqlException.class);
    }

    @Test
    @DisplayName("문법이 틀린 문장은 DuckDB 의 메시지 그대로 DocumentSqlException 이 된다")
    void syntaxErrorsCarryTheEngineMessage() {
        assertThatThrownBy(() -> runner.run("SELEC 1")).isInstanceOf(DocumentSqlException.class)
                .hasMessageContaining("syntax");
    }

    @Test
    @DisplayName("문서 함수와 table 을 함께 읽는 문장은 엔진 메시지가 아니라 문장을 나누라는 이유로 거절된다")
    void statementAlsoReadingATableIsRefusedWithTheReason() {
        when(index.hasDocuments(1L)).thenReturn(true);
        when(index.find(1L, null, "환불", null)).thenReturn(List.of(new DocumentSearch.Hit("환불 규정 v3", null, 1.0)));
        when(index.execute(anyString())).thenAnswer(call -> runner.run(call.getArgument(0)));
        DocumentFunctionRunner documentRunner = new DocumentFunctionRunner(functions, index);

        for (String sql : List.of(
                "SELECT d.name, o.amount FROM DOCUMENT_SEARCH('환불') d JOIN orders o ON o.policy = d.name",
                "WITH d AS (SELECT name FROM DOCUMENT_SEARCH('환불')) SELECT * FROM d WHERE name IN (SELECT policy FROM sales.orders)")) {
            assertThatThrownBy(() -> documentRunner.run(1L, null, sql, 5000))
                    .isInstanceOfSatisfying(DocumentFunctionRunner.Refusal.class,
                            refusal -> assertThat(refusal.code()).isEqualTo(DocumentFunctionRunner.TABLE_REFUSED))
                    .hasMessageContaining("orders").hasMessageContaining("따로 실행")
                    .hasMessageNotContaining("Did you mean").hasMessageNotContaining("문서");
        }
    }

    @Test
    @DisplayName("메모리 상한은 절대값만 받는다")
    void memoryLimitMustBeAbsolute() {
        assertThatThrownBy(() -> new DocumentSqlRunner("50%", 100, 500)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("결과 행 수가 상한을 넘으면 읽다가 끊고 좁히라는 오류가 된다")
    void rowsPastTheCapAreRefused() {
        assertThat(runner.run("SELECT * FROM range(100)").rows()).hasSize(100);
        assertThatThrownBy(() -> runner.run("SELECT * FROM range(101)"))
                .isInstanceOf(DocumentSqlException.class).hasMessageContaining("100행");
    }

    @Test
    @DisplayName("끝나지 않는 문장은 시간 상한에서 중단되고 그 뒤에도 다음 문장이 돈다")
    void statementPastTheTimeoutIsCancelled() {
        long start = System.nanoTime();
        assertThatThrownBy(() -> runner.run("SELECT sum(a.range * b.range) FROM range(1000000) a, range(1000000) b"))
                .isInstanceOf(DocumentSqlException.class).hasMessageContaining("500ms");
        assertThat((System.nanoTime() - start) / 1_000_000).isLessThan(5_000);
        assertThat(runner.run("SELECT 1").rows()).hasSize(1);
    }
}
