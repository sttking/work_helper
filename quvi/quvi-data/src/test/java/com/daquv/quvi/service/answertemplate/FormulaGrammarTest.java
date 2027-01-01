package com.daquv.quvi.service.answertemplate;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: refactor-safety — <b>답변 템플릿이 받는 문법의 경계</b>. 받는 것은 값까지, 안 받는 것은
 * 거절까지 한 자리에 모아 둔다.
 *
 * <p>이 목록을 넓히는 것은 리팩터링이 아니라 제품 결정이다 — 받는 근거는 "싸다"나 "옛 평가기에
 * 있었다"가 아니라 <b>respondent 프롬프트가 그것을 지시한다</b> 여야 한다. 그래서 여기 한 줄을
 * 늘리려면 이 테스트가 먼저 그 물음을 묻게 되어 있다.
 */
class FormulaGrammarTest {

    private static final Map<String, SqlResult> T = ResultFixture.sample();

    private static void accepts(String expression, String expected) {
        assertThat(ResultFixture.value(expression, T)).as(expression).isEqualTo(expected);
    }

    private static void rejects(String... expressions) {
        for (String expression : expressions) {
            assertThatThrownBy(() -> ResultFixture.evaluate(expression, T))
                    .as(expression)
                    .isInstanceOf(TemplateEvalException.class);
        }
    }

    // ===== 받는 것 =====

    @Nested
    @DisplayName("컬럼 참조 네 형태")
    class ColumnReference {

        @Test
        void df_표점_컬럼() {
            accepts("df['Table1.cnt'].sum()", "6");
        }

        @Test
        void 표이름_직접() {
            accepts("Table1['cnt'].sum()", "6");
        }

        @Test
        void 표가_하나면_df_맨컬럼() {
            accepts("df['cnt'].sum()", "6");
        }

        @Test
        void 표가_하나면_맨이름() {
            accepts("cnt.sum()", "6");
        }

        @Test
        @DisplayName("표 이름·컬럼 이름 모두 대소문자를 가리지 않는다 — Oracle 대문자 라벨 흡수")
        void 대소문자() {
            accepts("df['TABLE1.CNT'].sum()", "6");
            accepts("TABLE1['Cnt'].sum()", "6");
        }
    }

    @Nested
    @DisplayName("집계 넷")
    class Aggregations {

        @Test
        void sum() {
            accepts("cnt.sum()", "6");
            accepts("amt.sum()", "61.00");
        }

        @Test
        void mean() {
            accepts("cnt.mean()", "2");
        }

        @Test
        @DisplayName("count 는 비어 있지 않은 셀 수 — 행 수(len)와 다르다")
        void count() {
            accepts("cnt.count()", "3");
        }

        @Test
        void tolist() {
            accepts("cnt.tolist()", "1, 2, 3");
            accepts("cnt.to_list()", "1, 2, 3");
        }
    }

    @Nested
    @DisplayName("위치")
    class Positions {

        @Test
        void iloc() {
            accepts("cnt.iloc[0]", "1");
            accepts("cnt.iloc[2]", "3");
        }

        @Test
        void 음수는_뒤에서부터() {
            accepts("cnt.iloc[-1]", "3");
        }

        @Test
        void 대괄호_직접() {
            accepts("cnt[1]", "2");
        }

        @Test
        void 값목록에도_건다() {
            accepts("cnt.tolist()[0]", "1");
        }

        @Test
        void 범위를_넘으면_거절() {
            rejects("cnt.iloc[9]", "cnt.iloc[-9]");
        }
    }

    @Nested
    @DisplayName("내장 함수 열")
    class Builtins {

        @Test
        void len() {
            accepts("len(df)", "3");
            accepts("len(Table1)", "3");
            accepts("len(cnt)", "3");
            accepts("len(city.iloc[0])", "2");
        }

        @Test
        void 수_변환() {
            accepts("round(amt.mean(), 1)", "20.3");
            accepts("round(amt.iloc[0])", "10");
            accepts("abs(0 - cnt.sum())", "6");
            accepts("int(amt.iloc[1])", "20");
            accepts("float(cnt.iloc[0])", "1.0");
            accepts("str(cnt.iloc[0])", "1");
        }

