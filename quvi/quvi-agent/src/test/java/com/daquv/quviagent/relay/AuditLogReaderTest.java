package com.daquv.quviagent.relay;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.contract.AuditApi;
import com.daquv.quviagent.permission.TestPermissions;
import com.daquv.quviagent.relay.AuditEntry.Action;

/**
 * invariant — quring's Audit Log reads newest first under any combination of period, Actor, Action kind, Target
 * fragment and Allowed; the default view is what changed plus every blocked line; counts per kind ignore the kind and the
 * view; a fragment's {@code %} and {@code _} are characters, not wildcards; a narrowed scope is the lines whose Actor is
 * one of the people it names, however many (more than one IN list holds); a column head sorts the lines with the time breaking ties in the same direction
 * and an empty Actor or Target last either way. The same answers on every DBMS
 * ({@code AuditLogReaderDialectIT}). A line of a call sent to quvi-data keeps the call's id and the token's jti, and
 * reads them back; other lines have none.
 *
 * Rule: AU-C11, AU-C12, AU-C16
 */
@SpringBootTest
class AuditLogReaderTest {

    private static final Instant T0 = Instant.parse("2026-01-01T00:00:00Z");
    private static final AuditLogReader.Sort NEWEST = AuditLogReader.Sort.NEWEST_FIRST;

    @Autowired
    private AuditLogReader reader;
    @Autowired
    private AuditLog audit;
    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void seed() {
        jdbc.update("DELETE FROM quring_audit_log");
        TestPermissions.clear(jdbc);
        TestPermissions.account(jdbc, "ada");
        TestPermissions.account(jdbc, "bo");
        TestPermissions.account(jdbc, "cy");

        line(1, "ada", Action.LOGIN, "password", "OK", null);
        line(2, "ada", Action.LOGIN_REFUSED, "password", "auth.invalidCredentials", null);
        line(3, "bo", Action.CUSTOM_ROLE_CHANGED, "custom-role:7", "create", null);
        line(4, "bo", Action.PRESET_CHANGED, "preset:p-1:org", "update", null);
        line(5, "cy", Action.CONTEXT_READ, "skill", "OK", null);
        line(6, "cy", Action.TOOL_CALL, "ExecuteSql", null, "s-9");
        line(7, "bo", Action.PERMISSION_REFUSED, "quring.app.publish", "NOT_HELD", null);
        // 지금 enum 에 없는 옛 verb 와, 이름꼴로 접히지 않고 남은 % 를 가진 Target — 쓰는 길이 아닌 줄로 둔다.
        raw(8, "IdP", "OLD_VERB", "app:a%b", true);
        line(9, "ada", Action.APP_CHANGED, "app:a_b", "create", null);
        line(10, "cy", Action.APP_CHANGED, "app:axb", "delete", null);
    }

    @Test
    void theDefaultViewIsChangesAndBlockedNewestFirstAndAllIsOneChoiceAway() {
        assertThat(ids(filter(null, null, null, true), 0, 50)).containsExactly(10, 9, 7, 4, 3, 2);
        assertThat(ids(filter(null, null, null, false), 0, 50)).containsExactly(10, 9, 8, 7, 6, 5, 4, 3, 2, 1);
    }

    @Test
    void kindAllowedActorAndPeriodCombine() {
        assertThat(ids(filter(null, AuditKind.OTHER, null, false), 0, 50)).as("an unknown verb is Other")
                .containsExactly(8, 7, 6);
        assertThat(ids(filter(null, AuditKind.LOGIN, Boolean.FALSE, false), 0, 50)).containsExactly(2);
        assertThat(ids(filter(null, AuditKind.OTHER, Boolean.FALSE, true), 0, 50)).containsExactly(7);
        assertThat(ids(filter(null, AuditKind.EDIT, null, true), 0, 50)).containsExactly(10, 9, 4);

        AuditLogReader.Filter window = new AuditLogReader.Filter(new AuditLogReader.Scope.All(), at(2), at(9), "AD",
                null, null, null, false);
        assertThat(ids(window, 0, 50)).as("from is in, to is out; Actor ignores case").containsExactly(2);
    }

