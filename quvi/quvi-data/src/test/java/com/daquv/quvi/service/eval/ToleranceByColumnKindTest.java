package com.daquv.quvi.service.eval;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.dto.eval.EvalOptions;
import com.daquv.quvi.dto.eval.SqlEvalResult;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — tolerance 를 아무도 정하지 않으면 gold SQL 이 저장된 컬럼을 그대로 읽는 열은 정확히 비교하고
 * 계산한(집계·식) 열은 0.01 안에서 비교한다. 열 종류는 gold 만 정하고, 정한 tolerance 는 모든 열에 그 값이다.
 * 읽지 못한 gold 와 CTE 로 감싼 집계는 계산한 열로 남는다.
 *
 * Rule: SE-I4
 */
class ToleranceByColumnKindTest {

    private static final String PLAIN_GOLD = "SELECT id, rate FROM loan";
    private static final String SUM_GOLD = "SELECT id, SUM(amount) AS rate FROM loan GROUP BY id";

    @Test
    void aPlainColumnIsComparedExactlyByDefault() {
        assertThat(pass(PLAIN_GOLD, "SELECT id, rate FROM loan", "0.123", "0.125")).isFalse();
        assertThat(pass(PLAIN_GOLD, "SELECT id, rate FROM loan", "0.123", "0.123")).isTrue();
    }

    @Test
    void aRenamedPlainColumnIsStillPlain() {
        String gold = "SELECT id, rate AS r FROM loan";
        SqlEvalResult ev = ResultComparison.compare(gold, gold, "postgres",
                rows("r", "0.123"), rows("r", "0.125"), EvalOptions.builder().build(), null);
        assertThat(ev.isPass()).isFalse();
    }

    @Test
    void aPlainColumnRenamedOverACteOrDerivedTableIsStillPlain() {
        for (String gold : List.of(
                "WITH x AS (SELECT id, rate FROM loan) SELECT id, rate AS r FROM x",
                "SELECT id, rate AS r FROM (SELECT id, rate FROM loan) x",
                "WITH x AS (SELECT id, rate AS a FROM loan), y AS (SELECT id, a AS b FROM x) SELECT id, b AS r FROM y",
                "WITH x AS (SELECT id, rate AS a FROM loan), y AS (SELECT id, a AS r FROM x) SELECT * FROM y",
                "WITH x AS (SELECT id, rate AS r FROM loan) SELECT id, (r) FROM x")) {
            assertThat(passRenamed(gold, "0.123", "0.125")).as(gold).isFalse();
            assertThat(passRenamed(gold, "0.123", "0.123")).as(gold).isTrue();
        }
    }

    @Test
    void anAggregateRenamedToAStoredColumnsNameOverACteStaysComputed() {
        // 안쪽의 저장된 컬럼 r 은 결과에서 id 이고, 결과의 r 은 집계다 — 안쪽 이름으로 종류를 정하면 뒤바뀐다.
        String gold = "WITH x AS (SELECT r, SUM(amount) AS total FROM loan GROUP BY r) SELECT r AS id, total AS r FROM x";
        assertThat(passRenamed(gold, "100.000", "100.005")).isTrue();
        assertThat(passRenamed(gold, "100.000", "100.020")).isFalse();
    }

    @Test
    void aComputedColumnIsComparedWithinZeroPointZeroOneByDefault() {
        assertThat(pass(SUM_GOLD, "SELECT id, SUM(amount) AS rate FROM loan GROUP BY id", "100.000", "100.005")).isTrue();
        assertThat(pass(SUM_GOLD, "SELECT id, SUM(amount) AS rate FROM loan GROUP BY id", "100.000", "100.020")).isFalse();
    }

    @Test
    void aCastIsComputedBecauseItChangesTheStoredValue() {
        String gold = "SELECT id, CAST(rate AS DECIMAL(10,2)) AS rate FROM loan";
        assertThat(pass(gold, gold, "0.12", "0.125")).isTrue();
    }

    @Test
    void theGoldDecidesTheKindNotThePred() {
        // gold 가 집계한 열은 pred 가 저장된 컬럼을 읽어도 계산한 열이다.
        assertThat(pass(SUM_GOLD, PLAIN_GOLD, "100.000", "100.005")).isTrue();
        // gold 가 저장된 컬럼을 읽으면 pred 가 집계해도 정확히 비교한다.
        assertThat(pass(PLAIN_GOLD, SUM_GOLD, "100.000", "100.005")).isFalse();
    }

