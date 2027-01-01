package com.daquv.quvi.service.document;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.service.document.DocumentIndexService.DocumentReadRefusal;
import com.daquv.quvi.service.document.DocumentIndexService.Slice;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: boundary — agent SQL 의 {@code DOCUMENT_SEARCH}·{@code DOCUMENT_READ} 호출은 실행 전에 결과 행을 담은 부분 질의로
 * 바뀌고, 값이 리터럴이 아니면 고쳐 다시 부르라는 이유와 함께 거절된다.
 *
 * Rule: DOC-C3
 */
class DocumentFunctionsTest {

    private final DocumentIndexService index = mock(DocumentIndexService.class);
    private final DocumentFunctions functions = new DocumentFunctions(index);

    @Test
    @DisplayName("문서 함수를 부르는 문장만 서버가 푼다")
    void onlyStatementsCallingTheFunctionsAreRouted() {
        assertThat(DocumentFunctions.mentions("SELECT * FROM document_search('a')")).isTrue();
        assertThat(DocumentFunctions.mentions("select text from DOCUMENT_READ ('a')")).isTrue();
        assertThat(DocumentFunctions.mentions("SELECT * FROM orders")).isFalse();
        assertThat(DocumentFunctions.mentions(null)).isFalse();
    }

    @Test
    @DisplayName("문자열 리터럴·따옴표 식별자·주석 안의 함수 이름은 호출이 아니다")
    void namesInsideLiteralsAndCommentsAreNotCalls() {
        List<String> notCalls = List.of(
                "SELECT * FROM orders WHERE note LIKE '%DOCUMENT_READ(%'",
                "SELECT * FROM orders WHERE note = 'it''s DOCUMENT_SEARCH(x'",
                "SELECT \"DOCUMENT_READ(\" FROM orders",
                "SELECT * FROM orders -- DOCUMENT_READ(name_col)\nWHERE id = 1",
                "SELECT * FROM orders /* DOCUMENT_SEARCH(q) */ WHERE id = 1");
        for (String sql : notCalls) {
            assertThat(DocumentFunctions.mentions(sql)).as(sql).isFalse();
            DocumentFunctions.checkForm(sql);
            assertThat(functions.expand(1L, null, sql, 5000)).as(sql).isEqualTo(sql);
        }
    }

    @Test
    @DisplayName("리터럴 안의 이름을 건너뛰고 리터럴 밖의 호출만 푼다")
    void onlyTheCallOutsideLiteralsIsExpanded() {
        when(index.read(eq(1L), isNull(), eq("a"), eq(0), isNull(), anyInt())).thenReturn(new Slice("a", 0, 1, 1, null, "x"));

        String sql = functions.expand(1L, null,
                "SELECT text FROM DOCUMENT_READ('a') WHERE text NOT LIKE '%DOCUMENT_READ(%' -- DOCUMENT_READ(b)", 5000);

        assertThat(sql).isEqualTo("SELECT text FROM (SELECT 'x' AS text, 0 AS \"offset\", 1 AS length, 1 AS total_chars, "
                + "CAST(NULL AS BIGINT) AS next_offset) WHERE text NOT LIKE '%DOCUMENT_READ(%' -- DOCUMENT_READ(b)");
        verify(index).read(eq(1L), isNull(), eq("a"), eq(0), isNull(), eq(5000));
    }

    @Test
    @DisplayName("읽기 호출은 구간의 행으로 바뀌고, 끝이 아니면 next_offset 이 다음 시작 위치다")
    void readCallBecomesOneRowSubquery() {
        when(index.read(eq(1L), isNull(), eq("환불 규정 v3"), eq(0), eq(6), anyInt()))
                .thenReturn(new Slice("환불 규정 v3", 0, 6, 100, 6, "본문 앞부분"));

        String sql = functions.expand(1L, null, "SELECT text, next_offset FROM DOCUMENT_READ('환불 규정 v3', 0, 6)", 5000);

        assertThat(sql).isEqualTo("SELECT text, next_offset FROM (SELECT '본문 앞부분' AS text, 0 AS \"offset\", 6 AS length, "
                + "100 AS total_chars, 6 AS next_offset)");
    }

    @Test
    @DisplayName("마지막 구간은 next_offset 이 NULL 이다")
    void lastSliceHasNoNextOffset() {
        when(index.read(eq(1L), isNull(), eq("a"), eq(0), isNull(), anyInt())).thenReturn(new Slice("a", 0, 3, 3, null, "끝"));

        String sql = functions.expand(1L, null, "SELECT * FROM DOCUMENT_READ('a')", 5000);

        assertThat(sql).contains("CAST(NULL AS BIGINT) AS next_offset");
    }

    @Test
    @DisplayName("이름 안의 작은따옴표와 본문 안의 작은따옴표를 SQL 문자열로 안전하게 싣는다")
    void quotesAreEscapedBothWays() {
        when(index.read(eq(1L), isNull(), eq("O'Brien 의견서"), eq(0), isNull(), anyInt()))
                .thenReturn(new Slice("O'Brien 의견서", 0, 9, 9, null, "it's \u0000fine"));

        String sql = functions.expand(1L, null, "SELECT text FROM DOCUMENT_READ('O''Brien 의견서')", 5000);

        assertThat(sql).contains("'it''s fine' AS text");
    }

    @Test
    @DisplayName("문서 함수 호출이 없으면 문장을 그대로 돌려준다")
    void statementWithoutCallsIsUntouched() {
        String sql = "SELECT name FROM orders";

        assertThat(functions.expand(1L, null, sql, 5000)).isEqualTo(sql);
    }

