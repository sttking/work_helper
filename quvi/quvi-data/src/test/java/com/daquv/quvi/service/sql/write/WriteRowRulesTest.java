package com.daquv.quvi.service.sql.write;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.service.sql.access.RequestAttributes;

import static com.daquv.quvi.service.sql.write.WriteRowRuleFixtures.POSTGRES;
import static com.daquv.quvi.service.sql.write.WriteRowRuleFixtures.hold;
import static com.daquv.quvi.service.sql.write.WriteRowRuleFixtures.person;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — a write to a table with a row rule carries the predicate a read of that table gets: an UPDATE or
 * a DELETE in its WHERE, whole beside the written condition, and an INSERT or an UPDATE as the answer it returns for
 * each row it leaves. A shape it cannot hold that way is refused, never run without the rule: another table beside the
 * target, the target read again by the statement or by the rule, a clause it does not know, a value the request does not carry, another engine.
 *
 * Rule: SX-C6
 */
class WriteRowRulesTest {

    private static final RequestAttributes USER = person("user1@example.com", "staff");

    private static String held(String sql) {
        WriteRowRules.Held held = hold(POSTGRES, sql, USER);
        assertThat(held.refusal()).isNull();
        return held.statements().get(held.statements().size() - 1).sql();
    }

    @Test
    void theWrittenConditionStaysWholeBesideTheRule() {
        String sql = held("UPDATE claims SET status = 'sent' WHERE claim_id = 1 OR claim_id = 2");

        assertThat(sql).startsWith("UPDATE claims SET status = 'sent' WHERE (claim_id = 1 OR claim_id = 2) AND (")
                .contains("'user1@example.com'", " RETURNING (").doesNotContain("{{");
    }

    @Test
    void aWriteOfEveryRowGetsTheRuleAsItsCondition() {
        assertThat(held("DELETE FROM claims")).startsWith("DELETE FROM claims WHERE (").doesNotContain("RETURNING");
        assertThat(held("UPDATE claims SET status = 'x'")).contains("SET status = 'x' WHERE (");
    }

    @Test
    void anInsertAnswersForEachRow() {
        WriteRowRules.Held held = hold(POSTGRES, "INSERT INTO claims (claim_id, email) VALUES (1, 'user1@example.com')", USER);

        assertThat(held.statements()).singleElement().satisfies(s -> {
            assertThat(s.answersRows()).isTrue();
            assertThat(s.sql()).contains("VALUES (1, 'user1@example.com') RETURNING (");
        });
    }

    @Test
    void aStatementOnAnotherTableIsLeftAsWritten() {
        WriteRowRules.Held held = hold(POSTGRES, "UPDATE notes SET content = 'x'; DELETE FROM claims WHERE claim_id = 1", USER);

        assertThat(held.statements()).hasSize(2);
        assertThat(held.statements().get(0)).isEqualTo(new WriteRowRules.Statement("UPDATE notes SET content = 'x'", false));
        assertThat(held.statements().get(1).sql()).contains("'user1@example.com'");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "UPDATE claims AS c SET status = 'x'",
            "UPDATE claims SET status = n.content FROM notes n",
            "UPDATE claims SET status = (SELECT max(status) FROM claims)",
            "UPDATE claims SET status = 'x' RETURNING email",
            "UPDATE notes SET content = (SELECT max(email) FROM claims)",
            "DELETE FROM claims USING notes n WHERE n.note_id = claims.claim_id",
            "DELETE FROM claims WHERE claim_id IN (SELECT claim_id FROM claim_days)",
            "INSERT INTO claims (claim_id) VALUES (1) ON CONFLICT (claim_id) DO UPDATE SET status = 'x'",
            "INSERT INTO notes (content) SELECT email FROM claims",
            "WITH w AS (SELECT 1) DELETE FROM claims",
            "MERGE INTO claims USING notes n ON n.note_id = claims.claim_id WHEN MATCHED THEN DELETE",
            "TRUNCATE claims",
            "SET search_path = other; DELETE FROM notes",
            "DO $x$ DELETE FROM claims $x$",
            "CREATE TABLE copied AS SELECT * FROM claims",
            "ALTER TABLE claims ADD COLUMN x INT"})
    void aShapeItCannotHoldIsRefused(String sql) {
        assertThat(hold(POSTGRES, sql, USER).refusal()).contains("row rule");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "UPDATE teams SET email = 'other@example.com' WHERE team_id = 1",
            "INSERT INTO teams (team_id, email) VALUES (1, 'user1@example.com')",
            "DELETE FROM teams"})
    void aRuleThatReadsItsOwnTableIsRefused(String sql) {
        assertThat(hold(POSTGRES, sql, USER).refusal()).contains("row rule", "by the rule itself");
    }

    @Test
    void aRuleWhoseValueTheRequestDoesNotCarryRefuses() {
        assertThat(hold(POSTGRES, "DELETE FROM claims", RequestAttributes.empty()).refusal()).isNotNull();
    }

    @Test
    void anotherEngineOrADelegatedConnectionIsRefused() {
        DbSource oracle = DbSource.builder().id(1L).dbType(DbType.ORACLE).connectionType(ConnectionType.JDBC).build();
        DbSource proxied = DbSource.builder().id(1L).dbType(DbType.POSTGRESQL).connectionType(ConnectionType.PROXY).build();

        assertThat(hold(oracle, "DELETE FROM claims", USER).refusal()).isNotNull();
        assertThat(hold(proxied, "DELETE FROM claims", USER).refusal()).isNotNull();
    }
}