    @Test
    void aTargetFragmentIsLiteralAndAlsoFindsTheConversation() {
        assertThat(ids(target("a_b"), 0, 50)).containsExactly(9);
        assertThat(ids(target("a%b"), 0, 50)).containsExactly(8);
        assertThat(ids(target("S-9"), 0, 50)).containsExactly(6);
        assertThat(ids(target("custom-role"), 0, 50)).containsExactly(3);
    }

    @Test
    void pagesHoldTheirSizeAndSayWhetherMoreFollows() {
        AuditLogReader.Filter all = filter(null, null, null, false);
        AuditApi.AuditPage first = reader.page(all, NEWEST, 0, 4);
        AuditApi.AuditPage last = reader.page(all, NEWEST, 2, 4);
        assertThat(first.more()).isTrue();
        assertThat(ids(all, 1, 4)).containsExactly(6, 5, 4, 3);
        assertThat(last.more()).isFalse();
        assertThat(last.items()).hasSize(2);
        assertThat(first.items().get(0).at()).isEqualTo(at(10).toEpochMilli());
    }

    @Test
    void aColumnSortsWithTheTimeBreakingTiesAndEmptyValuesLast() {
        AuditLogReader.Filter all = filter(null, null, null, false);
        assertThat(ids(all, new AuditLogReader.Sort(AuditLogReader.Column.TIME, true), 0, 3)).containsExactly(1, 2, 3);
        // 8 의 Actor 는 대문자로 시작한다 — 대소문자를 가르는지는 DBMS 의 collation 이라 그 줄은 자리를 보지 않는다.
        assertThat(ids(all, new AuditLogReader.Sort(AuditLogReader.Column.ACTOR, true), 0, 50)).filteredOn(n -> n != 8)
                .containsExactly(1, 2, 9, 3, 4, 7, 5, 6, 10);
        assertThat(ids(all, new AuditLogReader.Sort(AuditLogReader.Column.ALLOWED, false), 0, 50))
                .as("allowed first, blocked last").endsWith(7, 2);

        audit.record(new AuditEntry(at(11), null, null, null, Action.TOOL_CALL, null, null, null, null, null));
        assertThat(ids(all, new AuditLogReader.Sort(AuditLogReader.Column.TARGET, true), 0, 50)).endsWith(11);
        assertThat(ids(all, new AuditLogReader.Sort(AuditLogReader.Column.TARGET, false), 0, 50)).endsWith(11);
        assertThat(ids(all, new AuditLogReader.Sort(AuditLogReader.Column.ACTOR, false), 0, 50)).endsWith(11);
    }

    @Test
    void aCallsLineKeepsItsCallIdAndTokenIdAndReadsThemBack() throws Exception {
        audit.record(new AuditEntry(at(11), "s-9", "wf-2", "cy", Action.TOOL_RESULT, "AskData", null, "OK", null, 40,
                null, "5f0e8a1c-2b4d-4e6f-8a0c-1e3b5d7f9a2c", "8d2b4f6a-0c1e-4a3b-9d5f-7b9d1f3a5c7e"));

        List<AuditApi.AuditLine> items = reader.page(filter(null, null, null, false), NEWEST, 0, 2).items();

        assertThat(items.get(0).tokenId()).isEqualTo("5f0e8a1c-2b4d-4e6f-8a0c-1e3b5d7f9a2c");
        assertThat(items.get(0).callId()).isEqualTo("8d2b4f6a-0c1e-4a3b-9d5f-7b9d1f3a5c7e");
        assertThat(items.get(1).tokenId()).isNull();
        assertThat(items.get(1).callId()).isNull();
    }