    @Test
    void aSetToleranceReplacesBothDefaults() {
        EvalOptions loose = EvalOptions.builder().tolerance(0.01).build();
        EvalOptions strict = EvalOptions.builder().tolerance(0.0).build();
        assertThat(pass(PLAIN_GOLD, PLAIN_GOLD, "0.123", "0.125", loose)).isTrue();
        assertThat(pass(SUM_GOLD, SUM_GOLD, "100.000", "100.005", strict)).isFalse();
    }

    @Test
    void anAggregateInsideACteStaysComputedWhenTheOuterBlockOnlyPicksColumns() {
        // 바깥은 컬럼만 고르지만 조건이 걸려 벗겨지지 않는다 — 안쪽이 집계라 저장된 컬럼이 아니다.
        String gold = "WITH x AS (SELECT id, SUM(amount) AS rate FROM loan GROUP BY id) "
                + "SELECT id, rate FROM x WHERE rate > 0";
        assertThat(pass(gold, gold, "100.000", "100.005")).isTrue();
    }

    @Test
    void aCastInTheOuterBlockOverACteIsComputedLikeTheUnwrappedGold() {
        // 감싸는 방식이 열 종류를 바꾸면 안 된다 — 바깥의 캐스트는 안쪽 컬럼을 그대로 읽는 것이 아니다.
        String wrapped = "WITH x AS (SELECT id, rate FROM loan) "
                + "SELECT id, CAST(rate AS DECIMAL(10,2)) AS rate FROM x";
        assertThat(pass(wrapped, wrapped, "0.12", "0.125")).isTrue();
    }

    @Test
    void aGoldThatCannotBeReadKeepsTheComputedDefault() {
        assertThat(pass("this is not sql", "SELECT id, rate FROM loan", "0.123", "0.125")).isTrue();
    }

    @Test
    void aSelectStarIsNotReadAsPlain() {
        assertThat(pass("SELECT * FROM loan", "SELECT * FROM loan", "0.123", "0.125")).isTrue();
    }

    @Test
    void anAssembledGoldReadsNoColumnAsPlainBecauseItsFragmentsLookLikeStoredTables() {
        // 조각으로 나뉜 gold 의 조립 문장은 집계한 조각이 적재된 표 이름으로 보인다 — 읽으면 집계 열이 plain 으로 떨어진다.
        String assembly = "SELECT id, rate FROM fragment_1";
        SqlEvalResult read = ResultComparison.compare(assembly, assembly, "duckdb",
                rows("rate", "100.000"), rows("rate", "100.005"), EvalOptions.builder().build(), null, null, true);
        SqlEvalResult notRead = ResultComparison.compare(assembly, assembly, "duckdb",
                rows("rate", "100.000"), rows("rate", "100.005"), EvalOptions.builder().build(), null, null, false);
        assertThat(read.isPass()).isFalse();
        assertThat(notRead.isPass()).isTrue();
    }

    private static boolean passRenamed(String sql, String goldRate, String predRate) {
        return ResultComparison.compare(sql, sql, "postgres",
                rows("r", goldRate), rows("r", predRate), EvalOptions.builder().build(), null).isPass();
    }

    private static boolean pass(String goldSql, String predSql, String goldRate, String predRate) {
        return pass(goldSql, predSql, goldRate, predRate, EvalOptions.builder().build());
    }

    private static boolean pass(String goldSql, String predSql, String goldRate, String predRate, EvalOptions options) {
        SqlEvalResult ev = ResultComparison.compare(goldSql, predSql, "postgres",
                rows("rate", goldRate), rows("rate", predRate), options, null);
        return ev.isPass();
    }

    private static SqlResult rows(String rateColumn, String rate) {
        List<ColumnHeader> cols = List.of(new ColumnHeader("id", ColumnType.INTEGER),
                new ColumnHeader(rateColumn, ColumnType.DECIMAL));
        return new SqlResult(cols, new ArrayList<>(List.<Object[]>of(new Object[]{1, new BigDecimal(rate)})));
    }
}
