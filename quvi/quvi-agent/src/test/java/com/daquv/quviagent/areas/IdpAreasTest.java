package com.daquv.quviagent.areas;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.account.LoginSessions;
import com.daquv.quviagent.account.PasswordHasher;
import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.contract.IdpApi;
import com.daquv.quviagent.mcp.McpClient;
import com.daquv.quviagent.relay.CardSecrets;
import com.daquv.quviagent.relay.Decision;
import com.daquv.quviagent.relay.DecisionResult;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.RelaySettings;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.remotedir.SealedAccounts;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.ToolHandler;
import com.daquv.quviagent.settings.IdpConnectionOperations;
import com.daquv.quviagent.settings.IdpConnectionSettings;
import com.daquv.quviagent.settings.SettingRejectedException;
import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.words.InEnglish;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * invariant — the sign-in provider connection, the SCIM token, the IdP role mapping and the signing key are done in
 * conversation by the roles their screens ask for behind a card; the client secret is typed into the card, stored sealed and
 * is in no result, entry, Audit Log line or read; a SCIM token is shown to the person who pressed the card only; and the
 * environment's connection is taken into the settings once and never read again; a start whose environment names none, or an
 * invalid one, leaves the next start free to take it. Sign-ins ended by taking an allowed email out are each recorded as
 * their person's logout.
 *
 * Rule: AGH-I35 · PID-I38 · AU-I8
 */
@SpringBootTest(properties = {"quvi.agent.issuer.url=https://quring.example"})
@ExtendWith(InEnglish.class)
class IdpAreasTest {

    private static final String PW = "pw-idp-areas-5b0c19";
    private static final String CLIENT_SECRET = "idp-secret-Zq4n8Xw2Lk7Pv1Tg9Rb3";

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PasswordHasher hasher;
    @Autowired
    private AreaTools areaTools;
    @Autowired
    private List<SettingArea> areas;
    @Autowired
    private IdpConnectionSettings connection;

    @Autowired
    private IdpConnectionOperations operations;
    @Autowired
    private LoginSessions sessions;

    private Relay relay;
    private WorkflowControl control;
    private final List<OrchestratorEvent> events = new CopyOnWriteArrayList<>();
    private final List<String> audit = new CopyOnWriteArrayList<>();

