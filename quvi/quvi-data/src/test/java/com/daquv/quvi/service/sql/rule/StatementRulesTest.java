package com.daquv.quvi.service.sql.rule;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.EnumSet;
import java.util.stream.Stream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;

/**
 * Purpose: invariant — {@code select-star} 는 출력 목록에 {@code *} 나 {@code t.*} 가 든 SELECT 만 거절한다(서브쿼리·CTE 포함).
 * {@code COUNT(*)} 와 {@code EXISTS (SELECT * …)} 는 컬럼을 펴지 않으므로 거절하지 않는다. 쓰기와 여러 문장 안의 SELECT 도
 * 똑같이 판정한다. 규칙이 꺼졌거나 읽지 못한 문장은 판정하지 않는다.
 *
 * Rule: DB-C11, SX-C7
 */
class StatementRulesTest {

    private static DbSource withRules(String stored) {
        return DbSource.builder().id(1L).dbType(DbType.POSTGRESQL).connectionType(ConnectionType.JDBC)
                .statementRules(stored).build();
    }

    private static final DbSource ON = withRules("select-star");

    static Stream<Arguments> refused() {
        return Stream.of(
                Arguments.of("SELECT * FROM orders"),
                Arguments.of("select o.* from orders o"),
                Arguments.of("SELECT id, * FROM orders"),
                Arguments.of("SELECT a FROM (SELECT * FROM orders) t"),
                Arguments.of("WITH c AS (SELECT * FROM orders) SELECT a FROM c"),
                Arguments.of("SELECT a FROM x UNION ALL SELECT * FROM y"),
                Arguments.of("SELECT a FROM x WHERE id IN (SELECT * FROM y)"),
                Arguments.of("INSERT INTO t SELECT * FROM orders"),
                Arguments.of("INSERT INTO t (a) WITH c AS (SELECT * FROM orders) SELECT a FROM c"),
                Arguments.of("CREATE TABLE t AS SELECT * FROM orders"),
                Arguments.of("CREATE VIEW v AS SELECT o.* FROM orders o"),
                Arguments.of("UPDATE t SET a = 1 WHERE id IN (SELECT * FROM y)"),
                Arguments.of("DELETE FROM t WHERE id IN (SELECT * FROM y)"),
                Arguments.of("MERGE INTO t USING (SELECT * FROM y) s ON t.id = s.id "
                        + "WHEN MATCHED THEN UPDATE SET a = s.a"),
                Arguments.of("SELECT * FROM a; SELECT * FROM b"),
                Arguments.of("DELETE FROM t WHERE id = 1; INSERT INTO t SELECT * FROM orders"),
                Arguments.of("SELEC a FRM b; SELECT * FROM a"));
    }

    @ParameterizedTest
    @MethodSource("refused")
    @DisplayName("출력 목록의 * · t.* 는 어디에 있든 거절하고, 컬럼을 명시해 다시 쓰라고 안내한다")
    void refusesAStarInTheOutputList(String sql) {
        String reason = StatementRules.check(ON, sql);

        assertThat(reason).contains("select-star").contains("Name the columns");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "SELECT id, name FROM orders",
            "SELECT COUNT(*) FROM orders",
            "SELECT COUNT(*) AS n, MAX(id) FROM orders",
            "SELECT a FROM orders o WHERE EXISTS (SELECT * FROM items i WHERE i.oid = o.id)",
            "SELECT a FROM orders WHERE 2 * 3 > b",
            "INSERT INTO t (a, n) SELECT a, COUNT(*) FROM orders GROUP BY a",
            "DELETE FROM t WHERE EXISTS (SELECT * FROM items i WHERE i.oid = t.id)",
            "DELETE FROM t WHERE id = 1 RETURNING *",
            "SELECT a FROM x; SELECT b FROM y"})
    @DisplayName("컬럼을 펴지 않는 * 는 거절하지 않는다 — COUNT(*), EXISTS 아래, 곱셈, SELECT 밖")
    void leavesAStarThatExpandsNoColumn(String sql) {
        assertThat(StatementRules.check(ON, sql)).isNull();
    }

    @Test
    @DisplayName("규칙이 꺼진 DB Source 는 같은 문장을 거절하지 않는다 — 기본은 모두 꺼짐")
    void offByDefault() {
        assertThat(StatementRules.check(withRules(null), "SELECT * FROM orders")).isNull();
        assertThat(StatementRules.check(withRules(""), "SELECT * FROM orders")).isNull();
    }

    @Test
    @DisplayName("읽지 못한 문장은 판정하지 않는다 — 읽기 전용 판정이 그대로 다룬다")
    void doesNotJudgeWhatItCannotRead() {
        assertThat(StatementRules.check(ON, "SELEC * FRM")).isNull();
        assertThat(StatementRules.check(ON, "  ")).isNull();
        assertThat(StatementRules.check(null, "SELECT * FROM orders")).isNull();
    }

    @Test
    @DisplayName("저장된 키는 모르는 키를 건너뛰고, 같은 집합은 같은 값으로 저장된다 — 빈 집합은 null")
    void storedKeysRoundTrip() {
        assertThat(StatementRules.parse(" select-star , gone-rule ,")).containsExactly(StatementRule.SELECT_STAR);
        assertThat(StatementRules.parse(null)).isEmpty();
        assertThat(StatementRules.serialize(EnumSet.of(StatementRule.SELECT_STAR))).isEqualTo("select-star");
        assertThat(StatementRules.serialize(EnumSet.noneOf(StatementRule.class))).isNull();
    }
}
