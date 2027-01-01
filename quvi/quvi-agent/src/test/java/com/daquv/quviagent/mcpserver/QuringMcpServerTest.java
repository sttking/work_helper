package com.daquv.quviagent.mcpserver;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.contract.CustomContextApi;
import com.daquv.quviagent.customcontext.CustomContextChanges;
import com.daquv.quviagent.group.GroupRows;
import com.daquv.quviagent.issuer.AccessTokens;
import com.daquv.quviagent.issuer.IssuerSettings;
import com.daquv.quviagent.mcp.HttpMcpClient;
import com.daquv.quviagent.mcp.McpServerSet;
import com.daquv.quviagent.mcp.McpToolSpec;
import com.daquv.quviagent.permission.TestPermissions;
import com.daquv.quviagent.relay.Decision;
import com.daquv.quviagent.relay.GateWorkflow;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.RelaySettings;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.session.ClientTools;
import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.words.Words;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * boundary — one quring operates another over HTTP. The person's write there is confirmed on one card in the conversation
 * here, which names that quring; before the press, after a refusal, and for a client that cannot ask, nothing is written.
 * An acceptance works once, for the person, client and arguments it was given for, and only while the card would still say
 * the same. Whoever calls has the roles their own account has there. No secret crosses: a write that takes or makes one is
 * refused with the address to do it at. Only a token of this address opens it, and that token opens nothing else.
 *
 * Rule: AGH-I41
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "quvi.agent.issuer.url=https://other.example")
class QuringMcpServerTest {

    private static final String ADDRESS = "https://other.example/mcp/quring";

    @LocalServerPort
    private int port;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private Accounts accounts;
    @Autowired
    private AccessTokens tokens;
    @Autowired
    private IssuerSettings issuer;
    @Autowired
    private CustomContextChanges contextChanges;

    private final Relay here = new Relay(RelaySettings.DEFAULT, Clock.systemUTC(), entry -> { });
    private final List<Entry.Confirmation> cards = new ArrayList<>();
    private Runnable beforePress = () -> { };

    @BeforeEach
    void seed() {
        for (String t : List.of("quvi_user", "quvi_user_role", "quvi_custom_role", "quvi_custom_role_member",
                "quring_audit_log", "quring_deployment_setting", "quring_oauth_code_use", "quring_trigger")) {
            jdbc.update("DELETE FROM " + t);
        }
        user("acc", "ACCESS_ADMIN", 9101);
        user("acc2", "ACCESS_ADMIN", 9102);
        user("sys", "SYSTEM_ADMIN", 9103);
        user("ana", "SL_EDITOR", 9104);
        jdbc.update("UPDATE quvi_user SET ui_probe_allowed = 1 WHERE user_id = 'ana'");
        cards.clear();
    }

    @AfterEach
    void leaveNoSharedItems() {
        jdbc.update("DELETE FROM quring_custom_context");
        jdbc.update("DELETE FROM quring_custom_context_change");
        jdbc.update("DELETE FROM quring_text_store WHERE entity_type IN ('customContext', 'customContextChange')");
        jdbc.update("DELETE FROM quring_custom_role_permission");
        jdbc.update("DELETE FROM quring_group_restriction WHERE group_id = 9201");
        jdbc.update("DELETE FROM quring_group_member WHERE group_id = 9201");
        jdbc.update("DELETE FROM quring_group WHERE group_id = 9201");
    }

    private void user(String id, String role, long roleId) {
        jdbc.update("INSERT INTO quvi_user (user_id, user_pwd, user_nm, universe_id, must_change_password,"
                + " link_entry_allowed, ui_probe_allowed) VALUES (?, 'x', ?, NULL, 0, 0, 0)", id, id);
        jdbc.update("INSERT INTO quvi_user_role (user_role_id, user_id, role_cd, source_cd, granted_by, granted_at)"
                + " VALUES (?, ?, ?, 'DIRECT', 'acc', CURRENT_TIMESTAMP)", roleId, id, role);
    }

    private String token(String person, String audience, String client) {
        return tokens.mint(accounts.usable(person).orElseThrow(), audience, client, Duration.ofMinutes(5)).token();
    }

    private String token(String person) {
        return token(person, ADDRESS, "client-1");
    }

