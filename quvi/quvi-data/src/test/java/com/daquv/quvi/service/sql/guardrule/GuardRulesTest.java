package com.daquv.quvi.service.sql.guardrule;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.service.sql.guardrule.GuardRules.Violation;
import com.daquv.quvi.sqlast.Expression;
import com.daquv.quvi.sqlast.SqlAst;
import com.daquv.quvi.sqlast.dialect.Dialect;

/**
 * Purpose: invariant — a Guard Rule is one line of the product's rule grammar judged on the syntax tree of the
 * physical SQL, not its text: a hint is a node whose name and numeric arguments a rule can bound, a hint-looking word
 * in a string or a plain comment is not one, and a line outside the grammar's vocabulary never becomes a rule.
 *
 * Rule: YJ-Q048
 */
class GuardRulesTest {

    private static final Dialect ORACLE = Dialect.of("oracle");

    private static List<Violation> check(String sql, GuardRule... rules) {
        Expression parsed = SqlAst.parseOne(sql, ORACLE);
        return GuardRules.check(parsed, List.of(rules));
    }

    private static GuardRule rule(String text) {
        return GuardRule.of(text, text, null);
    }

    @Test
    @DisplayName("a hint's numeric argument over the limit is refused, whichever position it holds")
    void boundsAHintsNumericArgument() {
        GuardRule cap = GuardRule.of("parallel cap", "arg hint PARALLEL <= 2", null);

        assertThat(check("SELECT /*+ PARALLEL(a 4) */ a.id FROM t a", cap))
                .singleElement().satisfies(v -> assertThat(v.message())
                        .contains("parallel cap").contains("PARALLEL(a 4)").contains("at most 2"));
        assertThat(check("SELECT /*+ PARALLEL(8) */ id FROM t", cap)).hasSize(1);
        assertThat(check("SELECT /*+ PARALLEL(2) */ id FROM t", cap)).isEmpty();
        assertThat(check("SELECT /*+ PARALLEL(a 2) PARALLEL(b 9) */ a.id FROM t a, u b", cap))
                .singleElement().satisfies(v -> assertThat(v.found()).contains("PARALLEL(b 9)"));
        assertThat(check("SELECT /*+ PARALLEL(a 99999999999999999999) */ a.id FROM t a", cap)).hasSize(1);
    }

    @Test
    @DisplayName("names are case-insensitive and glob with *, and other hints or tables are not judged")
    void filtersByName() {
        assertThat(check("SELECT /*+ parallel(a 9) INDEX(a ix) */ a.id FROM t a", rule("arg hint PARALLEL <= 2"))).hasSize(1);
        assertThat(check("SELECT /*+ INDEX(a 9) */ a.id FROM t a", rule("arg hint PARALLEL <= 2"))).isEmpty();
        assertThat(check("SELECT id FROM tmp_orders", rule("forbid table TMP_*"))).hasSize(1);
        assertThat(check("SELECT id FROM orders", rule("forbid table TMP_*"))).isEmpty();
        assertThat(check("SELECT id FROM audit_log", rule("forbid table ORDERS, AUDIT_LOG"))).hasSize(1);
        assertThat(check("SELECT id FROM scott.orders", rule("forbid table SCOTT.ORDERS"))).hasSize(1);
        assertThat(check("SELECT id FROM hr.orders", rule("forbid table SCOTT.ORDERS"))).isEmpty();
        assertThat(check("SELECT id FROM orders", rule("forbid table SCOTT.ORDERS"))).isEmpty();
        assertThat(check("SELECT id FROM hr.orders", rule("forbid table ORDERS"))).hasSize(1);
        assertThat(check("SELECT id FROM 주문내역", rule("forbid table 주문*"))).hasSize(1);
    }

    @Test
    @DisplayName("a name with a schema also matches a table written with a database in front of that schema")
    void matchesASchemaNameUnderADatabase() {
        Dialect postgres = Dialect.of("postgres");
        GuardRule noOrders = rule("forbid table SCOTT.ORDERS");

        assertThat(GuardRules.check(SqlAst.parseOne("SELECT id FROM mydb.scott.orders", postgres), List.of(noOrders)))
                .hasSize(1);
        assertThat(GuardRules.check(SqlAst.parseOne("SELECT id FROM mydb.hr.orders", postgres), List.of(noOrders)))
                .isEmpty();
        assertThat(GuardRules.check(SqlAst.parseOne("SELECT id FROM mydb.scott.orders", postgres),
                List.of(rule("forbid table SCOTT.*")))).hasSize(1);
        assertThat(GuardRules.check(SqlAst.parseOne("SELECT id FROM mydb.scott.orders", postgres),
                List.of(rule("forbid table MYDB.SCOTT.ORDERS")))).hasSize(1);
        assertThat(GuardRules.check(SqlAst.parseOne("SELECT id FROM scott.orders", postgres),
                List.of(rule("forbid table MYDB.SCOTT.ORDERS")))).isEmpty();
    }