    @Test
    @DisplayName("검색 호출은 찾은 후보를 담은 표로 바뀌고, 설명이 없는 후보는 NULL 로 싣는다")
    void searchCallBecomesAValuesTable() {
        when(index.find(1L, null, "환불", null)).thenReturn(List.of(
                new DocumentSearch.Hit("환불 규정", "기간과 예외", 1.0), new DocumentSearch.Hit("키로 선 문서", null, 0.6667)));

        String sql = functions.expand(1L, null, "SELECT name FROM DOCUMENT_SEARCH('환불') ORDER BY score DESC", 5000);

        assertThat(sql).isEqualTo("SELECT name FROM (SELECT name, description, score FROM (VALUES "
                + "('환불 규정', '기간과 예외', CAST(1.0 AS DOUBLE)), ('키로 선 문서', CAST(NULL AS VARCHAR), CAST(0.6667 AS DOUBLE))) "
                + "AS document_search(name, description, score)) ORDER BY score DESC");
    }

    @Test
    @DisplayName("후보 수는 두 번째 인자로 주고, 이름 인자 k := 표기도 받는다")
    void candidateCountIsReadFromTheSecondArgument() {
        when(index.find(anyLong(), any(), anyString(), eq(3))).thenReturn(List.of());
        when(index.find(anyLong(), any(), anyString(), eq(7))).thenReturn(List.of());

        functions.expand(1L, null, "SELECT * FROM DOCUMENT_SEARCH('a', 3)", 5000);
        functions.expand(1L, null, "SELECT * FROM DOCUMENT_SEARCH('a', k := 7)", 5000);

        org.mockito.Mockito.verify(index).find(1L, null, "a", 3);
        org.mockito.Mockito.verify(index).find(1L, null, "a", 7);
    }

    @Test
    @DisplayName("찾은 것이 없으면 행이 없는 같은 모양의 표가 된다")
    void noHitsStillHasTheColumns() {
        when(index.find(1L, null, "없는", null)).thenReturn(List.of());

        String sql = functions.expand(1L, null, "SELECT name FROM DOCUMENT_SEARCH('없는')", 5000);

        assertThat(sql).contains("AS name").contains("AS description").contains("AS score").endsWith("WHERE 1 = 0)");
    }

    @Test
    @DisplayName("검색 인자가 리터럴이 아니면 DOCUMENT_SEARCH 의 형태를 알리며 거절한다")
    void nonLiteralSearchArgumentIsRefused() {
        assertThatThrownBy(() -> functions.expand(1L, null, "SELECT * FROM DOCUMENT_SEARCH(q_col)", 5000))
                .isInstanceOf(DocumentReadRefusal.class)
                .hasMessageContaining("DOCUMENT_SEARCH('질의'");
        assertThatThrownBy(() -> functions.expand(1L, null, "SELECT * FROM DOCUMENT_SEARCH('a', n)", 5000))
                .isInstanceOf(DocumentReadRefusal.class);
    }

    @Test
    @DisplayName("값이 리터럴이 아니면 거절하고 올바른 형태를 알린다")
    void nonLiteralArgumentIsRefused() {
        assertThatThrownBy(() -> functions.expand(1L, null, "SELECT * FROM DOCUMENT_READ(name_col)", 5000))
                .isInstanceOf(DocumentReadRefusal.class)
                .hasMessageContaining("리터럴");
        assertThatThrownBy(() -> functions.expand(1L, null, "SELECT * FROM DOCUMENT_READ('a', 1 + 1)", 5000))
                .isInstanceOf(DocumentReadRefusal.class);
    }

    @Test
    @DisplayName("한 문장에서 읽기는 세 번까지다")
    void readsPerStatementAreBounded() {
        when(index.read(eq(1L), isNull(), eq("a"), eq(0), isNull(), anyInt())).thenReturn(new Slice("a", 0, 1, 1, null, "x"));
        String call = "(SELECT text FROM DOCUMENT_READ('a'))";

        assertThat(functions.expand(1L, null, "SELECT * FROM " + call, 5000)).doesNotContain("DOCUMENT_READ");
        assertThatThrownBy(() -> functions.expand(1L, null, String.join(" UNION ALL ",
                "SELECT text FROM DOCUMENT_READ('a')", "SELECT text FROM DOCUMENT_READ('a')",
                "SELECT text FROM DOCUMENT_READ('a')", "SELECT text FROM DOCUMENT_READ('a')"), 5000))
                .isInstanceOf(DocumentReadRefusal.class);
    }

    @Test
    @DisplayName("한 문장의 읽기들은 예산 하나를 나눠 쓴다 — 두 문서를 읽어도 잘릴 뿐 거부되지 않는다")
    void readsInOneStatementShareTheBudget() {
        when(index.read(eq(1L), isNull(), anyString(), eq(0), isNull(), anyInt()))
                .thenAnswer(inv -> new Slice(inv.getArgument(2), 0, 1, 1, null, "x"));

        functions.expand(1L, null, "SELECT text FROM DOCUMENT_READ('a') UNION ALL SELECT text FROM DOCUMENT_READ('b')", 5000);

        verify(index).read(eq(1L), isNull(), eq("a"), eq(0), isNull(), eq(2500));
        verify(index).read(eq(1L), isNull(), eq("b"), eq(0), isNull(), eq(2500));
    }
}