        @Test
        void 목록_함수() {
            accepts("min(cnt)", "1");
            accepts("max(cnt)", "3");
            accepts("min(9, 4)", "4");
            accepts("sum(cnt)", "6");
            accepts("sorted(cnt.tolist())[0]", "1");
        }
    }

    @Nested
    @DisplayName("연산·리터럴")
    class Operators {

        @Test
        void 산술() {
            accepts("1 + 2 * 3", "7");
            accepts("(1 + 2) * 3", "9");
            accepts("7 // 2", "3");
            accepts("7 % 2", "1");
            accepts("2 ** 3", "8");
            accepts("6 / 4", "1.5");
        }

        @Test
        void 비교와_연쇄() {
            accepts("1 < 2", "True");
            accepts("1 < 2 < 3", "True");
            accepts("3 < 2 < 5", "False");
            accepts("'a' == 'a'", "True");
        }

        @Test
        void 논리와_삼항() {
            accepts("not False", "True");
            accepts("'큼' if cnt.sum() > 5 else '작음'", "큼");
        }

        @Test
        void 리터럴() {
            accepts("True", "True");
            accepts("None", "None");
            accepts("'서울'", "서울");
            accepts("1.5", "1.5");
            accepts("-1", "-1");
        }
    }

    @Nested
    @DisplayName("행이 하나뿐인 표의 컬럼은 그 행의 값이다")
    class SingleRow {

        private final Map<String, SqlResult> one = Map.of("table1", new SqlResult(
                List.of(new ColumnHeader("name", ColumnType.VARCHAR),
                        new ColumnHeader("a", ColumnType.INTEGER),
                        new ColumnHeader("b", ColumnType.INTEGER)),
                List.<Object[]>of(new Object[]{"east", 30, 120})));

        @Test
        void 문장과_계산에_그대로_쓴다() {
            assertThat(ResultFixture.render("{table1['name']} {table1['b']:,}", one)).isEqualTo("east 120");
            assertThat(ResultFixture.render("{table1['a'] / table1['b'] * 100:.1f}", one)).isEqualTo("25.0");
            assertThat(ResultFixture.render("{(table1['b'] - table1['a']) / table1['a'] * 100:+.0f}", one)).isEqualTo("+300");
            assertThat(ResultFixture.render("{round(table1['a'] / 7, 1)} {max(table1['a'], table1['b'])} {abs(-table1['a'])}", one))
                    .isEqualTo("4.3 120 30");
            assertThat(ResultFixture.render("{'up' if table1['b'] > table1['a'] else 'down'}", one)).isEqualTo("up");
        }

        @Test
        void 집계와_위치도_전과_같다() {
            assertThat(ResultFixture.render("{table1['a'].sum()} {table1['a'].iloc[0]} {len(table1['a'])} {sum(table1['a'])}", one))
                    .isEqualTo("30 30 1 30");
        }

        @Test
        @DisplayName("행이 없거나 둘 이상이면 어느 값인지 정해지지 않아 거절한다")
        void 행이_하나가_아니면_거절한다() {
            assertThat(ResultFixture.render("{v}", ResultFixture.ints("v"))).isEqualTo(ResultFixture.FAILED);
            assertThat(ResultFixture.render("{v}", ResultFixture.ints("v", 1, 2))).isEqualTo(ResultFixture.FAILED);
            assertThat(ResultFixture.render("{v * 2}", ResultFixture.ints("v", 1, 2))).isEqualTo(ResultFixture.FAILED);
        }
    }

    @Test
    @DisplayName("괄호로 묶은 차이와 분모가 다른 나눗셈의 합은 그대로 계산한다")
    void 묶은_비율과_서로_다른_비율() {
        assertThat(ResultFixture.render("{(cnt.sum() - 2) / cnt.sum() * 100:.0f}", T)).isEqualTo("67");
        assertThat(ResultFixture.render("{1 - 3 / cnt.sum()}", T)).isEqualTo("0.5");
        assertThat(ResultFixture.render("{cnt.sum() / 2 - 1 / cnt.count():.1f}", T)).isNotEqualTo(ResultFixture.FAILED);
        assertThat(ResultFixture.render("{cnt.sum() - 4 / 2}", T)).isEqualTo("4");
    }

    // ===== 안 받는 것 =====

    @Nested
    @DisplayName("안 받는 것 — 표를 내는 것(모양)")
    class Frames {

