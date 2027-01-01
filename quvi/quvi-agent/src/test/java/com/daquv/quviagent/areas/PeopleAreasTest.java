package com.daquv.quviagent.areas;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.account.CustomRoles;
import com.daquv.quviagent.account.PasswordHasher;
import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.contract.AccessApi;
import com.daquv.quviagent.contract.GroupsApi;
import com.daquv.quviagent.group.Groups;
import com.daquv.quviagent.mcp.McpClient;
import com.daquv.quviagent.relay.Decision;
import com.daquv.quviagent.relay.DecisionResult;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.RelaySettings;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.ToolHandler;
import com.daquv.quviagent.settings.IdpConnectionSettings;
import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.words.InEnglish;
import com.daquv.quviagent.words.Words;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * invariant — the People screens' writes are done in conversation through the screens' own services, only by the roles the
 * screens ask for and behind a card the person presses; a value the write makes (an account's password, a Signup Code) goes
 * to the person who pressed the card in the answer to the decision and nowhere else — not the tool's result, the stream, the
 * Audit Log or a later read. An Access Admin's own second factor is not reset from the conversation either.
 *
 * An account for a person who signs in through the IdP is made with no password and its card shows none; a card that does
 * make one says, in the person's language, what it is, whom it goes to and what to do when it is lost. A card whose account
 * would be left with no way to sign in says why. The role mapping card warns that no line is read only while no IdP is
 * connected.
 *
 * A Custom Role's card is one change: when any part of it is refused, neither the definition nor a revision nor an audit
 * line of it is left. So is the card that changes a Group or an account.
 *
 * Rule: AGH-I35, AP-I2, AR-I23, PID-I17, PID-I21, PID-I22, PID-I23, PID-I27, PID-I44, SEC-I9
 */
@SpringBootTest(properties = {"quvi.agent.issuer.url=https://quring.example", "quvi.agent.login.password-enabled=true"})
@ExtendWith(InEnglish.class)
class PeopleAreasTest {

    private static final String PW = "pw-people-areas-77aa31";

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PasswordHasher hasher;
    @Autowired
    private AreaTools areaTools;
    @Autowired
    private CustomRoles customRoles;
    @Autowired
    private Groups groups;

    @Autowired
    private IdpConnectionSettings idp;

    private Relay relay;
    private WorkflowControl control;
    private final List<OrchestratorEvent> events = new CopyOnWriteArrayList<>();
    private final List<String> audit = new CopyOnWriteArrayList<>();

    @BeforeEach
    void seed() {
        for (String t : List.of("quvi_user", "quvi_user_role", "quvi_custom_role", "quvi_custom_role_member",
                "quvi_user_second_factor", "quvi_user_recovery_code", "quvi_login_session", "quring_audit_log",
                "quring_signup_code_group", "quvi_signup_code")) {
            jdbc.update("DELETE FROM " + t);
        }
        user("acc", "ACCESS_ADMIN", 9001);
        user("sys", "SYSTEM_ADMIN", 9002);
        user("ana", "SL_EDITOR", 9003);
        relay = new Relay(RelaySettings.DEFAULT, Clock.systemUTC(), e -> audit.add(e.toString()));
        events.clear();
        control = new WorkflowControl("workflow-1", events::add);
    }

    @AfterEach
    void disconnect() {
        idp.clear("sys");
    }

    private void connected(List<String> domains, List<String> emails) {
        idp.save("sys", new IdpConnectionSettings.Connection("https://idp.example", "quring-rp", "", "", true, domains,
                emails), IdpConnectionSettings.SecretChange.KEEP);
    }

    private void user(String id, String role, long roleId) {
        jdbc.update("INSERT INTO quvi_user (user_id, user_pwd, user_nm, universe_id, must_change_password,"
                + " link_entry_allowed, ui_probe_allowed) VALUES (?, ?, ?, NULL, 0, 0, 0)", id, hasher.hash(PW), id);
        jdbc.update("INSERT INTO quvi_user_role (user_role_id, user_id, role_cd, source_cd, granted_by,"
                + " granted_at) VALUES (?, ?, ?, 'DIRECT', 'acc', CURRENT_TIMESTAMP)", roleId, id, role);
    }

    private ToolHandler tool(String person, String name) {
        ToolGate gate = relay.gate(person, "conv-1", McpClient.none());
        return areaTools.handlers(person, gate).stream().filter(h -> h.canHandle(name)).findFirst().orElseThrow();
    }

    private static Map<String, Object> args(Object... kv) {
        Map<String, Object> m = new HashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put((String) kv[i], kv[i + 1]);
        }
        return m;
    }

    private CompletableFuture<String> start(String person, Map<String, Object> arguments) {
        return start(person, "en", arguments);
    }

    private CompletableFuture<String> start(String person, String language, Map<String, Object> arguments) {
        ToolHandler edit = tool(person, "EditPeople");
        return CompletableFuture.supplyAsync(() -> {
            try (Words.Scope spoken = Words.speak(language)) {
                return edit.execute(control, "call-1", "EditPeople", arguments);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
    }

    private Entry.Confirmation awaitCard(CompletableFuture<String> running) throws Exception {
        for (int i = 0; i < 500; i++) {
            for (OrchestratorEvent e : events) {
                if (e instanceof OrchestratorEvent.EntryStarted s && s.entry() instanceof Entry.Confirmation c) {
                    return c;
                }
            }
            Thread.sleep(10);
        }
        throw new AssertionError("no card; the call said: " + (running.isDone() ? running.get() : "(running)"));
    }

    private JsonNode json(String text) throws Exception {
        return JsonMappers.DEFAULT.readTree(text);
    }

    @Test
    void anAccessAdminMakesAnAccountAndTheIssuedPasswordIsOnlyInTheAnswerToTheirPress() throws Exception {
        CompletableFuture<String> running = start("acc", args("area", "accounts", "op", "add",
                "values", args("loginId", "new.user", "name", "New User", "roles", List.of("SL_EDITOR"))));
        Entry.Confirmation card = awaitCard(running);

        assertThat(card.changes()).extracting(Entry.Confirmation.Change::target).contains("account", "name", "roles");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quvi_user WHERE user_id = 'new.user'", Integer.class))
                .as("nothing before the press").isZero();

        DecisionResult pressed = relay.decide(card.id(), Decision.APPROVE, "acc");
        String result = running.get(10, TimeUnit.SECONDS);

        assertThat(pressed.accepted()).isTrue();
        assertThat(pressed.issued()).as(result).containsKey("password");
        String password = pressed.issued().get("password");
        assertThat(password).isNotBlank();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quvi_user WHERE user_id = 'new.user'", Integer.class))
                .isEqualTo(1);
        assertThat(result).doesNotContain(password);
        assertThat(events.toString()).doesNotContain(password);
        assertThat(audit.toString()).doesNotContain(password);
        assertThat(String.join("\n", jdbc.queryForList("SELECT actor || ' ' || verb || ' ' || target FROM quring_audit_log",
                String.class))).doesNotContain(password);
        assertThat(tool("acc", "ReadPeople").execute(control, "c", "ReadPeople", args("area", "accounts")))
                .doesNotContain(password);
    }

    private Map<String, Object> add(String id, Object... more) {
        Map<String, Object> values = args("loginId", id, "name", "New User");
        values.putAll(args(more));
        return args("area", "accounts", "op", "add", "values", values);
    }

    private static Map<String, Object> reset(String id, String what) {
        return args("area", "accounts", "op", "reset", "id", id, "values", args("reset", what));
    }

    private String storedPassword(String id) {
        return jdbc.queryForObject("SELECT user_pwd FROM quvi_user WHERE user_id = ?", String.class, id);
    }

    // incident 2026-12-31 — accounts for people who sign in through the IdP only each showed a password nobody could use.
    @Test
    void withAnIdpConnectedAnAccountIsMadeWithNoPasswordAndItsCardShowsNone() throws Exception {
        connected(List.of("acme.example"), List.of("guest@other.example"));

        for (String id : List.of("kim@acme.example", "guest@other.example")) {
            events.clear();
            CompletableFuture<String> running = start("acc", add(id));
            Entry.Confirmation card = awaitCard(running);
            assertThat(card.summary()).as(id).noneMatch(line -> line.contains("temporary password"));
            assertThat(card.changes()).as(id).anySatisfy(c -> {
                assertThat(c.target()).isEqualTo("password");
                assertThat(c.to()).isEqualTo("none; signs in through the IdP only");
            });
            assertThat(card.warning()).as(id).isNull();

            DecisionResult pressed = relay.decide(card.id(), Decision.APPROVE, "acc");
            assertThat(json(running.get(10, TimeUnit.SECONDS)).path("success").asBoolean()).as(id).isTrue();
            assertThat(pressed.issued()).as(id).isEmpty();
            assertThat(storedPassword(id)).as(id).isEmpty();
        }
    }

    @Test
    void aPasswordAskedForBesideTheIdpIsMadeAndTheCardSaysTheIdpDoesNotGuardIt() throws Exception {
        connected(List.of("acme.example"), List.of());

        CompletableFuture<String> running = start("acc", add("kim@acme.example", "withPassword", true));
        Entry.Confirmation card = awaitCard(running);
        assertThat(card.summary()).anyMatch(line -> line.contains("does not go through the IdP"));

        DecisionResult pressed = relay.decide(card.id(), Decision.APPROVE, "acc");
        running.get(10, TimeUnit.SECONDS);
        assertThat(pressed.issued()).containsOnlyKeys("password");
        assertThat(storedPassword("kim@acme.example")).isNotEmpty();
    }

    @Test
    void aCardThatMakesAPasswordSaysWhatItIsAndWhatToDoWhenItIsLostInThePersonsLanguage() throws Exception {
        Map<String, List<String>> said = Map.of(
                "en", List.of("temporary password for the first sign-in", "change it when they first sign in",
                        "not stored", "reset this account's password"),
                "ko", List.of("첫 로그인용 임시 비밀번호", "첫 로그인 때 비밀번호를 바꿔야", "저장하지 않고", "재설정하면"));
        for (Map.Entry<String, List<String>> one : said.entrySet()) {
            events.clear();
            CompletableFuture<String> running = start("acc", one.getKey(), add("new.user"));
            Entry.Confirmation card = awaitCard(running);
            relay.decide(card.id(), Decision.REJECT, "acc");
            running.get(10, TimeUnit.SECONDS);
            assertThat(String.join("\n", card.summary())).as(one.getKey()).contains(one.getValue());
        }
    }

    @Test
    void theRoleMappingCardWarnsThatNoLineIsReadOnlyWhileNoIdpIsConnected() throws Exception {
        Map<String, Object> set = args("area", "role-idp-mappings", "op", "set", "values", args("mappings",
                List.of(args("role", "SL_EDITOR", "attribute", "dept", "value", "ops"))));

        assertThat(warningOf(set)).contains("without an IdP");
        connected(List.of("acme.example"), List.of());
        assertThat(warningOf(set)).isNull();
        idp.clear("sys");
        assertThat(warningOf(set)).contains("without an IdP");
    }

    @Test
    void aCardWhoseAccountWouldHaveNoWayInSaysWhy() throws Exception {
        assertThat(warningOf(add("kim@acme.example", "withPassword", false))).contains("No IdP is connected");
        assertThat(warningOf(reset("ana", "removePassword"))).contains("No IdP is connected");

        connected(List.of("acme.example"), List.of());
        assertThat(warningOf(add("new.user"))).contains("this login id is not one");
        assertThat(warningOf(add("kim@other.example"))).contains("does not let this address in");
        assertThat(warningOf(reset("ana", "removePassword"))).contains("this login id is not one");
    }

    /**
     * A Semantic Layer level the IdP set outlives a lower choice, so the card says the person still works at it.
     *
     * Rule: AR-I25
     */
    @Test
    void aRolesCardSaysThePersonStillWorksAtAHigherLevelTheIdpSet() throws Exception {
        jdbc.update("INSERT INTO quvi_user_role (user_role_id, user_id, role_cd, source_cd, granted_by,"
                + " granted_at) VALUES (9004, 'ana', 'SL_APPROVER', 'IDP', 'IdP', CURRENT_TIMESTAMP)");
        String stays = "still work as Semantic Layer Approver";

        assertThat(rolesCardOf("ana", "AUDITOR", "SL_EDITOR")).contains(stays);
        assertThat(rolesCardOf("ana")).contains(stays);
        assertThat(rolesCardOf("ana", "SL_APPROVER")).doesNotContain("The IdP made");
        assertThat(rolesCardOf("ana", "SL_MAINTAINER")).doesNotContain("The IdP made");
        assertThat(rolesCardOf("sys", "SL_EDITOR")).as("no level from the IdP").doesNotContain("The IdP made");
    }

    private String rolesCardOf(String id, String... roles) throws Exception {
        events.clear();
        CompletableFuture<String> running = start("acc", args("area", "accounts", "op", "update", "id", id,
                "values", args("roles", List.of(roles))));
        Entry.Confirmation card = awaitCard(running);
        relay.decide(card.id(), Decision.REJECT, "acc");
        running.get(10, TimeUnit.SECONDS);
        return String.join("\n", card.summary());
    }

    private String warningOf(Map<String, Object> arguments) throws Exception {
        events.clear();
        CompletableFuture<String> running = start("acc", arguments);
        Entry.Confirmation card = awaitCard(running);
        relay.decide(card.id(), Decision.REJECT, "acc");
        running.get(10, TimeUnit.SECONDS);
        return card.warning();
    }

    @Test
    void aPasswordIsTakenAwayByACardAndTheLastWayInForAccessAdminsIsKept() throws Exception {
        assertThat(pressed(reset("ana", "removePassword")).path("success").asBoolean()).isTrue();
        assertThat(storedPassword("ana")).isEmpty();
        assertThat(json(start("acc", reset("ana", "removePassword")).get(10, TimeUnit.SECONDS)).path("error").path("code")
                .asText()).as("there is none left to take").isEqualTo("NO_OP_EDIT");

        events.clear();
        assertThat(pressed(reset("acc", "removePassword")).path("success").asBoolean()).isFalse();
        assertThat(storedPassword("acc")).isNotEmpty();
    }

    @Test
    void aSystemAdminWithoutTheAccessAdminRoleReadsAccountsButCannotChangeThem() throws Exception {
        assertThat(areaTools.offered("sys")).contains(SettingBundle.PEOPLE);
        assertThat(areaTools.offered("ana")).doesNotContain(SettingBundle.PEOPLE);

        JsonNode read = json(tool("sys", "ReadPeople").execute(control, "c", "ReadPeople", args("area", "accounts")));
        assertThat(read.path("data").path("editable").asBoolean()).isFalse();

        JsonNode refused = json(tool("sys", "EditPeople").execute(control, "c", "EditPeople",
                args("area", "accounts", "op", "add", "values", args("loginId", "nope", "name", "Nope"))));
        assertThat(refused.path("error").path("code").asText()).isEqualTo("NOT_AUTHORIZED");
        assertThat(events).isEmpty();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quvi_user WHERE user_id = 'nope'", Integer.class)).isZero();

        List<String> accessAdminOnly = List.of("custom-roles", "idp-values", "person-aliases", "request-attributes",
                "role-idp-mappings", "scim-token");
        for (String area : accessAdminOnly) {
            tool("sys", "ReadPeople").execute(control, "c", "ReadPeople", args("area", area));
        }
        assertThat(jdbc.queryForList("SELECT target FROM quring_audit_log WHERE verb = 'PERMISSION_REFUSED'"
                + " AND actor = 'sys' AND allowed = 0", String.class)).as("the refused change and each refused read")
                .hasSize(1 + accessAdminOnly.size()).containsOnly("role:ACCESS_ADMIN");
    }

    @Test
    void aSignupCodeIsShownToThePersonWhoPressedTheCardAndNeverToTheModel() throws Exception {
        CompletableFuture<String> running = start("acc", args("area", "signup-codes", "op", "add",
                "values", args("maxUses", 2, "issueReason", "onboarding", "universeId", 1)));
        Entry.Confirmation card = awaitCard(running);

        DecisionResult pressed = relay.decide(card.id(), Decision.APPROVE, "acc");
        String result = running.get(10, TimeUnit.SECONDS);

        assertThat(pressed.accepted()).isTrue();
        String code = pressed.issued().get("code");
        assertThat(code).isNotBlank();
        assertThat(result).doesNotContain(code);
        assertThat(events.toString()).doesNotContain(code);
        assertThat(tool("acc", "ReadPeople").execute(control, "c", "ReadPeople", args("area", "signup-codes")))
                .doesNotContain(code);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quvi_signup_code", Integer.class)).isEqualTo(1);
    }

    @Test
    void aRejectedCardMakesNoCodeAndShowsNoValue() throws Exception {
        CompletableFuture<String> running = start("acc", args("area", "signup-codes", "op", "add",
                "values", args("maxUses", 1, "universeId", 1)));
        Entry.Confirmation card = awaitCard(running);

        DecisionResult pressed = relay.decide(card.id(), Decision.REJECT, "acc");

        assertThat(pressed.accepted()).isTrue();
        assertThat(pressed.issued()).isEmpty();
        assertThat(json(running.get(10, TimeUnit.SECONDS)).path("error").path("code").asText())
                .isEqualTo("CONFIRMATION_REJECTED");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quvi_signup_code", Integer.class)).isZero();
    }

    @Test
    void aCustomRoleIsMadeWithItsHoldersInOneCardAndItsRulesAreTheScreensRules() throws Exception {
        CompletableFuture<String> running = start("acc", args("area", "custom-roles", "op", "add",
                "values", args("name", "Reviewers", "description", "reads the Audit Log", "holders", List.of("ana"))));
        Entry.Confirmation card = awaitCard(running);
        assertThat(card.changes()).extracting(Entry.Confirmation.Change::target).contains("name", "holders");

        relay.decide(card.id(), Decision.APPROVE, "acc");
        JsonNode result = json(running.get(10, TimeUnit.SECONDS));

        assertThat(result.path("success").asBoolean()).as(result.toString()).isTrue();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quvi_custom_role_member WHERE user_id = 'ana'", Integer.class))
                .isEqualTo(1);

        // a person who is not an Access Admin is offered no write of Custom Roles
        JsonNode refused = json(tool("sys", "EditPeople").execute(control, "c", "EditPeople",
                args("area", "custom-roles", "op", "add", "values", args("name", "Other"))));
        assertThat(refused.path("error").path("code").asText()).isEqualTo("NOT_AUTHORIZED");
    }

    @Test
    void aCustomRoleCardOneOfWhosePartsIsRefusedChangesNothingAndLeavesNoLineSayingItDid() throws Exception {
        String permission = "quring.group-restriction.write";
        List<Map<String, Object>> refusedParts = List.of(args("holders", List.of("ana", "nobody")),
                args("holders", List.of("ana"), "idpMappings", List.of(args("attribute", "dept", "value", " "))));
        AccessApi.CustomRole before = customRoles.create("acc",
                new AccessApi.CustomRoleInput("Reviewers", "as it was", List.of()));
        before = customRoles.replaceHolders("acc", before.id(), List.of("sys"));
        String linesOfRoles = "SELECT COUNT(*) FROM quring_audit_log WHERE target LIKE 'custom-role:%'";
        String revisions = "SELECT COUNT(*) FROM quring_custom_role_revision";
        Integer lines = jdbc.queryForObject(linesOfRoles, Integer.class);
        Integer kept = jdbc.queryForObject(revisions, Integer.class);

        for (Map<String, Object> part : refusedParts) {
            Map<String, Object> making = args("name", "Half made", "permissions", List.of(permission));
            making.putAll(part);
            events.clear();
            JsonNode made = pressed(args("area", "custom-roles", "op", "add", "values", making));
            assertThat(made.path("success").asBoolean()).as(made.toString()).isFalse();

            Map<String, Object> changing = args("name", "Renamed", "permissions", List.of(permission));
            changing.putAll(part);
            events.clear();
            JsonNode changed = pressed(args("area", "custom-roles", "op", "update", "id", before.id(),
                    "values", changing));
            assertThat(changed.path("success").asBoolean()).as(changed.toString()).isFalse();
        }

        assertThat(customRoles.list("acc")).containsExactly(before);
        assertThat(jdbc.queryForObject(revisions, Integer.class)).isEqualTo(kept);
        assertThat(jdbc.queryForObject(linesOfRoles, Integer.class)).isEqualTo(lines);

        events.clear();
        JsonNode again = pressed(args("area", "custom-roles", "op", "add", "values", args("name", "Half made",
                "permissions", List.of(permission), "holders", List.of("ana"),
                "idpMappings", List.of(args("attribute", "dept", "value", "ops")))));
        assertThat(again.path("success").asBoolean()).as(again.toString()).isTrue();
        assertThat(customRoles.list("acc")).filteredOn(r -> r.name().equals("Half made")).singleElement()
                .satisfies(r -> {
                    assertThat(r.permissions()).containsExactly(permission);
                    assertThat(r.holders()).containsExactly("ana");
                    assertThat(r.idpMappings()).containsExactly(new AccessApi.IdpMapping("dept", "ops"));
                });
        assertThat(jdbc.queryForObject(linesOfRoles, Integer.class)).as("made, holders, mappings").isEqualTo(lines + 3);
    }

    @Test
    void theLastAccessAdminCannotBeStrippedByTheCardEitherBecauseTheScreensServiceRefusesIt() throws Exception {
        CompletableFuture<String> running = start("acc", args("area", "accounts", "op", "update", "id", "acc",
                "values", args("roles", List.of("SL_EDITOR"))));
        Entry.Confirmation card = awaitCard(running);

        relay.decide(card.id(), Decision.APPROVE, "acc");
        JsonNode result = json(running.get(10, TimeUnit.SECONDS));

        assertThat(result.path("success").asBoolean()).isFalse();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quvi_user_role WHERE user_id = 'acc' AND role_cd = 'ACCESS_ADMIN'",
                Integer.class)).isEqualTo(1);
    }

    private JsonNode pressed(Map<String, Object> arguments) throws Exception {
        CompletableFuture<String> running = start("acc", arguments);
        relay.decide(awaitCard(running).id(), Decision.APPROVE, "acc");
        return json(running.get(10, TimeUnit.SECONDS));
    }

    @Test
    void anAccessAdminsOwnSecondFactorIsNotResetByTheCardEither() throws Exception {
        for (String id : List.of("acc", "ana")) {
            jdbc.update("INSERT INTO quvi_user_second_factor (user_id, factor_type, secret_enc, status, last_step)"
                    + " VALUES (?, 'TOTP', 'sealed', 'ACTIVE', 0)", id);
        }

        JsonNode own = pressed(args("area", "accounts", "op", "reset", "id", "acc",
                "values", args("reset", "secondFactor")));
        events.clear();
        JsonNode another = pressed(args("area", "accounts", "op", "reset", "id", "ana",
                "values", args("reset", "secondFactor")));

        assertThat(own.path("error").path("code").asText()).as(own.toString()).isEqualTo("NOT_AUTHORIZED");
        assertThat(another.path("success").asBoolean()).as(another.toString()).isTrue();
        assertThat(jdbc.queryForList("SELECT user_id FROM quvi_user_second_factor", String.class))
                .containsExactly("acc");
    }

    private int groupsNamed(String name) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM quring_group WHERE group_nm = ?", Integer.class, name);
    }

    // incident 2026-12-26 — a Group made with its members said "Saved." and had none; the card did not show them either.
    @Test
    void aGroupIsMadeWithTheMembersUniversesAndRestrictionsOfItsCard() throws Exception {
        String role = customRoles.create("acc", new AccessApi.CustomRoleInput("Narrowers", null,
                List.of("quring.group-restriction.write"))).id();
        customRoles.replaceHolders("acc", role, List.of("acc"));

        CompletableFuture<String> running = start("acc", args("area", "groups", "op", "add", "values",
                args("name", "Made whole", "membersAdd", List.of("ana", "sys"), "universeIds", List.of(7),
                        "toolsOff", List.of("ToolA"), "models", List.of("model-1"), "toolsAsk", List.of("ToolB"))));
        Entry.Confirmation card = awaitCard(running);
        assertThat(card.changes()).extracting(Entry.Confirmation.Change::target)
                .contains("name", "membersAdd", "universeIds", "toolsOff", "models", "toolsAsk");
        assertThat(card.changes().toString()).contains("ana, sys");

        relay.decide(card.id(), Decision.APPROVE, "acc");
        JsonNode result = json(running.get(10, TimeUnit.SECONDS));

        assertThat(result.path("success").asBoolean()).as(result.toString()).isTrue();
        String id = result.path("data").path("result").path("id").asText();
        try {
            GroupsApi.Group kept = groups.read("acc", id);
            assertThat(kept.members()).containsExactly("ana", "sys");
            assertThat(kept.universeIds()).containsExactly(7L);
            assertThat(kept.restrictions()).isEqualTo(new GroupsApi.Restrictions(List.of("ToolA"), List.of("model-1"),
                    List.of("ToolB"), List.of(), List.of()));
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_audit_log WHERE target = ?", Integer.class,
                    "group:" + id)).as("made, members, universes, restrictions").isEqualTo(4);
        } finally {
            groups.delete("acc", id);
        }
    }

    @Test
    void aGroupMadeToKeepAServerToItsMembersKeepsItWhenAScreenThatDoesNotKnowTheFieldSaves() throws Exception {
        String role = customRoles.create("acc", new AccessApi.CustomRoleInput("Server keepers", null,
                List.of("quring.group-restriction.write"))).id();
        customRoles.replaceHolders("acc", role, List.of("acc"));

        JsonNode made = pressed(args("area", "groups", "op", "add", "values",
                args("name", "Trial", "membersAdd", List.of("ana"), "serversOnly", List.of("other-quring"))));
        String id = made.path("data").path("result").path("id").asText();
        try {
            assertThat(groups.read("acc", id).restrictions().serversOnly()).as(made.toString()).containsExactly("other-quring");

            groups.restrictions("acc", id, new GroupsApi.Restrictions(List.of("ToolA"), null, null, null, null));
            assertThat(groups.read("acc", id).restrictions().serversOnly()).containsExactly("other-quring");

            groups.restrictions("acc", id, new GroupsApi.Restrictions(null, null, null, List.of(), null));
            assertThat(groups.read("acc", id).restrictions().serversOnly()).isEmpty();
        } finally {
            groups.delete("acc", id);
        }
    }

    /** Rule: PID-I43 */
    @Test
    void featuresAreTurnedOffAndOnByACardAndKeptByAWriteThatDoesNotNameThem() throws Exception {
        String role = customRoles.create("acc", new AccessApi.CustomRoleInput("Feature keepers", null,
                List.of("quring.group-restriction.write"))).id();
        customRoles.replaceHolders("acc", role, List.of("acc"));

        CompletableFuture<String> running = start("acc", args("area", "groups", "op", "add", "values",
                args("name", "Guests", "membersAdd", List.of("ana"), "featuresOff", List.of("messages", "MARKET"))));
        Entry.Confirmation card = awaitCard(running);
        assertThat(card.changes().toString()).contains("Features turned off", "MARKET, MESSAGES");
        relay.decide(card.id(), Decision.APPROVE, "acc");
        String id = json(running.get(10, TimeUnit.SECONDS)).path("data").path("result").path("id").asText();
        try {
            assertThat(groups.read("acc", id).restrictions().featuresOff()).containsExactly("MARKET", "MESSAGES");

            groups.restrictions("acc", id, new GroupsApi.Restrictions(List.of("ToolA"), null, null, null, null));
            assertThat(groups.read("acc", id).restrictions().featuresOff()).containsExactly("MARKET", "MESSAGES");

            events.clear();
            String unknown = tool("acc", "EditPeople").execute(control, "call-2", "EditPeople", args("area", "groups",
                    "op", "update", "id", id, "values", args("featuresOff", List.of("ROOMS"))));
            assertThat(unknown).as("refused before any card").contains("MESSAGES, MARKET, ANNOUNCEMENTS, ORGANIZATION_CONTEXT, "
                    + "PERSONAL_MCP_SERVERS, CLOSED_SERVERS_IN_APPS");

            events.clear();
            pressed(args("area", "groups", "op", "update", "id", id, "values", args("featuresOff", List.of())));
            assertThat(groups.read("acc", id).restrictions().featuresOff()).isEmpty();
            assertThat(groups.read("acc", id).restrictions().toolsOff()).containsExactly("ToolA");
        } finally {
            groups.delete("acc", id);
        }
    }

    @Test
    void aGroupOneOfWhoseValuesIsRefusedIsNotMadeAndLeavesNoLineSayingItWas() throws Exception {
        // the restriction permission is missing, and it is judged last
        JsonNode noPermission = pressed(args("area", "groups", "op", "add", "values",
                args("name", "Half made", "membersAdd", List.of("ana"), "toolsOff", List.of("ToolA"))));
        assertThat(noPermission.path("error").path("code").asText()).isEqualTo("NOT_AUTHORIZED");
        events.clear();
        JsonNode noSuchMember = pressed(args("area", "groups", "op", "add", "values",
                args("name", "Half made", "membersAdd", List.of("ana", "nobody"))));
        assertThat(noSuchMember.path("success").asBoolean()).isFalse();
        events.clear();
        // an Access Admin gives itself no Universe through a Group, made in one card or not
        JsonNode toItself = pressed(args("area", "groups", "op", "add", "values",
                args("name", "Half made", "membersAdd", List.of("acc"), "universeIds", List.of(7))));
        assertThat(toItself.path("error").path("code").asText()).isEqualTo("NOT_AUTHORIZED");

        assertThat(groupsNamed("Half made")).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_audit_log WHERE target LIKE 'group:%'",
                Integer.class)).isZero();
    }

    private int lines(String target) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM quring_audit_log WHERE target = ? AND verb <> 'PERMISSION_REFUSED'",
                Integer.class, target);
    }

    @Test
    void aGroupsCardOneOfWhosePartsIsRefusedChangesNothingAndOneThatIsTakenKeepsWhatItNamesAgain() throws Exception {
        String role = customRoles.create("acc", new AccessApi.CustomRoleInput("Group changers", null,
                List.of("quring.group-restriction.write"))).id();
        customRoles.replaceHolders("acc", role, List.of("acc"));
        String id = groups.make("acc", new GroupsApi.GroupInput("As it was", null), List.of("ana"), List.of(7L),
                new GroupsApi.Restrictions(List.of("ToolA"), null, null, List.of("server-1"), null)).id();
        try {
            GroupsApi.Group before = groups.read("acc", id);
            int lines = lines("group:" + id);
            // each is refused by a later write than the ones before it: members, Universes, restrictions
            for (Map<String, Object> part : List.of(args("membersAdd", List.of("nobody")),
                    args("membersAdd", List.of("sys"), "universeIds", List.of(7, 8), "toolsOff", List.of("T".repeat(201))))) {
                Map<String, Object> values = args("name", "Renamed");
                values.putAll(part);
                events.clear();
                JsonNode refused = pressed(args("area", "groups", "op", "update", "id", id, "values", values));
                assertThat(refused.path("success").asBoolean()).as(refused.toString()).isFalse();
            }
            assertThat(groups.read("acc", id)).isEqualTo(before);
            assertThat(lines("group:" + id)).isEqualTo(lines);

            events.clear();
            JsonNode taken = pressed(args("area", "groups", "op", "update", "id", id, "values", args("name", "Renamed",
                    "membersAdd", List.of("sys"), "universeIds", List.of(7, 8), "toolsOff", List.of("ToolA", "ToolB"))));
            assertThat(taken.path("success").asBoolean()).as(taken.toString()).isTrue();
            GroupsApi.Group after = groups.read("acc", id);
            assertThat(after.name()).isEqualTo("Renamed");
            assertThat(after.members()).containsExactly("ana", "sys");
            assertThat(after.universeIds()).as("the one it already had, too").containsExactly(7L, 8L);
            assertThat(after.restrictions().toolsOff()).containsExactly("ToolA", "ToolB");
            assertThat(after.restrictions().serversOnly()).containsExactly("server-1");
            assertThat(lines("group:" + id)).as("name, members, universes, restrictions").isEqualTo(lines + 4);
        } finally {
            groups.delete("acc", id);
        }
    }

    @Test
    void anAccountsCardOneOfWhosePartsIsRefusedChangesNothingAndLeavesNoLineSayingItDid() throws Exception {
        String account = "SELECT user_nm || '/' || COALESCE(CAST(expires_at AS VARCHAR(40)), 'none') || '/' || ui_probe_allowed"
                + " FROM quvi_user WHERE user_id = 'ana'";
        String roles = "SELECT role_cd FROM quvi_user_role WHERE user_id = 'ana'";
        String before = jdbc.queryForObject(account, String.class);
        long ahead = System.currentTimeMillis() + TimeUnit.DAYS.toMillis(30);

        for (Map<String, Object> part : List.of(
                args("roles", List.of("SL_EDITOR", "SL_APPROVER")),
                args("roles", List.of("SYSTEM_ADMIN"), "expiresAt", ahead),
                args("roles", List.of("SL_APPROVER"), "expiresAt", ahead, "uiProbe", "SOMETIMES"))) {
            Map<String, Object> values = args("name", "Renamed");
            values.putAll(part);
            events.clear();
            JsonNode refused = pressed(args("area", "accounts", "op", "update", "id", "ana", "values", values));
            assertThat(refused.path("success").asBoolean()).as(refused.toString()).isFalse();
        }
        assertThat(jdbc.queryForObject(account, String.class)).isEqualTo(before);
        assertThat(jdbc.queryForList(roles, String.class)).containsExactly("SL_EDITOR");
        assertThat(lines("user:ana")).isZero();

        events.clear();
        JsonNode taken = pressed(args("area", "accounts", "op", "update", "id", "ana", "values", args("name", "Renamed",
                "roles", List.of("SL_APPROVER"), "expiresAt", ahead, "uiProbe", "READ_ONLY")));
        assertThat(taken.path("success").asBoolean()).as(taken.toString()).isTrue();
        assertThat(jdbc.queryForObject(account, String.class)).startsWith("Renamed/").doesNotContain("none");
        assertThat(jdbc.queryForList(roles, String.class)).containsExactly("SL_APPROVER");
        assertThat(lines("user:ana")).as("name, roles, expiry, UI check mode").isEqualTo(4);
    }

    @Test
    void aValueTheWriteHasNoUseForIsRefusedBeforeACardInsteadOfDropped() throws Exception {
        List<Map<String, Object>> asked = List.of(
                args("area", "groups", "op", "add", "values", args("name", "Refused", "membersRemove", List.of("ana"))),
                args("area", "accounts", "op", "add", "values", args("loginId", "refused", "name", "R", "uiProbe", "FULL")),
                args("area", "role-idp-mappings", "op", "set", "values",
                        args("mappings", List.of(), "attributes", args("dept", "ops"))));
        for (Map<String, Object> a : asked) {
            JsonNode refused = json(start("acc", a).get(10, TimeUnit.SECONDS));
            assertThat(refused.path("error").path("message").asText()).as(refused.toString()).contains("does not take");
        }
        assertThat(events).isEmpty();
        assertThat(groupsNamed("Refused")).isZero();
    }

    @Test
    void theCardOfANewAccountAndOfANewCodeShowsEveryValueItSaves() throws Exception {
        CompletableFuture<String> account = start("acc", args("area", "accounts", "op", "add",
                "values", args("loginId", "shown", "name", "S", "issueReason", "onboarding")));
        Entry.Confirmation first = awaitCard(account);
        relay.decide(first.id(), Decision.REJECT, "acc");
        account.get(10, TimeUnit.SECONDS);
        events.clear();
        CompletableFuture<String> code = start("acc", args("area", "signup-codes", "op", "add",
                "values", args("universeId", 1, "issueReason", "onboarding")));
        Entry.Confirmation second = awaitCard(code);
        relay.decide(second.id(), Decision.REJECT, "acc");
        code.get(10, TimeUnit.SECONDS);

        assertThat(first.changes()).extracting(Entry.Confirmation.Change::target).contains("issueReason");
        assertThat(second.changes()).extracting(Entry.Confirmation.Change::target)
                .contains("issueReason", "universeId");
    }
}