    private URI at(String path) {
        return URI.create("http://127.0.0.1:" + port + path);
    }

    /** The conversation of this quring, with the other one registered as {@code trial}. */
    private ToolGate conversationOf(String person) {
        ToolGate gate = here.gate(person, "conv-1", McpServerSet.of(List.of(new McpServerSet.Member("trial",
                "other.example", HttpMcpClient.stateless(at("/mcp/quring"), () -> token(person)))), null));
        gate.listTools();
        return gate;
    }

    private String call(ToolGate gate, String tool, Map<String, Object> args, String person, Decision decision) {
        return gate.call(new GateWorkflow() {
            @Override
            public String workflowId() {
                return "w1";
            }

            @Override
            public boolean isCancelled() {
                return false;
            }

            @Override
            public void emit(OrchestratorEvent event) {
                if (event instanceof OrchestratorEvent.EntryStarted s && s.entry() instanceof Entry.Confirmation c) {
                    cards.add(c);
                    beforePress.run();
                    here.decide(c.id(), decision, person);
                }
            }

            @Override
            public String modelNote(String toolCallId) {
                return null;
            }
        }, "c1", tool, args);
    }

    private static Map<String, Object> uiProbe(String account, String value) {
        return Map.of("area", "accounts", "op", "update", "id", account, "values", Map.of("uiProbe", value));
    }

    private int probeOf(String account) {
        return jdbc.queryForObject("SELECT ui_probe_allowed FROM quvi_user WHERE user_id = ?", Integer.class, account);
    }

    private JsonNode rpc(String bearer, String method, ObjectNode params, boolean canAsk) throws Exception {
        ObjectNode meta = params.putObject("_meta").put("io.modelcontextprotocol/protocolVersion", "2026-07-28");
        ObjectNode capabilities = meta.putObject("io.modelcontextprotocol/clientCapabilities");
        if (canAsk) {
            capabilities.putObject("elicitation").putObject("form");
        }
        ObjectNode body = JsonMappers.DEFAULT.createObjectNode().put("jsonrpc", "2.0").put("id", 1).put("method", method);
        body.set("params", params);
        HttpResponse<String> answer = post("/mcp/quring", bearer, body.toString());
        assertThat(answer.statusCode()).as(answer.body()).isEqualTo(200);
        return JsonMappers.DEFAULT.readTree(answer.body()).path("result");
    }

    private HttpResponse<String> post(String path, String bearer, String body) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(at(path)).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (bearer != null) {
            request.header("Authorization", "Bearer " + bearer);
        }
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static ObjectNode params(String tool, Map<String, Object> args) {
        ObjectNode params = JsonMappers.DEFAULT.createObjectNode().put("name", tool);
        params.set("arguments", JsonMappers.DEFAULT.valueToTree(args));
        return params;
    }

    private static ObjectNode accepting(ObjectNode call, JsonNode asked) {
        call.put("requestState", asked.path("requestState").asText());
        call.putObject("inputResponses").putObject("confirm").put("action", "accept").putObject("content");
        return call;
    }

    private static String textOf(JsonNode result) {
        return result.path("content").path(0).path("text").asText();
    }

    @Test
    void anAccountsScreenCheckIsTurnedOffThereByOneCardHere() {
        String result = call(conversationOf("acc"), "trial__EditPeople", uiProbe("ana", "OFF"), "acc", Decision.APPROVE);

        assertThat(result).contains("Saved.");
        assertThat(probeOf("ana")).isZero();
        assertThat(cards).hasSize(1);
        assertThat(cards.get(0).source()).isEqualTo("trial (other.example)");
        assertThat(cards.get(0).summary().get(0)).contains("ana");
        assertThat(cards.get(0).changes()).anyMatch(c -> "uiProbe".equals(c.target()) && "OFF".equals(c.to()));
        assertThat(jdbc.queryForList("SELECT actor FROM quring_audit_log WHERE verb = 'CONFIRMATION_APPROVED'", String.class))
                .containsExactly("acc");
    }