    @Test
    @DisplayName("a word that only looks like a hint — in a literal or a plain comment — is not a hint node")
    void readsTheTreeNotTheText() {
        GuardRule noParallel = rule("forbid hint PARALLEL");

        assertThat(check("SELECT 'PARALLEL(a 4)' AS s FROM t", noParallel)).isEmpty();
        assertThat(check("SELECT /* PARALLEL(a 4) */ id FROM t", noParallel)).isEmpty();
        assertThat(check("SELECT /*+ PARALLEL(a 4) */ id FROM t", noParallel)).hasSize(1);
    }

    @Test
    @DisplayName("count compares the number of nodes in the whole statement, subqueries included")
    void countsAcrossTheStatement() {
        GuardRule joins = rule("count join <= 1");
        String two = "SELECT a.id FROM a JOIN b ON a.id = b.id JOIN c ON a.id = c.id";
        String nested = "SELECT a.id FROM a JOIN b ON a.id = b.id WHERE a.id IN (SELECT x.id FROM x JOIN y ON x.id = y.id)";

        assertThat(check(two, joins)).singleElement().satisfies(v -> assertThat(v.found()).isEqualTo("found 2, at most 1 allowed (join)"));
        assertThat(check(nested, joins)).hasSize(1);
        assertThat(check("SELECT a.id FROM a JOIN b ON a.id = b.id", joins)).isEmpty();
        assertThat(check("SELECT /*+ PARALLEL(a 2) PARALLEL(b 2) PARALLEL(c 2) */ a.id FROM a, b, c", rule("count hint PARALLEL <= 2")))
                .hasSize(1);
        assertThat(check("SELECT id FROM a", rule("count table >= 2"))).hasSize(1);
        assertThat(check("SELECT id FROM a", rule("count table = 1"))).isEmpty();
    }

    @Test
    @DisplayName("without looks for the clause on the node and on the query block it sits in")
    void withoutReadsTheNodeAndItsBlock() {
        GuardRule unboundedScan = rule("forbid table ORDERS without where");
        GuardRule cartesian = rule("forbid join without on");

        assertThat(check("SELECT id FROM orders", unboundedScan)).singleElement()
                .satisfies(v -> assertThat(v.message()).contains("found table orders without WHERE").contains("Add a WHERE clause"));
        assertThat(check("SELECT id FROM orders WHERE id = 1", unboundedScan)).isEmpty();
        assertThat(check("SELECT o.id FROM (SELECT id FROM orders) o WHERE o.id = 1", unboundedScan)).hasSize(1);
        assertThat(check("SELECT a.id FROM a CROSS JOIN b", cartesian)).hasSize(1);
        assertThat(check("SELECT a.id FROM a JOIN b ON a.id = b.id", cartesian)).isEmpty();
        assertThat(check("SELECT a.id FROM a JOIN b USING (id)", cartesian)).isEmpty();
        assertThat(check("SELECT a.id FROM a, b WHERE a.id = b.id", cartesian)).isEmpty();
        assertThat(check("SELECT a.id FROM a, b", cartesian)).hasSize(1);
    }

    @Test
    @DisplayName("depth counts how deep nodes of the same condition nest")
    void depthCountsNesting() {
        GuardRule shallow = rule("depth subquery <= 1");

        assertThat(check("SELECT id FROM (SELECT id FROM (SELECT id FROM t) x) y", shallow)).singleElement()
                .satisfies(v -> assertThat(v.found()).contains("nested 2 deep"));
        assertThat(check("SELECT id FROM (SELECT id FROM t) x", shallow)).isEmpty();
        assertThat(check("SELECT id FROM t", shallow)).isEmpty();
    }

    @Test
    @DisplayName("forbid and require read the named nodes; a function call is not a hint item")
    void forbidAndRequire() {
        GuardRule noAudit = GuardRule.of("no audit table", "forbid table AUDIT_LOG", "Read the summary table instead.");
        GuardRule needsSubquery = rule("require subquery");
        GuardRule noCount = rule("forbid function COUNT");

        assertThat(check("SELECT id FROM audit_log", noAudit)).singleElement()
                .satisfies(v -> assertThat(v.message()).contains("Read the summary table instead."));
        assertThat(check("SELECT id FROM orders", noAudit)).isEmpty();
        assertThat(check("SELECT id FROM orders", needsSubquery)).hasSize(1);
        assertThat(check("SELECT id FROM (SELECT id FROM orders) t", needsSubquery)).isEmpty();
        assertThat(check("SELECT /*+ PARALLEL(a 4) */ COUNT(*) FROM t a", noCount)).hasSize(1);
        assertThat(check("SELECT /*+ PARALLEL(a 4) */ id FROM t a", noCount)).isEmpty();
        assertThat(check("SELECT id FROM t CONNECT BY PRIOR id = parent_id", rule("forbid connect"))).hasSize(1);
    }