    @BeforeEach
    void seed() {
        for (String t : List.of("quvi_user", "quvi_user_role", "quvi_login_session", "quring_audit_log",
                "quring_deployment_setting", "quvi_role_idp_mapping", "quring_user_idp_identity", "quring_mcp_oauth_grant")) {
            jdbc.update("DELETE FROM " + t);
        }
        jdbc.update("DELETE FROM quring_text_store WHERE entity_type = 'idpAllowedEmails'");
        jdbc.update("DELETE FROM quring_deployment_secret WHERE secret_name <> 'macRoot'");
        user("acc", "ACCESS_ADMIN", 9101);
        user("sys", "SYSTEM_ADMIN", 9102);
        relay = new Relay(RelaySettings.DEFAULT, Clock.systemUTC(), e -> audit.add(e.toString()));
        events.clear();
        control = new WorkflowControl("workflow-1", events::add);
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

    private CompletableFuture<String> start(String person, String tool, Map<String, Object> arguments) {
        ToolHandler edit = tool(person, tool);
        return InEnglish.async(() -> {
            try {
                return edit.execute(control, "call-1", tool, arguments);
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
    void theClientSecretIsTypedIntoTheCardStoredSealedAndNeverReadBack() throws Exception {
        CompletableFuture<String> running = start("sys", "EditSettings", args("area", "idp-connection", "op", "set",
                "values", args("issuerUri", "https://idp.example", "clientId", "quring-rp", "name", "Corp SSO",
                        "clientSecret", Map.of("secret", true))));
        Entry.Confirmation card = awaitCard(running);

        assertThat(card.secretFields()).containsExactly("clientSecret");
        assertThat(connection.get()).as("nothing before the press").isEmpty();

        assertThat(relay.decide(card.id(), Decision.APPROVE, "sys", new CardSecrets(Map.of("clientSecret", CLIENT_SECRET)))
                .accepted()).isTrue();
        String result = running.get(10, TimeUnit.SECONDS);

        assertThat(json(result).path("success").asBoolean()).as(result).isTrue();
        assertThat(connection.get()).hasValueSatisfying(c -> {
            assertThat(c.issuerUri()).isEqualTo("https://idp.example");
            assertThat(c.clientId()).isEqualTo("quring-rp");
        });
        assertThat(connection.secret()).contains(CLIENT_SECRET);
        assertThat(jdbc.queryForObject("SELECT secret_value FROM quring_deployment_secret WHERE secret_name = 'idpClientSecret'",
                String.class)).as("sealed at rest").doesNotContain(CLIENT_SECRET);

        String read = tool("sys", "ReadSettings").execute(control, "c", "ReadSettings", args("area", "idp-connection"));
        assertThat(json(read).path("data").path("value").path("clientSecretStored").asBoolean()).isTrue();
        for (String everywhere : List.of(result, read, events.toString(), audit.toString(), String.join("\n",
                jdbc.queryForList("SELECT target || ' ' || reason FROM quring_audit_log", String.class)))) {
            assertThat(everywhere).doesNotContain(CLIENT_SECRET);
        }
    }

    // The encrypted text names the field only, and the secret goes where the issuer says.
    @Test
    void anEncryptedClientSecretIsTakenOnlyForTheIssuerAlreadyStored() throws Exception {
        connected();
        String id = "0".repeat(20);
        SealedAccounts sealed = mock(SealedAccounts.class);
        when(sealed.openValue("conv-1", "sys", id, "idp-connection", "clientSecret")).thenReturn(Optional.of(
                new SealedAccounts.OpenedValue("c-1", "box-1", "print-secret", CLIENT_SECRET)));
        EditAreasTool edit = new EditAreasTool(SettingBundle.SETTINGS, new SettingAreas(areas, sealed), "sys",
                relay.gate("sys", "conv-1", McpClient.none()));

        String refused = edit.execute(control, "c", "EditSettings", args("area", "idp-connection", "op", "set",
                "values", args("issuerUri", "https://other.example", "clientSecret", Map.of("sealed", id))));
        assertThat(json(refused).path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(refused).contains("names no address").doesNotContain(CLIENT_SECRET);
        assertThat(events).isEmpty();

        CompletableFuture<String> running = InEnglish.async(() -> edit.execute(control, "call-1", "EditSettings",
                args("area", "idp-connection", "op", "set", "values", args("clientSecret", Map.of("sealed", id)))));
        relay.decide(awaitCard(running).id(), Decision.APPROVE, "sys");

        assertThat(json(running.get(10, TimeUnit.SECONDS)).path("success").asBoolean()).isTrue();
        assertThat(connection.secret()).contains(CLIENT_SECRET);
        assertThat(connection.get().orElseThrow().issuerUri()).isEqualTo("https://idp.example");
    }

    private void connected(String... domains) {
        connection.save("sys", new IdpConnectionSettings.Connection("https://idp.example", "quring-rp", "", "", true,
                List.of(domains), List.of()), IdpConnectionSettings.SecretChange.KEEP);
    }

    private void bound(String userId) {
        jdbc.update("INSERT INTO quring_user_idp_identity (issuer, subject, user_id, bound_at) VALUES ('https://idp.example',"
                + " ?, ?, CURRENT_TIMESTAMP)", "sub-" + userId, userId);
    }

    @Test
    void theAllowedDomainsAreSetByCardAndOnlyAnExplicitEmptyListRemovesThem() throws Exception {
        connected();
        bound("someone@personal.example");
        CompletableFuture<String> running = start("sys", "EditSettings", args("area", "idp-connection", "op", "set",
                "values", args("allowedDomains", List.of("@Example.COM", "partner.example", "example.com"))));
        Entry.Confirmation card = awaitCard(running);
        assertThat(card.toString()).contains("example.com, partner.example").contains("outside the allowed domains and emails: 1");
        assertThat(connection.get().orElseThrow().allowedDomains()).as("nothing before the press").isEmpty();
        relay.decide(card.id(), Decision.APPROVE, "sys");
        assertThat(json(running.get(10, TimeUnit.SECONDS)).path("success").asBoolean()).isTrue();
        assertThat(connection.get().orElseThrow().allowedDomains()).containsExactly("example.com", "partner.example");

        events.clear();
        CompletableFuture<String> renamed = start("sys", "EditSettings", args("area", "idp-connection", "op", "set",
                "values", args("name", "Corp SSO")));
        relay.decide(awaitCard(renamed).id(), Decision.APPROVE, "sys");
        assertThat(json(renamed.get(10, TimeUnit.SECONDS)).path("success").asBoolean()).isTrue();
        assertThat(connection.get().orElseThrow().allowedDomains()).as("a save that does not name them keeps them")
                .containsExactly("example.com", "partner.example");

        events.clear();
        CompletableFuture<String> removed = start("sys", "EditSettings", args("area", "idp-connection", "op", "set",
                "values", args("allowedDomains", List.of())));
        relay.decide(awaitCard(removed).id(), Decision.APPROVE, "sys");
        assertThat(json(removed.get(10, TimeUnit.SECONDS)).path("success").asBoolean()).isTrue();
        assertThat(connection.get().orElseThrow().allowedDomains()).isEmpty();
    }

    @Test
    void anAllowedEmailIsAddedByCardAndTakingItOutEndsTheSignInsOfItsAccountOnly() throws Exception {
        connected("example.com");
        user("guest@personal.example", "SL_EDITOR", 9104);
        user("other@personal.example", "SL_EDITOR", 9105);
        CompletableFuture<String> added = start("sys", "EditSettings", args("area", "idp-connection", "op", "set",
                "values", args("allowedEmails", List.of("Guest@Personal.example", "other@personal.example"))));
        Entry.Confirmation card = awaitCard(added);
        assertThat(card.toString()).contains("guest@personal.example, other@personal.example");
        assertThat(connection.get().orElseThrow().allowedEmails()).as("nothing before the press").isEmpty();
        relay.decide(card.id(), Decision.APPROVE, "sys");
        assertThat(json(added.get(10, TimeUnit.SECONDS)).path("success").asBoolean()).isTrue();
        assertThat(connection.get().orElseThrow().allowedDomains()).containsExactly("example.com");

        for (String person : List.of("guest@personal.example", "other@personal.example")) {
            bound(person);
            sessions.open(person);
            jdbc.update("INSERT INTO quring_mcp_oauth_grant (grant_id, user_id, refresh_jti, created_at) VALUES (?, ?, ?,"
                    + " CURRENT_TIMESTAMP)", "g-" + person, person, "j-" + person);
        }
        events.clear();
        CompletableFuture<String> renamed = start("sys", "EditSettings", args("area", "idp-connection", "op", "set",
                "values", args("name", "Corp SSO")));
        relay.decide(awaitCard(renamed).id(), Decision.APPROVE, "sys");
        assertThat(json(renamed.get(10, TimeUnit.SECONDS)).path("success").asBoolean()).isTrue();
        assertThat(signedIn()).as("a save that does not name them keeps them").hasSize(2);

        events.clear();
        CompletableFuture<String> removed = start("sys", "EditSettings", args("area", "idp-connection", "op", "set",
                "values", args("allowedEmails", List.of("other@personal.example"))));
        Entry.Confirmation removal = awaitCard(removed);
        assertThat(removal.toString()).contains("signed out as soon as their last tokens run out, connected apps included: "
                + "guest@personal.example.").contains("outside the allowed domains and emails: 0");
        assertThat(signedIn()).as("nothing before the press").hasSize(2);
        jdbc.update("UPDATE quvi_login_session SET touched_at = ? WHERE user_id = 'guest@personal.example'",
                LocalDateTime.now().minusDays(2));
        sessions.open("guest@personal.example");
        relay.decide(removal.id(), Decision.APPROVE, "sys");
        assertThat(json(removed.get(10, TimeUnit.SECONDS)).path("success").asBoolean()).isTrue();
        assertThat(connection.get().orElseThrow().allowedEmails()).containsExactly("other@personal.example");
        assertThat(signedIn()).containsExactly("other@personal.example");
        assertThat(jdbc.queryForList("SELECT user_id FROM quring_mcp_oauth_grant", String.class))
                .containsExactly("other@personal.example");
        assertThat(jdbc.queryForList("SELECT actor || ' ' || target || ' ' || reason FROM quring_audit_log"
                + " WHERE verb = 'GRANT_REVOKED'", String.class)).as("the System Admin did it, not the guest")
                .containsExactly("sys user:guest_personal.example ALLOWED_EMAIL_REMOVED");
        assertThat(jdbc.queryForList("SELECT actor || ' ' || target FROM quring_audit_log WHERE verb = 'LOGOUT'"
                + " ORDER BY target", String.class)).as("each session that was open, and one already idle as its own end")
                .containsExactly("guest@personal.example allowed_email_removed", "guest@personal.example timeout");
    }

    private List<String> signedIn() {
        return jdbc.queryForList("SELECT user_id FROM quvi_login_session ORDER BY user_id", String.class);
    }

    @Test
    void allowedEmailsThatWouldOpenTheDoorWiderOrLockOutThePersonSavingAreRefusedBeforeACard() throws Exception {
        connected("example.com");
        user("boss@personal.example", "SYSTEM_ADMIN", 9103);
        bound("boss@personal.example");
        Map<String, Object> mine = args("allowedEmails", List.of("boss@personal.example"));
        connection.save("sys", new IdpConnectionSettings.Connection("https://idp.example", "quring-rp", "", "", true,
                List.of("example.com"), List.of("boss@personal.example")), IdpConnectionSettings.SecretChange.KEEP);
        for (Map<String, Object> refused : List.of(args("allowedEmails", List.of()),
                args("allowedEmails", List.of("boss@personal.example", "*@other.example")),
                args("allowedEmails", List.of("boss@personal.example", "other.example")),
                args("allowedDomains", List.of(), "allowedEmails", List.of("boss@personal.example")),
                args("allowedDomains", List.of()))) {
            JsonNode result = json(tool("boss@personal.example", "EditSettings").execute(control, "c", "EditSettings",
                    args("area", "idp-connection", "op", "set", "values", refused)));
            assertThat(result.path("success").asBoolean()).as(refused + " " + result).isFalse();
        }
        assertThat(events).as("no card").isEmpty();
        assertThatThrownBy(() -> operations.save("boss@personal.example", new IdpApi.ConnectionSave("https://idp.example",
                "quring-rp", null, null, null, null, null, List.of()))).isInstanceOf(SettingRejectedException.class);
        assertThat(connection.get().orElseThrow().allowedEmails()).isEqualTo(mine.get("allowedEmails"));
    }

    @Test
    void manyAllowedEmailsAreKeptWhole() {
        List<String> many = IntStream.range(100, 200).mapToObj(i -> "someone.with.a.long.name" + i + "@personal.example").toList();
        connection.save("sys", new IdpConnectionSettings.Connection("https://idp.example", "quring-rp", "", "", true,
                List.of("example.com"), many), IdpConnectionSettings.SecretChange.KEEP);
        assertThat(connection.get().orElseThrow().allowedEmails()).isEqualTo(many);
        connection.clear("sys");
        connected("example.com");
        assertThat(connection.get().orElseThrow().allowedEmails()).as("a removed connection leaves none behind").isEmpty();
    }

    @Test
    void domainsThatWouldLockOutThePersonSavingThemOrAreNotDomainsAreRefusedBeforeACard() throws Exception {
        connected();
        user("boss@example.com", "SYSTEM_ADMIN", 9103);
        bound("boss@example.com");
        for (Object refused : List.of(List.of("other.example"), List.of("sub.example.com"), List.of("*.example.com"),
                List.of("example"), List.of("example.com", "https://x.example"))) {
            JsonNode result = json(tool("boss@example.com", "EditSettings").execute(control, "c", "EditSettings",
                    args("area", "idp-connection", "op", "set", "values", args("allowedDomains", refused))));
            assertThat(result.path("success").asBoolean()).as(refused + " " + result).isFalse();
        }
        assertThat(events).as("no card").isEmpty();
        assertThatThrownBy(() -> operations.save("boss@example.com", new IdpApi.ConnectionSave("https://idp.example",
                "quring-rp", null, null, null, null, List.of("other.example"), null))).isInstanceOf(SettingRejectedException.class);
        assertThatThrownBy(() -> operations.save("boss@example.com", new IdpApi.ConnectionSave("https://idp.example",
                "quring-rp", null, null, null, false, List.of("example.com"), null))).isInstanceOf(SettingRejectedException.class);
        assertThat(connection.get().orElseThrow().allowedDomains()).isEmpty();

        assertThat(operations.save("boss@example.com", new IdpApi.ConnectionSave("https://idp.example", "quring-rp", null,
                null, null, null, List.of("example.com"), null)).allowedDomains()).containsExactly("example.com");
    }

    @Test
    void anAccessAdminCannotOpenTheConnectionAndASystemAdminCannotOpenTheScimToken() throws Exception {
        // 설정 도구는 누구나 받지만(내 설정이 있다) 로그인 제공자는 System Admin 의 영역이다
        JsonNode connectionRefused = json(tool("acc", "EditSettings").execute(control, "c", "EditSettings",
                args("area", "idp-connection", "op", "delete")));
        assertThat(connectionRefused.path("error").path("code").asText()).isEqualTo("NOT_AUTHORIZED");
        assertThat(json(tool("acc", "ReadSettings").execute(control, "c", "ReadSettings", args())).path("data")
                .path("areas").toString()).doesNotContain("idp-connection");

        JsonNode scim = json(tool("sys", "EditPeople").execute(control, "c", "EditPeople",
                args("area", "scim-token", "op", "add")));
        assertThat(scim.path("error").path("code").asText()).isEqualTo("NOT_AUTHORIZED");
        assertThat(events).isEmpty();
    }

    @Test
    void aScimTokenIsShownToThePersonWhoPressedTheCardOnly() throws Exception {
        CompletableFuture<String> running = start("acc", "EditPeople", args("area", "scim-token", "op", "add"));
        Entry.Confirmation card = awaitCard(running);

        DecisionResult pressed = relay.decide(card.id(), Decision.APPROVE, "acc");
        String result = running.get(10, TimeUnit.SECONDS);

        String token = pressed.issued().get("token");
        assertThat(token).startsWith("scim_");
        assertThat(result).doesNotContain(token);
        assertThat(events.toString()).doesNotContain(token);
        assertThat(audit.toString()).doesNotContain(token);
        String read = tool("acc", "ReadPeople").execute(control, "c", "ReadPeople", args("area", "scim-token"));
        assertThat(read).doesNotContain(token);
        assertThat(json(read).path("data").path("value").path("issued").asBoolean()).isTrue();
    }

    @Test
    void theRoleMappingIsChangedByCardAndTriedWithoutOneAndOnlyByAnAccessAdmin() throws Exception {
        JsonNode tried = json(tool("acc", "EditPeople").execute(control, "c", "EditPeople",
                args("area", "role-idp-mappings", "op", "test", "values", args("mappings", List.of(
                        args("role", "SL_EDITOR", "attribute", "groups", "value", "analysts")),
                        "attributes", args("groups", List.of("analysts"))))));
        assertThat(tried.path("success").asBoolean()).as(tried.toString()).isTrue();
        assertThat(tried.path("data").path("roles").toString()).contains("SL_EDITOR");
        assertThat(events).isEmpty();

        CompletableFuture<String> running = start("acc", "EditPeople", args("area", "role-idp-mappings", "op", "set",
                "values", args("mappings", List.of(args("role", "SL_EDITOR", "attribute", "groups", "value", "analysts")))));
        Entry.Confirmation card = awaitCard(running);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quvi_role_idp_mapping", Integer.class)).isZero();
        relay.decide(card.id(), Decision.APPROVE, "acc");
        assertThat(json(running.get(10, TimeUnit.SECONDS)).path("success").asBoolean()).isTrue();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quvi_role_idp_mapping", Integer.class)).isEqualTo(1);
    }

    @Test
    void theSigningKeyIsRotatedOnlyAfterTheCardIsPressed() throws Exception {
        CompletableFuture<String> running = start("sys", "EditSettings", args("area", "signing-key", "op", "run"));
        Entry.Confirmation card = awaitCard(running);
        assertThat(running).isNotDone();

        relay.decide(card.id(), Decision.APPROVE, "sys");
        // A rotation makes a real RSA pair: up to several seconds of CPU in a test JVM (no C2), more while other test JVMs share it.
        JsonNode result = json(running.get(60, TimeUnit.SECONDS));

        assertThat(result.path("success").asBoolean()).as(result.toString()).isTrue();
        assertThat(jdbc.queryForList("SELECT target || ' ' || reason FROM quring_audit_log WHERE verb = 'SIGNING_KEY_ROTATED'",
                String.class)).hasSize(1);
    }

    @Test
    void theEnvironmentsConnectionIsTakenIntoTheSettingsOnceAndNeverReadAgain() {
        IdpConnectionSettings.Connection fromEnv = new IdpConnectionSettings.Connection("https://idp.example", "rp-env",
                "openid profile email", "Env SSO", true, List.of("example.com"), List.of());

        assertThat(connection.seedOnce(fromEnv, "env-secret-1")).isTrue();
        assertThat(connection.get()).hasValueSatisfying(c -> {
            assertThat(c.clientId()).isEqualTo("rp-env");
            assertThat(c.allowedDomains()).containsExactly("example.com");
        });
        assertThat(connection.secret()).contains("env-secret-1");

        connection.save("sys", new IdpConnectionSettings.Connection("https://idp2.example", "rp-screen", "", "", true, List.of(), List.of()),
                IdpConnectionSettings.SecretChange.KEEP);
        assertThat(connection.seedOnce(fromEnv, "env-secret-2")).as("the environment is read once").isFalse();
        assertThat(connection.get()).hasValueSatisfying(c -> assertThat(c.clientId()).isEqualTo("rp-screen"));
        assertThat(connection.secret()).contains("env-secret-1");

        connection.clear("sys");
        assertThat(connection.seedOnce(fromEnv, "env-secret-3")).as("a removed connection does not come back").isFalse();
        assertThat(connection.get()).isEmpty();
        assertThat(connection.secretStored()).isFalse();
    }

    @Test
    void aStartThatTookNothingFromTheEnvironmentLeavesTheNextOneFreeToTakeIt() {
        IdpConnectionSettings.Connection none = new IdpConnectionSettings.Connection("", "", "", "", true, List.of(), List.of());
        IdpConnectionSettings.Connection invalid = new IdpConnectionSettings.Connection("idp.example", "rp-env", "", "", true,
                List.of(), List.of());
        IdpConnectionSettings.Connection fromEnv = new IdpConnectionSettings.Connection("https://idp.example", "rp-env", "", "",
                true, List.of(), List.of());

        assertThat(connection.seedOnce(none, "")).isFalse();
        assertThat(connection.seedOnce(invalid, "env-secret-1")).isFalse();
        assertThat(connection.secretStored()).isFalse();
        assertThat(connection.seedOnce(fromEnv, "env-secret-2")).isTrue();
        assertThat(connection.get()).hasValueSatisfying(c -> assertThat(c.clientId()).isEqualTo("rp-env"));
        assertThat(connection.secret()).contains("env-secret-2");

        connection.clear("sys");
        assertThat(connection.seedOnce(fromEnv, "env-secret-3")).as("taken, then removed").isFalse();
    }

    @Test
    void theMarkAnEarlierVersionLeftWithoutTakingAConnectionDoesNotCloseTheEnvironment() {
        jdbc.update("INSERT INTO quring_deployment_setting (setting_key, setting_value, updated_by, updated_at)"
                + " VALUES ('idp.seeded', 'true', 'environment', CURRENT_TIMESTAMP)");

        assertThat(connection.seedOnce(new IdpConnectionSettings.Connection("https://idp.example", "rp-env", "", "", true,
                List.of(), List.of()), "env-secret-1")).isTrue();
        assertThat(connection.get()).hasValueSatisfying(c -> assertThat(c.clientId()).isEqualTo("rp-env"));
    }
}