        @Test
        void 표를_내는_메서드() {
            rejects("df.groupby('cnt')", "cnt.rolling(2)", "cnt.value_counts()",
                    "df.sort_values('cnt')", "cnt.describe()", "df.info()");
        }

        @Test
        @DisplayName("표 자체를 값으로 쓰려는 것 — 한 문장에 들어갈 수 없다")
        void 표_자체() {
            assertThat(ResultFixture.render("{df}", T)).isEqualTo(ResultFixture.FAILED);
            assertThat(ResultFixture.render("{Table1}", T)).isEqualTo(ResultFixture.FAILED);
            assertThat(ResultFixture.render("{cnt}", T)).isEqualTo(ResultFixture.FAILED);
        }
    }

    @Nested
    @DisplayName("안 받는 것 — 모양은 되나 프롬프트 근거가 없는 것")
    class NoEvidence {

        @Test
        @DisplayName("스칼라를 내지만 프롬프트에도 옛 테스트에도 없는 집계")
        void 근거없는_집계() {
            rejects("cnt.median()", "cnt.nunique()", "cnt.min()", "cnt.max()",
                    "cnt.unique()", "cnt.std()", "cnt.var()");
        }

        @Test
        @DisplayName("날짜 포맷팅 — 날짜는 값 그대로 나간다")
        void 날짜_접근자() {
            rejects("cnt.dt.year", "cnt.dt.strftime('%Y')");
        }
    }

    @Nested
    @DisplayName("안 받는 것 — 프롬프트가 명시적으로 금지한 것")
    class Forbidden {

        @Test
        @DisplayName("추가 필터링 (프롬프트 규칙 3)")
        void boolean_필터() {
            rejects("df[df['Table1.cnt'] > 1]", "Table1[Table1['cnt'] > 1]");
        }

        @Test
        @DisplayName("딕셔너리 중괄호 (프롬프트 규칙 4)")
        void dict() {
            rejects("{'a': 1}", "cnt.agg({'cnt': 'sum'})");
        }
    }

    @Nested
    @DisplayName("안 받는 것 — 문법 자체가 없는 것")
    class OutsideGrammar {

        @Test
        @DisplayName("lambda 가 필요한 것 — 옛 평가기에도 lambda 분기가 없어 오늘도 못 불렀다")
        void lambda() {
            rejects("cnt.apply(lambda v: v)", "cnt.map(str)", "filter(None, cnt)");
        }

        @Test
        void 컴프리헨션() {
            rejects("[v for v in cnt]", "[1, 2, 3]");
        }

        @Test
        void 슬라이스() {
            rejects("cnt.iloc[0:2]", "cnt.tolist()[0:2]");
        }

        @Test
        @DisplayName("허용 목록에 없는 호출은 이름을 알아도 못 부른다")
        void 임의_호출() {
            rejects("open('/etc/passwd')", "eval('1')", "__import__('os')", "print(cnt)");
        }

        @Test
        @DisplayName("호출 없는 메서드 참조 — 값이 아니라 함수가 된다")
        void 호출_없는_메서드() {
            rejects("cnt.sum", "cnt.tolist");
        }

        @Test
        void 문법_오류() {
            rejects("cnt +", "(cnt.sum()", "cnt..sum()", "");
        }
    }

    @Test
    @DisplayName("없는 이름·없는 컬럼은 조용히 0 이 되지 않는다")
    void 없는_이름() {
        rejects("nope", "df['Table1.nope'].sum()", "Table1['nope'].sum()", "df['Table9.cnt'].sum()");
    }

    @Test
    @DisplayName("표가 여럿이면 표를 밝히지 않은 참조를 거절한다 — 어느 표를 셌는지 알 수 없다")
    void 표가_여럿일_때의_맨이름() {
        Map<String, SqlResult> two = ResultFixture.named(
                "Table1", ResultFixture.column("cnt", ColumnType.INTEGER, 1),
                "Table2", ResultFixture.column("cnt", ColumnType.INTEGER, 9));
        for (String expression : List.of("cnt.sum()", "df['cnt'].sum()", "len(df)")) {
            assertThatThrownBy(() -> ResultFixture.evaluate(expression, two))
                    .as(expression)
                    .isInstanceOf(TemplateEvalException.class);
        }
        assertThat(ResultFixture.value("Table2['cnt'].sum()", two)).isEqualTo("9");
    }
}