    @Test
    @DisplayName("a function is named as SQL spells it, even when the parser reads it into a node of its own")
    void namesAFunctionAsSqlSpellsIt() {
        assertThat(check("SELECT ROW_NUMBER() OVER (ORDER BY id) FROM t", rule("forbid function ROW_NUMBER")))
                .singleElement().satisfies(v -> assertThat(v.found()).contains("ROW_NUMBER"));
        assertThat(check("SELECT STDDEV_SAMP(x), VAR_SAMP(x) FROM t", rule("count function *_SAMP <= 1"))).hasSize(1);
        assertThat(check("SELECT SUBSTR(name, 1, 2) FROM t", rule("forbid function SUBSTR"))).hasSize(1);
        assertThat(check("SELECT CEILING(x) FROM t", rule("forbid function CEILING"))).hasSize(1);
        assertThat(check("SELECT CEIL(x) FROM t", rule("forbid function CEILING"))).hasSize(1);
        assertThat(check("SELECT CURRENT_DATE FROM dual", rule("forbid function CURRENT_DATE"))).hasSize(1);
        assertThat(check("SELECT SYSDATE FROM dual", rule("forbid function SYSDATE"))).hasSize(1);
        assertThat(check("SELECT SYSDATE FROM dual", rule("forbid function CURRENT_TIMESTAMP"))).isEmpty();
        assertThat(check("SELECT ROWNUMBER(x) FROM t", rule("forbid function ROW_NUMBER"))).isEmpty();
    }

    @Test
    @DisplayName("the WHEN branches of a CASE are not function calls")
    void caseBranchesAreNotFunctionCalls() {
        String sql = "SELECT CASE WHEN a = 1 THEN 'x' WHEN a = 2 THEN 'y' END, UPPER(b) FROM t";

        assertThat(check(sql, rule("count function <= 1"))).isEmpty();
        assertThat(check(sql, rule("forbid function IF"))).isEmpty();
        assertThat(check(sql, rule("forbid case"))).hasSize(1);
    }

    @Test
    @DisplayName("every violated rule is reported, in the order the rules were given; none violated gives none")
    void reportsEveryViolatedRuleInOrder() {
        GuardRule noParallel = GuardRule.of("no parallel", "forbid hint PARALLEL", null);
        GuardRule noJoin = GuardRule.of("no join", "forbid join", null);

        assertThat(check("SELECT /*+ PARALLEL(a 4) */ a.id FROM a JOIN b ON a.id = b.id", noJoin, noParallel))
                .extracting(v -> v.rule().name()).containsExactly("no join", "no parallel");
        assertThat(check("SELECT id FROM a", noJoin, noParallel)).isEmpty();
        assertThat(GuardRules.check(null, List.of(noJoin))).isEmpty();
    }

    @Test
    @DisplayName("the same condition reads back as one text, whatever case and spacing it was written in")
    void writesOneText() {
        assertThat(GuardRuleCondition.parse("  COUNT  Hint parallel<=2 ").text()).isEqualTo("count hint PARALLEL <= 2");
        assertThat(GuardRuleCondition.parse("forbid table tmp_*,audit_log WITHOUT Where").text())
                .isEqualTo("forbid table TMP_*, AUDIT_LOG without where");
    }

    @Test
    @DisplayName("a line outside the grammar's vocabulary never becomes a rule, and the refusal says why")
    void refusesWhatTheGrammarDoesNot() {
        assertThatThrownBy(() -> rule("block hint PARALLEL")).hasMessageContaining("is not an assertion");
        assertThatThrownBy(() -> rule("forbid index")).hasMessageContaining("is not a target");
        assertThatThrownBy(() -> rule("forbid join A")).hasMessageContaining("no name to filter by");
        assertThatThrownBy(() -> rule("count hint PARALLEL")).hasMessageContaining("a comparison");
        assertThatThrownBy(() -> rule("count hint PARALLEL <= x")).hasMessageContaining("not a whole number");
        assertThatThrownBy(() -> rule("forbid hint FULL <= 3")).hasMessageContaining("takes no comparison");
        assertThatThrownBy(() -> rule("arg join <= 3")).hasMessageContaining("only a hint or a function");
        assertThatThrownBy(() -> rule("arg hint <= 3")).hasMessageContaining("needs the name");
        assertThatThrownBy(() -> rule("forbid table T without index")).hasMessageContaining("is not a clause");
        assertThatThrownBy(() -> rule("forbid table T,")).hasMessageContaining("name is missing");
        assertThatThrownBy(() -> rule("forbid column T.ID")).hasMessageContaining("only a table name takes a schema");
        assertThatThrownBy(() -> rule("forbid table T; drop")).hasMessageContaining("cannot read");
        assertThatThrownBy(() -> GuardRule.of("x", " ", null)).hasMessageContaining("empty");
        assertThatThrownBy(() -> GuardRule.of("cap", "count hint", null)).hasMessageStartingWith("Guard Rule `cap`:");
        assertThatThrownBy(() -> GuardRule.of(" ", "forbid join", null)).hasMessageContaining("needs a name");
    }
}