    @Test
    void theCardStandsInTheLanguageOfTheScreenItIsPressedOn_notOfTheAccountThere() {
        String result;
        try (Words.Scope english = Words.speak("en")) {
            result = call(conversationOf("acc"), "trial__EditPeople", uiProbe("ana", "OFF"), "acc", Decision.APPROVE);
        }

        assertThat(result).as("the card made again for the acceptance is the one accepted").contains("Saved.");
        assertThat(cards.get(0).summary().get(0)).isEqualTo("Changes the account \"ana\".");
        assertThat(cards.get(0).changes()).allSatisfy(c -> assertThat(c.shown().name()).matches("[ -~]+"));
    }

    @Test
    void nothingIsWrittenBeforeThePressNorAfterARefusal() {
        List<Integer> whileAsked = new ArrayList<>();
        beforePress = () -> whileAsked.add(probeOf("ana"));

        String result = call(conversationOf("acc"), "trial__EditPeople", uiProbe("ana", "OFF"), "acc", Decision.REJECT);

        assertThat(result).contains("CONFIRMATION_REJECTED");
        assertThat(whileAsked).containsExactly(1);
        assertThat(probeOf("ana")).isEqualTo(1);
    }

    @Test
    void whatChangedWhileThePersonWasAskedIsNotWrittenOver() {
        beforePress = () -> jdbc.update("UPDATE quvi_user SET ui_probe_allowed = 2 WHERE user_id = 'ana'");

        String result = call(conversationOf("acc"), "trial__EditPeople", uiProbe("ana", "OFF"), "acc", Decision.APPROVE);

        assertThat(result).contains("Nothing was written");
        assertThat(probeOf("ana")).isEqualTo(2);
    }

    @Test
    void anAcceptanceWorksOnceAndOnlyForItsPersonClientAndArguments() throws Exception {
        JsonNode asked = rpc(token("acc"), "tools/call", params("EditPeople", uiProbe("ana", "OFF")), true);
        assertThat(asked.path("resultType").asText()).isEqualTo("input_required");

        for (JsonNode refused : List.of(
                rpc(token("acc2"), "tools/call", accepting(params("EditPeople", uiProbe("ana", "OFF")), asked), true),
                rpc(token("acc", ADDRESS, "client-2"), "tools/call",
                        accepting(params("EditPeople", uiProbe("ana", "OFF")), asked), true),
                rpc(token("acc"), "tools/call", accepting(params("EditPeople", uiProbe("ana", "READ_ONLY")), asked), true))) {
            assertThat(refused.path("isError").asBoolean()).isTrue();
            assertThat(textOf(refused)).contains("belongs to another call");
        }
        assertThat(probeOf("ana")).isEqualTo(1);

        assertThat(textOf(rpc(token("acc"), "tools/call", accepting(params("EditPeople", uiProbe("ana", "OFF")), asked),
                true))).contains("Saved.");
        jdbc.update("UPDATE quvi_user SET ui_probe_allowed = 1 WHERE user_id = 'ana'");
        JsonNode again = rpc(token("acc"), "tools/call", accepting(params("EditPeople", uiProbe("ana", "OFF")), asked), true);
        assertThat(textOf(again)).contains("already used");
        assertThat(probeOf("ana")).isEqualTo(1);
    }

    @Test
    void aClientThatCannotAskReadsButWritesNothing() throws Exception {
        assertThat(textOf(rpc(token("acc"), "tools/call", params("ReadPeople", Map.of("area", "accounts")), false)))
                .contains("ana");

        JsonNode refused = rpc(token("acc"), "tools/call", params("EditPeople", uiProbe("ana", "OFF")), false);

        assertThat(refused.path("isError").asBoolean()).isTrue();
        assertThat(probeOf("ana")).isEqualTo(1);
    }

