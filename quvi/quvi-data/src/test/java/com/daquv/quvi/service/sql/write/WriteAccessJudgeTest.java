package com.daquv.quvi.service.sql.write;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.daquv.quvi.entity.AccessRuleType;
import com.daquv.quvi.service.sql.access.RequestAttributes;
import com.daquv.quvi.service.sql.analyze.WriteBreakdown;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — a write is judged against the requester's Request Attributes: a `deny` rule closes the table it
 * stands on unless its condition is true, and a conditional `column` rule that is not true for the requester makes
 * every use of its hidden columns a refusal — as a target, a value, a condition, an unnamed `*`, or an INSERT with no
 * column list, the insert branch of a MERGE included. A statement that cannot be read is taken to use them, and a table the requester is let into refuses
 * nothing.
 *
 * Rule: SX-C6, AS-I15, AS-I20
 */
class WriteAccessJudgeTest {

    private static final WriteFenceLocator.Rule DENY = new WriteFenceLocator.Rule("payroll", AccessRuleType.DENY,
            "{{groups}} IN ('hr')", Map.of());
    private static final WriteFenceLocator.Rule HIDE_SALARY = new WriteFenceLocator.Rule("payroll",
            AccessRuleType.COLUMN, "{{groups}} IN ('hr')", Map.of("salary", "payroll.salary"));

    private static final RequestAttributes HR = RequestAttributes.of(Map.of("groups", List.of("hr")));
    private static final RequestAttributes OTHER = RequestAttributes.of(Map.of("groups", List.of("sales")));

    private static WriteAccessJudge.Verdict judge(List<WriteFenceLocator.Rule> rules, String sql,
            RequestAttributes attributes) {
        return WriteAccessJudge.judge(rules, WriteBreakdown.extract(sql, "postgres"), "postgres", attributes);
    }

    @Test
    void aDenyRuleClosesTheTableUnlessItsConditionIsTrueForTheRequester() {
        String sql = "UPDATE payroll SET note = 'x' WHERE id = 1";

        assertThat(judge(List.of(DENY), sql, OTHER).tableClosed()).isTrue();
        assertThat(judge(List.of(DENY), sql, HR).refused()).isFalse();
    }

    @Test
    void aConditionNoValueCanFillClosesTheTable() {
        assertThat(judge(List.of(DENY), "DELETE FROM payroll WHERE id = 1", RequestAttributes.empty()).tableClosed())
                .isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "UPDATE payroll SET salary = 1 WHERE id = 1",
            "UPDATE payroll SET note = 'x' WHERE salary > 10",
            "UPDATE payroll SET note = salary",
            "INSERT INTO payroll (id, salary) VALUES (1, 2)",
            "INSERT INTO payroll VALUES (1, 2)",
            "MERGE INTO payroll p USING staff s ON p.id = s.id WHEN NOT MATCHED THEN INSERT VALUES (s.id, 2)",
            "MERGE INTO hr.payroll USING staff s ON payroll.id = s.id WHEN MATCHED THEN UPDATE SET note = 'x' "
                    + "WHEN NOT MATCHED THEN INSERT VALUES (s.id, 2)",
            "INSERT INTO archive SELECT * FROM payroll",
            "INSERT INTO archive SELECT p.* FROM payroll p",
            "DELETE FROM payroll WHERE salary > 10",
            "DELETE FROM payroll WHERE id IN (SELECT id FROM payroll WHERE SALARY > 1)"})
    void aHiddenColumnUsedAnywhereIsRefused(String sql) {
        WriteAccessJudge.Verdict verdict = judge(List.of(HIDE_SALARY), sql, OTHER);

        assertThat(verdict.refused()).isTrue();
        assertThat(verdict.hidden()).containsExactly("payroll.salary");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "UPDATE payroll SET note = 'x' WHERE id = 1",
            "DELETE FROM payroll WHERE id = 1",
            "INSERT INTO payroll (id, note) VALUES (1, 'salary')",
            "UPDATE payroll SET note = 'x' WHERE id IN (SELECT count(*) FROM payroll)",
            "MERGE INTO payroll p USING staff s ON p.id = s.id WHEN NOT MATCHED THEN INSERT (id, note) VALUES (s.id, 'x')",
            "MERGE INTO payroll p USING staff s ON p.id = s.id WHEN NOT MATCHED THEN INSERT DEFAULT VALUES",
            "MERGE INTO archive a USING payroll p ON a.id = p.id WHEN NOT MATCHED THEN INSERT VALUES (p.id)",
            "INSERT INTO archive (id) VALUES (1)"})
    void aStatementThatNeverUsesAHiddenColumnPasses(String sql) {
        assertThat(judge(List.of(HIDE_SALARY), sql, OTHER).refused()).isFalse();
    }

    @Test
    void aHiddenColumnIsNoRefusalToARequesterTheConditionHolds() {
        assertThat(judge(List.of(HIDE_SALARY), "UPDATE payroll SET salary = 1", HR).refused()).isFalse();
    }

    @Test
    void aStatementThatCannotBeReadIsTakenToUseTheHiddenColumn() {
        WriteAccessJudge.Verdict verdict = judge(List.of(HIDE_SALARY), "CALL raise_salaries()", OTHER);

        assertThat(verdict.unreadable()).isTrue();
        assertThat(verdict.refused()).isTrue();
    }

    @Test
    void theSameWriteIsJudgedAgainWhenAnotherRequesterCallsIt() {
        String sql = "UPDATE payroll SET salary = 1";

        assertThat(judge(List.of(HIDE_SALARY), sql, OTHER).refused()).isTrue();
        assertThat(judge(List.of(HIDE_SALARY), sql, HR).refused()).isFalse();
    }
}
