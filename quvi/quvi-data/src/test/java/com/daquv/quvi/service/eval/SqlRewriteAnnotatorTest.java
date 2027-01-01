package com.daquv.quvi.service.eval;

import com.daquv.quvi.dto.query.ExecutionRewrite;
import com.daquv.quvi.dto.eval.TurnOutcome;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — <b>작성 원문 + 변형 목록으로 실행문을 되돌릴 수 있어야 하고, 그 되돌림을
 * 보여준 결과는 여전히 유효한 SQL 이어야 한다.</b>
 *
 * <p>실행문을 어디에도 보관하지 않는 것이 이 표면의 전제다. 그래서 붙는 것은 주석이어야 한다 —
 * 복사해 그대로 실행할 수 있어야 하고, 화면과 agent 가 <b>같은 이 함수의 출력</b>을 본다.
 * 각자 렌더하면 "화면에서 본 것"과 "에이전트가 받은 것"을 대조할 수 없게 된다.
 *
 * Rule: SE-I46, TI-I33
 */
@DisplayName("실행 직전 변형 주석")
class SqlRewriteAnnotatorTest {

    private static final String SQL = "SELECT * FROM TB_ORDER WHERE DT = '{today}'";

    @Test
    @DisplayName("변형이 없으면 원문을 그대로 돌려준다 — 빈 주석 블록을 붙이지 않는다")
    void noRewrites_returnsOriginal() {
        assertThat(SqlRewriteAnnotator.annotate(SQL, List.of())).isEqualTo(SQL);
        assertThat(SqlRewriteAnnotator.annotate(SQL, null)).isEqualTo(SQL);
    }

    @Test
    @DisplayName("붙인 뒤에도 원문 줄은 그대로고, 추가된 줄은 전부 SQL 주석이다")
    void annotated_isStillValidSql() {
        String out = SqlRewriteAnnotator.annotate(SQL, List.of(
                ExecutionRewrite.date("{today}", "20260831"),
                new ExecutionRewrite(ExecutionRewrite.Kind.CODE, "정기예적금", "004528", "ACCT_DV"),
                ExecutionRewrite.sl("주문요약", "TB_ORDER", null),
                ExecutionRewrite.accessRule("DEPT_CD = '01'", "TB_ORDER")));

        List<String> lines = Arrays.asList(out.split("\n"));
        assertThat(lines.get(0)).isEqualTo(SQL);
        assertThat(lines.subList(1, lines.size()))
                .allSatisfy(line -> assertThat(line).startsWith("--"));
    }

    @Test
    @DisplayName("여러 줄 값도 주석 안에 머문다 — 둘째 줄이 주석 밖으로 나가 실행문에 붙지 않는다")
    void multiLineValues_stayInsideComment() {
        String out = SqlRewriteAnnotator.annotate(SQL, List.of(
                ExecutionRewrite.accessRule("DEPT_CD = '01'\nOR 1 = 1", "TB_ORDER"),
                ExecutionRewrite.sl("순매출", "SUM(AMT)\r\n  - SUM(RET_AMT)", "TB_ORDER\nX")));

        List<String> lines = Arrays.asList(out.split("\\R"));
        assertThat(lines).hasSize(4); // 원문 + 헤더 + 2건
        assertThat(lines.subList(1, lines.size()))
                .allSatisfy(line -> assertThat(line).startsWith("--"));
        assertThat(out).contains("+ DEPT_CD = '01' OR 1 = 1");
    }

    @Test
    @DisplayName("치환은 from → to 로, 주입은 + 로 적힌다 — from 유무가 소비자 계약이다")
    void substitutionAndInjection_readDifferently() {
        String out = SqlRewriteAnnotator.annotate(SQL, List.of(
                ExecutionRewrite.date("{today}", "20260831"),
                ExecutionRewrite.accessRule("DEPT_CD = '01'", "TB_ORDER")));

        assertThat(out).contains("{today} → 20260831");
        assertThat(out).contains("+ DEPT_CD = '01'");
        // 주입 대상 테이블은 괄호로 — 원문에 앵커가 없어 자리 대신 대상을 보여준다.
        assertThat(out).contains("(TB_ORDER)");
    }

    @Test
    @DisplayName("to 가 비어 있는 항목은 건너뛴다 — 아무것도 말하지 않는 줄을 만들지 않는다")
    void blankTarget_isSkipped() {
        String out = SqlRewriteAnnotator.annotate(SQL, Arrays.asList(
                new ExecutionRewrite(ExecutionRewrite.Kind.CODE, "a", null, null),
                new ExecutionRewrite(ExecutionRewrite.Kind.CODE, "b", "  ", null),
                ExecutionRewrite.date("{today}", "20260831")));

        assertThat(out.split("\n")).hasSize(3); // 원문 + 헤더 + 1건
        assertThat(out).doesNotContain("a →").doesNotContain("b →");
    }

    @Test
    @DisplayName("멀티턴도 턴마다 같은 주석을 받는다 — 단일턴에서만 보이면 안 된다")
    void turns_areAnnotatedToo() {
        List<TurnOutcome> out = SqlRewriteAnnotator.annotateTurns(List.of(
                turn(0), turn(1)));

        assertThat(out).allSatisfy(t -> {
            assertThat(t.getPredSql()).contains("+ DEPT_CD = '01'");
            assertThat(t.getGoldSql()).contains("{today} → 20260831");
        });
    }

    @Test
    @DisplayName("원본 턴은 그대로 둔다 — 제자리에서 덮으면 재조회 때 주석이 이중으로 붙는다")
    void turns_areNotMutatedInPlace() {
        TurnOutcome original = turn(0);

        SqlRewriteAnnotator.annotateTurns(List.of(original));

        assertThat(original.getPredSql()).isEqualTo(SQL);
        assertThat(original.getGoldSql()).isEqualTo(SQL);
    }

    private static TurnOutcome turn(int index) {
        return TurnOutcome.builder()
                .turnIndex(index)
                .predSql(SQL)
                .predRewrites(List.of(ExecutionRewrite.accessRule("DEPT_CD = '01'", "TB_ORDER")))
                .goldSql(SQL)
                .goldRewrites(List.of(ExecutionRewrite.date("{today}", "20260831")))
                .build();
    }
}