    @Test
    void whatAGroupThereAsksFirstIsAskedOnce_aReadOnItsLimitAndAWriteByItsOwnCard() {
        jdbc.update("INSERT INTO quring_group (group_id, group_nm, source_cd, created_by, created_at, updated_by, updated_at)"
                + " VALUES (9201, 'careful', 'QURING', 'acc', CURRENT_TIMESTAMP, 'acc', CURRENT_TIMESTAMP)");
        GroupRows.member(jdbc, 9201, "acc");
        for (String tool : List.of("ReadPeople", "EditPeople")) {
            jdbc.update("INSERT INTO quring_group_restriction (group_id, kind_cd, restriction_value) VALUES (9201, 'TOOL_ASK', ?)", tool);
        }

        String rejected = call(conversationOf("acc"), "trial__ReadPeople", Map.of("area", "accounts"), "acc", Decision.REJECT);
        assertThat(rejected).contains("CONFIRMATION_REJECTED").doesNotContain("ana");
        assertThat(call(conversationOf("acc"), "trial__ReadPeople", Map.of("area", "accounts"), "acc", Decision.APPROVE))
                .contains("ana");
        assertThat(cards).hasSize(2);
        assertThat(jdbc.queryForList("SELECT DISTINCT basis FROM quring_audit_log WHERE verb = 'CONFIRMATION_REQUESTED'",
                String.class)).containsExactly("limit");

        assertThat(call(conversationOf("acc"), "trial__EditPeople", uiProbe("ana", "OFF"), "acc", Decision.APPROVE))
                .contains("Saved.");
        assertThat(cards).hasSize(3);
        assertThat(probeOf("ana")).isZero();
    }

    @Test
    void aWriteThatMakesASecretIsLeftToThatQuringsOwnScreen() {
        String result = call(conversationOf("acc"), "trial__EditPeople", Map.of("area", "accounts", "op", "add", "values",
                Map.of("loginId", "new.user", "name", "New", "roles", List.of("SL_EDITOR"))), "acc", Decision.APPROVE);

        assertThat(result).contains("https://other.example");
        assertThat(cards).isEmpty();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quvi_user WHERE user_id = 'new.user'", Integer.class)).isZero();
    }

    @Test
    void aTriggersCallKeyIsNeitherMadeNorRenewedThroughHere() {
        String made = call(conversationOf("acc"), "trial__EditTrigger", Map.of("op", "create", "name", "n", "source", "CALL",
                "message", "m"), "acc", Decision.APPROVE);

        assertThat(made).contains("https://other.example").doesNotContain("callKey");
        assertThat(triggers()).isEmpty();

        jdbc.update("INSERT INTO quring_trigger (trigger_id, owner_id, trigger_nm, source_kind, enabled, failure_count,"
                + " created_at, updated_at) VALUES (1, 'acc', 'n', 'CALL', 1, 0, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)");
        String renewed = call(conversationOf("acc"), "trial__EditTrigger", Map.of("op", "rotateKey", "triggerId", "1"), "acc",
                Decision.APPROVE);

        assertThat(renewed).contains("https://other.example").doesNotContain("callKey");
        assertThat(cards).isEmpty();
    }

    @Test
    void minutesAreCountedFromTheApprovalHoweverLongThePersonTook() {
        beforePress = () -> {
            try {
                Thread.sleep(2_100);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        };

        LocalDateTime asked = LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.SECONDS);
        String result = call(conversationOf("acc"), "trial__EditTrigger", Map.of("op", "create", "name", "n", "source", "ONCE",
                "message", "m", "afterMinutes", 15), "acc", Decision.APPROVE);

        assertThat(result).contains("Trigger created");
        assertThat(triggers()).hasSize(1);
        LocalDateTime fires = ((Timestamp) triggers().get(0).get("next_fire_at")).toLocalDateTime();
        assertThat(fires).isAfterOrEqualTo(asked.plusMinutes(15).plusSeconds(2));
        assertThat(cards.get(0).toString()).contains("승인하고 15분 뒤")
                .doesNotContain("(Asia/Seoul)");
    }

