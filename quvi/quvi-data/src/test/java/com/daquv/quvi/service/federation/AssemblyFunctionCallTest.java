package com.daquv.quvi.service.federation;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: refactor-safety — 조립 SQL 안의 표 함수 호출을 읽는 규칙: 입력(보관 표 이름 또는 괄호 SELECT), 인자 표기(:=·=>·=),
 *          따옴표와 목록, 그리고 호출이 아닌 자리(문자열·주석·한정된 이름·괄호 없는 이름).
 */
class AssemblyFunctionCallTest {

    @Test
    void namedArgumentsInAnyOfTheThreeFormsAndListsAreRead() {
        String sql = "SELECT * FROM logistic_fit(\"cohort_1\", y := 'moved', x => [process_b, \"age days\"]) f"
                + " ORDER BY term";

        List<AssemblyFunctionCall> calls = AssemblyFunctionCall.find(sql);

        assertThat(calls).hasSize(1);
        AssemblyFunctionCall call = calls.get(0);
        assertThat(call.function()).isEqualTo("LOGISTIC_FIT");
        assertThat(call.table()).isEqualTo("cohort_1");
        assertThat(call.query()).isNull();
        assertThat(call.args()).isEqualTo(Map.of("y", "moved", "x", List.of("process_b", "age days")));
        assertThat(sql.substring(call.start(), call.end())).startsWith("logistic_fit(").endsWith("])");
    }

    @Test
    void aParenthesizedSelectIsTheInput_withItsOwnCommasAndParentheses() {
        String sql = "SELECT * FROM LOGISTIC_FIT((SELECT y, x1, coalesce(x2, 0) AS x2 FROM s_1 WHERE ym < '2026-07'),"
                + " y = 'y', x = ['x1', 'x2'])";

        AssemblyFunctionCall call = AssemblyFunctionCall.find(sql).get(0);

        assertThat(call.table()).isNull();
        assertThat(call.query()).isEqualTo("SELECT y, x1, coalesce(x2, 0) AS x2 FROM s_1 WHERE ym < '2026-07'");
        assertThat(call.args()).containsEntry("x", List.of("x1", "x2"));
        assertThat(call.end()).isEqualTo(sql.length());
    }

    @Test
    void namesInStringsCommentsQualifiedOrWithoutParenthesesAreNotCalls() {
        String sql = "SELECT 'LOGISTIC_FIT(x)' AS a, t.logistic_fit(1), logistic_fit AS c"
                + " -- LOGISTIC_FIT(y)\n /* LOGISTIC_FIT(z) */ FROM t";

        assertThat(AssemblyFunctionCall.find(sql)).isEmpty();
    }

    @Test
    void twoCallsKeepTheirPositions_andDoubledQuotesAreLiteral() {
        String sql = "SELECT * FROM LOGISTIC_FIT(a_1, y := 'y', x := ['it''s'])"
                + " JOIN LOGISTIC_FIT(b_1, y := y, x := z) USING (term)";

        List<AssemblyFunctionCall> calls = AssemblyFunctionCall.find(sql);

        assertThat(calls).hasSize(2);
        assertThat(calls.get(0).args().get("x")).isEqualTo(List.of("it's"));
        assertThat(calls.get(1).args().get("x")).isEqualTo("z");
        assertThat(calls.get(0).end()).isLessThan(calls.get(1).start());
    }

    @Test
    void anUnreadableCallIsRefusedWithWhatToFix() {
        assertThatThrownBy(() -> AssemblyFunctionCall.find("SELECT * FROM LOGISTIC_FIT(t, y := 'k'"))
                .isInstanceOf(AssemblyFunctionRefusal.class).hasMessageContaining("does not close");
        assertThatThrownBy(() -> AssemblyFunctionCall.find("SELECT * FROM LOGISTIC_FIT(t, 'k')"))
                .hasMessageContaining("name := value");
        assertThatThrownBy(() -> AssemblyFunctionCall.find("SELECT * FROM LOGISTIC_FIT(y := 'k')"))
                .hasMessageContaining("without a name");
        assertThatThrownBy(() -> AssemblyFunctionCall.find("SELECT * FROM LOGISTIC_FIT((DELETE FROM t), y := 'k')"))
                .hasMessageContaining("must be a SELECT");
        assertThatThrownBy(() -> AssemblyFunctionCall.find("SELECT * FROM LOGISTIC_FIT(t, y := 'a', y := 'b')"))
                .hasMessageContaining("twice");
    }
}