    @Test
    void countsFollowTheFiltersButPerKindIgnoresKindAndView() {
        AuditApi.AuditCounts all = reader.counts(filter(null, null, null, true));
        assertThat(all.all()).isEqualTo(10);
        assertThat(all.changes()).isEqualTo(6);
        assertThat(all.blocked()).isEqualTo(2);
        assertThat(all.kinds()).containsEntry("EDIT", 3L).containsEntry("ROLE", 1L).containsEntry("LOGIN", 2L)
                .containsEntry("READ", 1L).containsEntry("OTHER", 3L).containsEntry("WRITE", 0L);

        AuditApi.AuditCounts other = reader.counts(filter(null, AuditKind.OTHER, null, true));
        assertThat(other.all()).isEqualTo(3);
        assertThat(other.changes()).as("only the blocked one").isEqualTo(1);
        assertThat(other.kinds()).isEqualTo(all.kinds());
    }

    @Test
    void aNarrowedScopeReadsOnlyTheLinesOfThePeopleItNames() {
        AuditLogReader.Filter two = actors(Set.of("ada", "cy"));
        assertThat(ids(two, 0, 50)).containsExactly(10, 9, 6, 5, 2, 1);
        assertThat(reader.counts(two).all()).isEqualTo(6);

        Set<String> many = new HashSet<>(Set.of("ada", "bo", "cy"));
        for (int i = 0; i < 1200; i++) {
            many.add("nobody-" + i);
        }
        assertThat(ids(actors(many), 0, 50)).as("past one IN list").containsExactly(10, 9, 7, 6, 5, 4, 3, 2, 1);

        assertThat(reader.page(actors(Set.of()), NEWEST, 0, 50).items()).isEmpty();
        AuditLogReader.Filter none = new AuditLogReader.Filter(new AuditLogReader.Scope.None(), null, null, null, null,
                null, null, false);
        assertThat(reader.page(none, NEWEST, 0, 50).items()).isEmpty();
        assertThat(reader.counts(none).all()).isZero();
    }

    private static AuditLogReader.Filter actors(Set<String> people) {
        return new AuditLogReader.Filter(new AuditLogReader.Scope.Actors(people), null, null, null, null, null, null,
                false);
    }

    private AuditLogReader.Filter filter(String actor, AuditKind kind, Boolean allowed, boolean changes) {
        return new AuditLogReader.Filter(new AuditLogReader.Scope.All(), null, null, actor, kind, null, allowed, changes);
    }

    private AuditLogReader.Filter target(String fragment) {
        return new AuditLogReader.Filter(new AuditLogReader.Scope.All(), null, null, null, null, fragment, null, false);
    }

    // 줄의 시각이 곧 번호다 — 분 단위로 벌려 둔다.
    private List<Integer> ids(AuditLogReader.Filter f, int page, int size) {
        return ids(f, NEWEST, page, size);
    }

    private List<Integer> ids(AuditLogReader.Filter f, AuditLogReader.Sort sort, int page, int size) {
        return reader.page(f, sort, page, size).items().stream()
                .map(l -> (int) Duration.between(T0, Instant.ofEpochMilli(l.at())).toMinutes()).toList();
    }

    private void line(int n, String actor, Action action, String target, String code, String sessionId) {
        audit.record(new AuditEntry(at(n), sessionId, null, actor, action, target, null, code, null, null));
    }

    private void raw(int n, String actor, String verb, String target, boolean allowed) {
        jdbc.update("INSERT INTO quring_audit_log (audit_log_id, logged_at, actor, verb, target, allowed)"
                        + " VALUES (?, ?, ?, ?, ?, ?)", "raw-" + n + "-" + target,
                Timestamp.valueOf(LocalDateTime.ofInstant(at(n), ZoneOffset.UTC)), actor, verb, target, allowed ? 1 : 0);
    }

    private static Instant at(int minutes) {
        return T0.plus(Duration.ofMinutes(minutes));
    }
}