    @Test
    void aSharedMemoryOrSkillChangeThatWaitsForApprovalIsAskedForOnlyAfterThePress() throws Exception {
        TestPermissions.grant(jdbc, "ana", "quring.shared-context.write");
        TestPermissions.grant(jdbc, "acc", "quring.shared-context.write");
        TestPermissions.grant(jdbc, "acc", "quring.shared-context.maintain");
        contextChanges.request("acc", new CustomContextApi.ChangeInput("CREATE", null, "SKILL", "Totals", "when totals",
                "add a total row", true, null));
        Map<String, Map<String, Object>> writes = Map.of(
                "AddContext", Map.of("type", "skill", "name", "Quarter close", "description", "when closing", "content", "b"),
                "EditContext", Map.of("type", "skill", "name", "Totals", "description", "when adding up"),
                "DeleteContext", Map.of("type", "skill", "name", "Totals"));

        for (Map.Entry<String, Map<String, Object>> write : writes.entrySet()) {
            String tool = write.getKey();
            jdbc.update("DELETE FROM quring_custom_context_change");

            JsonNode cannotAsk = rpc(token("ana"), "tools/call", params(tool, write.getValue()), false);
            assertThat(cannotAsk.path("isError").asBoolean()).as(tool).isTrue();
            assertThat(textOf(cannotAsk)).contains("did not declare that it can ask");
            JsonNode asked = rpc(token("ana"), "tools/call", params(tool, write.getValue()), true);
            assertThat(asked.path("resultType").asText()).as(tool).isEqualTo("input_required");
            assertThat(asked.path("inputRequests").path("confirm").path("params").path("message").asText())
                    .contains("Approval Request", "내 이름으로");
            assertThat(requestStates()).as(tool).isEmpty();

            JsonNode done = rpc(token("ana"), "tools/call", accepting(params(tool, write.getValue()), asked), true);
            assertThat(done.path("isError").asBoolean()).as(textOf(done)).isFalse();
            assertThat(requestStates()).as(tool).containsExactly("PENDING");
        }
    }

    @Test
    void aPersonWhoMayNotAskForASharedChangeIsRefusedWithoutACard() {
        String result = call(conversationOf("ana"), "trial__AddContext", Map.of("type", "skill", "name", "Quarter close",
                "description", "when closing", "content", "b"), "ana", Decision.APPROVE);

        assertThat(result).contains("no Approval Request was made");
        assertThat(cards).isEmpty();
        assertThat(requestStates()).isEmpty();
    }

    private List<String> requestStates() {
        return jdbc.queryForList("SELECT state_cd FROM quring_custom_context_change", String.class);
    }

    private List<Map<String, Object>> triggers() {
        return jdbc.queryForList("SELECT * FROM quring_trigger");
    }

    @Test
    void eachPersonIsOfferedWhatTheirRolesThereOpenAndNothingThatNeedsAConversationThere() {
        List<String> admin = conversationOf("acc").listTools().stream().map(McpToolSpec::name).toList();
        List<String> editor = conversationOf("ana").listTools().stream().map(McpToolSpec::name).toList();

        assertThat(admin).contains("trial__EditPeople", "trial__EditSettings", "trial__ListTriggers", "trial__ListContexts")
                .allMatch(name -> name.startsWith("trial__") && ClientTools.NAMES.contains(name.substring(7)));
        assertThat(editor).doesNotContain("trial__EditPeople", "trial__ReadPeople", "trial__GetAgentLog");
        assertThat(conversationOf("sys").listTools()).extracting(McpToolSpec::name).contains("trial__GetAgentLog");
    }

    @Test
    void onlyATokenOfThisAddressOpensItAndItOpensNothingElse() throws Exception {
        assertThat(issuer.knows(ADDRESS)).as("a person may consent to it with no setting").isTrue();
        String ping = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}";

        HttpResponse<String> none = post("/mcp/quring", null, ping);
        assertThat(none.statusCode()).isEqualTo(401);
        assertThat(none.headers().firstValue("WWW-Authenticate").orElse(""))
                .contains("https://other.example/.well-known/oauth-protected-resource/mcp/quring");
        assertThat(post("/mcp/quring", token("acc", "https://other.example", "quring"), ping).statusCode()).isEqualTo(401);
        assertThat(post("/mcp/quring", token("acc"), ping).statusCode()).isEqualTo(200);

        HttpResponse<String> api = HttpClient.newHttpClient().send(HttpRequest.newBuilder(at("/api/settings"))
                .header("Authorization", "Bearer " + token("acc")).build(), HttpResponse.BodyHandlers.ofString());
        assertThat(api.statusCode()).isEqualTo(401);
    }

    @Test
    void aSystemAdminClosesItForEveryone() throws Exception {
        Map<String, Object> close = new HashMap<>(Map.of("area", "own-mcp-server", "op", "set", "values", Map.of("open", false)));
        assertThat(call(conversationOf("sys"), "trial__EditSettings", close, "sys", Decision.APPROVE)).contains("Saved.");

        assertThat(post("/mcp/quring", token("sys"), "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}").statusCode())
                .isEqualTo(404);
    }
}
