package com.daquv.quvi.service.pipeline;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * invariant — 칸 식의 함수는 정해진 목록이고 어느 방언에서도 같은 값을 낸다: 글을 자르고 바꾸고 정규식으로 뽑으며, 읽을 수 없는 값은
 * CAST 면 레코드를 격리하고 TRY_CAST 면 NULL 로 두고, 날짜는 패턴으로 읽고 쓰며, 계산은 짐작하지 않는다. 목록 밖의 함수와 저장 때
 * 확인할 수 있는 잘못(정규식·패턴·그룹 번호)은 저장을 거른다.
 * Rule: DP-I25
 */
class PipelineExpressionFunctionsTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static String eval(String expression, String record) throws Exception {
        JsonNode v = RecordExpression.parse(expression).value(JSON.readTree(record), false);
        return v.isNull() ? null : v.asText();
    }

    private static String eval(String expression) throws Exception {
        return eval(expression, "{}");
    }

    @Test
    void textFunctionsCutAndReplaceByCharacterPositionsFromOne() throws Exception {
        assertThat(eval("LENGTH(a)", "{\"a\":\"가나다\"}")).isEqualTo("3");
        assertThat(eval("SUBSTRING(a, 2, 3)", "{\"a\":\"abcdef\"}")).isEqualTo("bcd");
        assertThat(eval("SUBSTRING(a FROM 4)", "{\"a\":\"abcdef\"}")).isEqualTo("def");
        assertThat(eval("SUBSTRING(a, 0, 3)", "{\"a\":\"abcdef\"}")).isEqualTo("ab");
        assertThat(eval("SUBSTRING(a, 9, 3)", "{\"a\":\"abcdef\"}")).isEmpty();
        assertThat(eval("STRPOS(a, '_')", "{\"a\":\"x_y_z\"}")).isEqualTo("2");
        assertThat(eval("STRPOS(a, '_')", "{\"a\":\"xyz\"}")).isEqualTo("0");
        assertThat(eval("REPLACE(a, ',', '')", "{\"a\":\"7,000,000\"}")).isEqualTo("7000000");
        // 첫 `_` 뒤만, 첫 공백에서 둘로
        assertThat(eval("SUBSTRING(a FROM STRPOS(a, '_') + 1)", "{\"a\":\"ab_cd_ef\"}")).isEqualTo("cd_ef");
        assertThat(eval("SUBSTRING(a, 1, STRPOS(a, ' ') - 1)", "{\"a\":\"서울 강남구 역삼동\"}")).isEqualTo("서울");
        assertThat(eval("LENGTH(a)", "{\"a\":null}")).isNull();
    }

    @Test
    void nfkcWritesCompatibilityCharactersAsThePlainOnes() throws Exception {
        assertThat(eval("NFKC(a)", "{\"a\":\"ＡＢＣ식당　１２\"}")).isEqualTo("ABC식당 12");
        assertThat(eval("LOWER(NFKC(a))", "{\"a\":\"㈜Ａ\"}")).isEqualTo("(주)a");
        assertThat(eval("NFKC(a)", "{\"a\":\"가나로 12\"}")).isEqualTo("가나로 12");
        assertThat(eval("NFKC(a)", "{\"a\":null}")).isNull();
        assertThatThrownBy(() -> RecordExpression.parse("NFKC(a, b)")).isInstanceOf(RecordExpression.Invalid.class);
    }

    @Test
    void regularExpressionsExtractAGroupAndReplace() throws Exception {
        assertThat(eval("REGEXP_EXTRACT(url, 'cultcode=(\\d+)', 1)", "{\"url\":\"/view?cultcode=1234&x=1\"}"))
                .isEqualTo("1234");
        assertThat(eval("REGEXP_EXTRACT(url, '\\d+')", "{\"url\":\"a77b8\"}")).isEqualTo("77");
        assertThat(eval("REGEXP_EXTRACT(url, '\\d+')", "{\"url\":\"none\"}")).isNull();
        assertThat(eval("REGEXP_REPLACE(a, '[^0-9.]', '', 'g')", "{\"a\":\"*52.5\"}")).isEqualTo("52.5");
        assertThat(eval("REGEXP_REPLACE(a, '\\d', '#')", "{\"a\":\"a1b2\"}")).isEqualTo("a#b2");
        assertThat(eval("REGEXP_REPLACE(a, 'B', 'x', 'gi')", "{\"a\":\"abAB\"}")).isEqualTo("axAx");
        assertThat(eval("REGEXP_REPLACE(a, '(\\d+)년', '$1')", "{\"a\":\"2023년\"}")).isEqualTo("2023");
        // (연결)항목(단위) 분해
        String record = "{\"a\":\"(연결)자산총계(백만원)\"}";
        assertThat(eval("REGEXP_EXTRACT(a, '^\\((.*)\\)(.*)\\((.*)\\)$', 2)", record)).isEqualTo("자산총계");
        assertThat(eval("REGEXP_EXTRACT(a, '^\\((.*)\\)(.*)\\((.*)\\)$', 3)", record)).isEqualTo("백만원");
    }

    @Test
    void castQuarantinesAValueThatDoesNotReadAndTryCastLeavesNull() throws Exception {
        assertThat(eval("TRY_CAST(a AS DECIMAL)", "{\"a\":\"-\"}")).isNull();
        assertThat(eval("TRY_CAST(a AS DECIMAL)", "{\"a\":\"45.4215°N\"}")).isNull();
        assertThat(eval("TRY_CAST(a AS DECIMAL)", "{\"a\":\"#+\"}")).isNull();
        assertThat(eval("TRY_CAST(a AS DECIMAL)", "{\"a\":\" 45.4215 \"}")).isEqualTo("45.4215");
        assertThat(eval("TRY_CAST(a AS DATE)", "{\"a\":\"0001-13-01\"}")).isNull();
        assertThat(eval("CAST(a AS DATE)", "{\"a\":\"2024-03-01\"}")).isEqualTo("2024-03-01");
        assertThat(eval("CAST(a AS INTEGER)", "{\"a\":\"2.5\"}")).isEqualTo("3");
        assertThat(eval("CAST(a AS DECIMAL(10,2))", "{\"a\":\"1.005\"}")).isEqualTo("1.01");
        assertThat(eval("TRY_CAST(a AS DECIMAL(4,2))", "{\"a\":\"123.4\"}")).isNull();
        assertThat(eval("TRY_CAST(a AS SMALLINT)", "{\"a\":\"40000\"}")).isNull();
        assertThat(eval("CAST(a AS TEXT)", "{\"a\":0.000000312447292479246}")).isEqualTo("0.000000312447292479246");
        assertThat(eval("CAST(a AS INT)", "{\"a\":null}")).isNull();
        assertThatThrownBy(() -> eval("CAST(a AS DECIMAL)", "{\"a\":\"-\"}"))
                .isInstanceOf(RecordExpression.Unevaluable.class).hasMessageNotContaining("-\"");
        assertThatThrownBy(() -> eval("CAST(a AS DATE)", "{\"a\":\"x\"}"))
                .isInstanceOf(RecordExpression.Unevaluable.class);
    }

    @Test
    void datesReadAndWriteByPattern() throws Exception {
        assertThat(eval("TO_DATE(a, 'yyyyMMdd')", "{\"a\":\"20230115\"}")).isEqualTo("2023-01-15");
        assertThat(eval("TO_DATE(a, 'yy/MM/dd')", "{\"a\":\"49/12/31\"}")).isEqualTo("2049-12-31");
        assertThat(eval("TO_DATE(a, 'yy/MM/dd')", "{\"a\":\"50/01/01\"}")).isEqualTo("1950-01-01");
        assertThat(eval("TO_DATE(a, 'yyyy-MM-dd HH:mm:ss.S')", "{\"a\":\"2023-01-05 00:00:00.0\"}"))
                .isEqualTo("2023-01-05");
        assertThat(eval("TRY_TO_DATE(a, 'yyyyMMdd')", "{\"a\":\"20230230\"}")).isNull();
        assertThat(eval("TRY_TO_DATE(a, 'yyyyMMdd')", "{\"a\":\"-\"}")).isNull();
        assertThatThrownBy(() -> eval("TO_DATE(a, 'yyyyMMdd')", "{\"a\":\"20230230\"}"))
                .isInstanceOf(RecordExpression.Unevaluable.class);
        assertThat(eval("TO_CHAR(d, 'yyyy/MM/dd EEE')", "{\"d\":\"2024-03-01\"}")).isEqualTo("2024/03/01 Fri");
        assertThat(eval("TO_CHAR(TO_DATE(a, 'yyyyMMdd'), 'yyyy-MM')", "{\"a\":\"20240301\"}")).isEqualTo("2024-03");
    }

    @Test
    void datesGiveFieldsAndMoveByDays() throws Exception {
        String sunday = "{\"d\":\"2024-03-03\"}";
        assertThat(eval("EXTRACT(DOW FROM d)", sunday)).isEqualTo("0");
        assertThat(eval("EXTRACT(ISODOW FROM d)", sunday)).isEqualTo("7");
        assertThat(eval("EXTRACT(QUARTER FROM d)", sunday)).isEqualTo("1");
        assertThat(eval("EXTRACT(YEAR FROM d) || '-' || EXTRACT(MONTH FROM d)", sunday)).isEqualTo("2024-3");
        assertThat(eval("CAST(d AS DATE) + 30", sunday)).isEqualTo("2024-04-02");
        assertThat(eval("CAST(d AS DATE) - 3", sunday)).isEqualTo("2024-02-29");
        assertThat(eval("CAST(d AS DATE) - CAST('2024-01-01' AS DATE)", sunday)).isEqualTo("62");
        assertThat(eval("CAST(d AS DATE) > CAST('2024-01-01' AS DATE)", sunday)).isEqualTo("true");
        assertThat(eval("CAST(d AS DATE) = '2024-03-03'", sunday)).isEqualTo("true");
        // 2024Q3 → 분기의 첫 날
        assertThat(eval("TO_DATE(REGEXP_EXTRACT(a, '^(\\d{4})Q', 1) || '-' || "
                + "((CAST(REGEXP_EXTRACT(a, 'Q(\\d)$', 1) AS INT) - 1) * 3 + 1) || '-1', 'yyyy-M-d')",
                "{\"a\":\"2024Q3\"}")).isEqualTo("2024-07-01");
        assertThatThrownBy(() -> eval("CAST(d AS DATE) * 2", sunday)).isInstanceOf(RecordExpression.Unevaluable.class);
        assertThatThrownBy(() -> eval("CAST(d AS DATE) + 1.5", sunday)).isInstanceOf(RecordExpression.Unevaluable.class);
    }

    @Test
    void numbersCalculateExactlyAndRoundHalfUp() throws Exception {
        assertThat(eval("ROUND(a, 2)", "{\"a\":2.675}")).isEqualTo("2.68");
        assertThat(eval("ROUND(a)", "{\"a\":-2.5}")).isEqualTo("-3");
        assertThat(eval("ROUND(a, -2)", "{\"a\":1250}")).isEqualTo("1300");
        assertThat(eval("a * 60 + b", "{\"a\":\"3\",\"b\":\"7.5\"}")).isEqualTo("187.5");
        // m:ss.s 를 초로
        assertThat(eval("REGEXP_EXTRACT(t, '^(\\d+):', 1) * 60 + REGEXP_EXTRACT(t, ':([\\d.]+)$', 1)",
                "{\"t\":\"2:05.3\"}")).isEqualTo("125.3");
        assertThat(eval("a / 4", "{\"a\":10}")).isEqualTo("2.5");
        assertThat(eval("a / 3", "{\"a\":1}")).isEqualTo("0.3333333333333333333333333333333333");
        assertThat(eval("-a + 1", "{\"a\":5}")).isEqualTo("-4");
        assertThat(eval("a + 1", "{\"a\":null}")).isNull();
        assertThatThrownBy(() -> eval("a / 0", "{\"a\":1}")).isInstanceOf(RecordExpression.Unevaluable.class);
        assertThatThrownBy(() -> eval("a + 1", "{\"a\":\"n/a\"}")).isInstanceOf(RecordExpression.Unevaluable.class);
    }

    @Test
    void functionsFeedTheRowFilter() throws Exception {
        RecordExpression filter = RecordExpression.parse("LENGTH(code) = 3 AND TRY_CAST(v AS DECIMAL) > 10");
        assertThat(filter.holds(JSON.readTree("{\"code\":\"abc\",\"v\":\"12\"}"), false)).isTrue();
        assertThat(filter.holds(JSON.readTree("{\"code\":\"abc\",\"v\":\"-\"}"), false)).isFalse();
    }

    @Test
    void anExpressionNamesItsPathsInsideFunctionArguments() {
        assertThat(RecordExpression.parse("REGEXP_EXTRACT(url, 'a(\\d)', 1) || TO_CHAR(TO_DATE(d, 'yyyyMMdd'), 'yyyy')")
                .paths()).containsExactlyInAnyOrder("url", "d");
        // 글로 쓴 패턴은 경로가 아니다
        assertThat(RecordExpression.parse("REPLACE(a, 'b', 'c')").paths()).containsExactly("a");
    }

    @Test
    void savingRefusesWhatCanBeCheckedWithoutARecord() {
        for (String refused : new String[] {
                "UNKNOWN_FN(a)",
                "NOW()",
                "REGEXP_EXTRACT(a, '(')",
                "REGEXP_EXTRACT(a, b)",
                "REGEXP_EXTRACT(a, '(\\d)', 2)",
                "REGEXP_REPLACE(a, 'x', '$1')",
                "REGEXP_REPLACE(a, 'x', 'y', 'z')",
                "REGEXP_REPLACE(a, '(x)', '$')",
                "TO_DATE(a, 'YYYYMMDD')",
                "TO_DATE(a, 'yyyyMMDD')",
                "TO_DATE(a, '{x}')",
                "TO_DATE(a, b)",
                "TO_CHAR(d, 'yyyy HH:mm')",
                "CAST(a AS BOOLEAN)",
                "CAST(a AS VARCHAR(10))",
                "CAST(a AS DECIMAL(2,5))",
                "EXTRACT(HOUR FROM d)",
                "SUBSTRING(a)",
                "ROUND()",
                "a % 2",
                "SUM(a)"}) {
            assertThatThrownBy(() -> RecordExpression.parse(refused)).as(refused)
                    .isInstanceOf(RecordExpression.Invalid.class);
        }
    }

    @Test
    void aDatabaseRowReadsFunctionPathsInLowerCase() throws Exception {
        RecordExpression e = RecordExpression.parse("SUBSTRING(UPPER_NAME FROM 2)", true);
        assertThat(e.paths()).containsExactly("upper_name");
        assertThat(e.value(JSON.readTree("{\"upper_name\":\"abc\"}"), false).asText()).isEqualTo("bc");
    }
}
