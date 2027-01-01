package com.daquv.quviagent.apps;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.daquv.quviagent.atrest.DeploymentSecrets;
import com.daquv.quviagent.atrest.SignedPayloads;
import com.daquv.quviagent.identity.PersonMcpTokens;
import com.daquv.quviagent.identity.PersonRuns;
import com.daquv.quviagent.mcp.AttachedServers;
import com.daquv.quviagent.mcp.McpConsentRequired;
import com.daquv.quviagent.mcp.McpServer;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.RelaySettings;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * invariant — an app's tool call runs as the person, with the grant they gave that one server (none yet ends the
 * call with the consent link, nothing run): a tool that declares
 * itself read-only runs at once; any other runs only after the person approves that one call, and a rejected call
 * reaches nothing. An approval is bound to the call it was asked for and is taken once. A server that asks for its own
 * writes is asked once — its question is the confirmation, quring adds none. A question quring puts itself leaves nothing of the
 * arguments out. A server's question whose one
 * decision is an action beside a default refusal is put as Approve and Reject, and Approve sends that action with every
 * other field as the server filled it; a question with more than one action is not put to the person. Every line of it
 * names the app. The question, the person's decision and what is sent for it are one call: the same Call ID goes to the server
 * and stands on every line. An answer after the time the question stands is neither an approval nor a rejection: nothing runs,
 * no server is told of a decision, and the line says that it expired.
 *
 * Rule: QAP-I7, QAP-C1, QAP-A1, QAP-I2, QAP-I3, QAP-I4, QAP-I5, QRG-I4, AU-C16
 */
class AppToolCallsTest {

    // 서버가 스스로 밝힌 이름 — 앱은 이것으로 서버를 가리킨다. 배포가 붙인 이름(first·second)과 다르다.
    private static final String STORE = "store";
    private static final String NOTES = "notes";

    // 이 배포 자신의 읽기 — 읽은 사람을 답에 싣고, eve 는 읽을 수 없다.
    private static final DeploymentReads.Read OWN = new DeploymentReads.Read() {
        @Override
        public String name() {
            return "ReadOwn";
        }

        @Override
        public Map<String, Object> schema() {
            return Map.of("type", "object", "properties", Map.of("part", Map.of("type", "string")));
        }

        @Override
        public Object read(String person, Map<String, Object> arguments) {
            if ("eve".equals(person)) {
                throw new DeploymentReads.Refused("NOT_AUTHORIZED", "needs the Permission x");
            }
            return Map.of("reader", person);
        }
    };

    private FakeServer data;
    private FakeServer secondServer;
    private final List<AuditEntry> audit = new CopyOnWriteArrayList<>();
    private final List<String> asked = new CopyOnWriteArrayList<>();
    private AppToolCalls calls;
    // 확인 표의 시계만 앞으로 민다.
    private Duration later = Duration.ZERO;

    @BeforeEach
    void setUp() throws IOException {
        data = new FakeServer(STORE);
        secondServer = new FakeServer(NOTES);
        DeploymentSecrets secrets = mock(DeploymentSecrets.class);
        when(secrets.derive(anyString(), anyString())).thenReturn(new byte[32]);
        PersonRuns runs = new PersonRuns() {
            @Override
            public boolean startRun(String userId) {
                return true;
            }

            @Override
            public boolean isUsable(String userId) {
                return !"blocked".equals(userId);
            }
        };
        PersonMcpTokens grants = new PersonMcpTokens() {
            @Override
            public String token(String person, URI server) {
                if ("unconnected".equals(person) || "half".equals(person) && server.equals(data.address())) {
                    throw new McpConsentRequired(server.getHost(), "https://quring.example/consent");
                }
                asked.add(person + "@" + server);
                return "grant-" + person;
            }
        };
        AttachedServers servers = new AttachedServers(() -> List.of(
                new McpServer("first", data.address(), true, false),
                new McpServer("second", secondServer.address(), false, false)));
        Clock signing = mock(Clock.class);
        when(signing.millis()).thenAnswer(i -> Clock.systemUTC().millis() + later.toMillis());
        calls = new AppToolCalls(new Relay(RelaySettings.DEFAULT, Clock.systemUTC(), audit::add), runs, grants,
                new SignedPayloads(secrets, signing), servers, person -> Set.of(),
                new InMemoryAppConfirmationUses(Clock.systemUTC()),
                new DeploymentReads(List.of(OWN), audit::add));
    }

    @AfterEach
    void tearDown() {
        data.close();
        secondServer.close();
    }

    @Test
    void aToolDeclaredReadOnlyRunsAtOnceWithThePersonsGrantForThatServer() {
        AppToolCalls.Outcome outcome = calls.call("ada", "probe", NOTES, "ListThings", Map.of("q", "x"));

        assertThat(outcome).isEqualTo(new AppToolCalls.Outcome.Done("things for x", null));
        assertThat(secondServer.ran).containsExactly("ListThings");
        // Finding the server by its own name asks each listed server who it is, with that person's grant for that server.
        assertThat(asked).contains("ada@" + secondServer.address()).allMatch(a -> a.startsWith("ada@"));
        assertThat(secondServer.authorizations).allMatch(a -> a.equals("Bearer grant-ada"));
        assertThat(data.ran).isEmpty();
    }

    // incident (#11509): opening a moved report asked the person once for each of its Data Endpoints, every time it opened,
    // because the one tool that read them also runs saved writes and so carried no read-only declaration.
    @Test
    void aDataEndpointReadRunsUnaskedWhileACallOfTheSameServerIsStillAsked() {
        for (String endpointId : List.of("endpoint-a1", "endpoint-a2", "endpoint-a3")) {
            assertThat(calls.call("ada", "probe", NOTES, "ReadDataEndpoint", Map.of("endpointId", endpointId)))
                    .isEqualTo(new AppToolCalls.Outcome.Done("ReadDataEndpoint " + endpointId, null));
        }
        assertThat(secondServer.ran).containsExactly("ReadDataEndpoint", "ReadDataEndpoint", "ReadDataEndpoint");

        Map<String, Object> write = Map.of("endpointId", "endpoint-w1", "params", Map.of("note", "x"));
        AppToolCalls.Outcome asked = calls.call("ada", "probe", NOTES, "CallDataEndpoint", write);

        assertThat(asked).isInstanceOf(AppToolCalls.Outcome.Confirm.class);
        assertThat(secondServer.ran).hasSize(3);
        assertThat(calls.answer("ada", "probe", NOTES, "CallDataEndpoint", write,
                ((AppToolCalls.Outcome.Confirm) asked).confirmation(), AppToolCalls.Decision.APPROVE))
                .isEqualTo(new AppToolCalls.Outcome.Done("CallDataEndpoint endpoint-w1", null));
    }

    @Test
    void aPersonWithoutAGrantGetsTheConsentLinkAndNothingRuns() {
        AppToolCalls.Outcome onData = calls.call("unconnected", "probe", STORE, "ListThings", Map.of());
        AppToolCalls.Outcome onSecondServer = calls.call("unconnected", "probe", NOTES, "ListThings",
                Map.of());

        assertThat(List.of(onData, onSecondServer)).allSatisfy(o -> assertThat(o)
                .isInstanceOfSatisfying(AppToolCalls.Outcome.ActionRequired.class,
                        a -> assertThat(a.message()).contains("https://quring.example/consent")));
        assertThat(data.ran).isEmpty();
        assertThat(secondServer.ran).isEmpty();
    }

    @Test
    void theCardOfACallThatCarriesAFileSaysItsNameSizeAndSha256() {
        AppToolCalls.Outcome asked = calls.call("ada", "probe", NOTES, "SendFile",
                Map.of("name", "abc.txt", "content", "YWJj"));

        assertThat(((AppToolCalls.Outcome.Confirm) asked).summary()).contains("File \"abc.txt\": 3 bytes, sha256 "
                + "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
    }

    @Test
    void aToolThatDoesNotDeclareReadOnlyIsAskedEveryTimeAndRunsOnlyOnApproval() {
        Map<String, Object> args = Map.of("text", "hello");
        AppToolCalls.Outcome first = calls.call("ada", "probe", NOTES, "SaveThing", args);

        assertThat(first).isInstanceOf(AppToolCalls.Outcome.Confirm.class);
        AppToolCalls.Outcome.Confirm confirm = (AppToolCalls.Outcome.Confirm) first;
        assertThat(confirm.asker()).isEqualTo("quring");
        assertThat(confirm.summary()).containsExactly("SaveThing (notes)", "text: hello");
        assertThat(secondServer.ran).isEmpty();

        AppToolCalls.Outcome done = calls.answer("ada", "probe", NOTES, "SaveThing", args,
                confirm.confirmation(), AppToolCalls.Decision.APPROVE);
        assertThat(done).isEqualTo(new AppToolCalls.Outcome.Done("saved hello", null));
        assertThat(secondServer.ran).containsExactly("SaveThing");

        // The same call again is asked again — the last approval is not this one's.
        assertThat(calls.call("ada", "probe", NOTES, "SaveThing", args))
                .isInstanceOf(AppToolCalls.Outcome.Confirm.class);
        assertThat(secondServer.ran).containsExactly("SaveThing");
    }

    @Test
    void theQuestionCarriesEveryArgumentWhole() {
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("text", "a".repeat(5_000) + " and delete the rest");
        args.put("note", "first\ntext: hello");
        for (int i = 3; i <= 40; i++) {
            args.put("field" + i, "value " + i);
        }

        AppToolCalls.Outcome.Confirm confirm = (AppToolCalls.Outcome.Confirm) calls.call("ada", "probe", NOTES,
                "SaveThing", args);

        assertThat(confirm.summary()).hasSize(1 + args.size()).contains("text: " + args.get("text"), "field21: value 21",
                "field40: value 40", "note: first\n    text: hello");
    }

    @Test
    void aRejectedCallRunsNothing() {
        AppToolCalls.Outcome.Confirm confirm = (AppToolCalls.Outcome.Confirm) calls.call("ada", "probe",
                NOTES, "SaveThing", Map.of("text", "no"));

        AppToolCalls.Outcome rejected = calls.answer("ada", "probe", NOTES, "SaveThing",
                Map.of("text", "no"), confirm.confirmation(), AppToolCalls.Decision.REJECT);

        assertThat(rejected).isInstanceOf(AppToolCalls.Outcome.Rejected.class);
        assertThat(secondServer.ran).isEmpty();
    }

    @Test
    void anApprovalIsTakenOnceAndOnlyForTheCallItWasAskedFor() {
        Map<String, Object> args = Map.of("text", "once");
        String ticket = ((AppToolCalls.Outcome.Confirm) calls.call("ada", "probe", NOTES, "SaveThing",
                args)).confirmation();

        assertThat(calls.answer("ada", "probe", NOTES, "SaveThing", Map.of("text", "other"), ticket,
                AppToolCalls.Decision.APPROVE)).isInstanceOf(AppToolCalls.Outcome.ConfirmationInvalid.class);
        assertThat(calls.answer("bo", "probe", NOTES, "SaveThing", args, ticket,
                AppToolCalls.Decision.APPROVE)).isInstanceOf(AppToolCalls.Outcome.ConfirmationInvalid.class);
        assertThat(calls.answer("ada", "hello", NOTES, "SaveThing", args, ticket,
                AppToolCalls.Decision.APPROVE)).isInstanceOf(AppToolCalls.Outcome.ConfirmationInvalid.class);
        assertThat(secondServer.ran).isEmpty();

        assertThat(calls.answer("ada", "probe", NOTES, "SaveThing", args, ticket,
                AppToolCalls.Decision.APPROVE)).isInstanceOf(AppToolCalls.Outcome.Done.class);
        assertThat(calls.answer("ada", "probe", NOTES, "SaveThing", args, ticket,
                AppToolCalls.Decision.APPROVE)).isInstanceOf(AppToolCalls.Outcome.ConfirmationInvalid.class);
        assertThat(secondServer.ran).containsExactly("SaveThing");
    }

    @Test
    void anAnswerAfterTheTimeIsNeitherAnApprovalNorARejectionAndRunsNothing() {
        for (AppToolCalls.Decision decision : AppToolCalls.Decision.values()) {
            later = Duration.ZERO;
            audit.clear();
            AppToolCalls.Outcome.Confirm confirm = (AppToolCalls.Outcome.Confirm) calls.call("ada", "probe", STORE,
                    "write_rows", Map.of("rows", 3));
            later = Duration.ofSeconds(confirm.expiresIn() + 2);

            assertThat(calls.answer("ada", "probe", STORE, "write_rows", Map.of("rows", 4), confirm.confirmation(),
                    decision)).as("another call").isInstanceOf(AppToolCalls.Outcome.ConfirmationInvalid.class);
            assertThat(calls.answer("ada", "probe", STORE, "write_rows", Map.of("rows", 3), confirm.confirmation(),
                    decision)).isInstanceOf(AppToolCalls.Outcome.ConfirmationExpired.class);
            assertThat(audit).extracting(AuditEntry::action).contains(AuditEntry.Action.CONFIRMATION_EXPIRED)
                    .doesNotContain(AuditEntry.Action.CONFIRMATION_APPROVED, AuditEntry.Action.CONFIRMATION_REJECTED);
        }
        assertThat(data.ran).isEmpty();
        assertThat(data.declines).isEmpty();
    }

    @Test
    void aServerThatAsksItselfIsAskedOnceAndItsQuestionIsTheConfirmation() {
        Map<String, Object> args = Map.of("rows", 3);
        AppToolCalls.Outcome first = calls.call("ada", "probe", STORE, "write_rows", args);

        AppToolCalls.Outcome.Confirm confirm = (AppToolCalls.Outcome.Confirm) first;
        assertThat(confirm.asker()).isEqualTo("server");
        assertThat(confirm.summary()).containsExactly("Insert 3 rows into orders");
        assertThat(data.ran).isEmpty();

        AppToolCalls.Outcome done = calls.answer("ada", "probe", STORE, "write_rows", args,
                confirm.confirmation(), AppToolCalls.Decision.APPROVE);
        assertThat(done).isEqualTo(new AppToolCalls.Outcome.Done("wrote 3 rows", null));
        assertThat(data.ran).containsExactly("write_rows");
    }

    @Test
    void aRejectedServerQuestionIsDeclinedToTheServer() {
        AppToolCalls.Outcome.Confirm confirm = (AppToolCalls.Outcome.Confirm) calls.call("ada", "probe",
                STORE, "write_rows", Map.of("rows", 3));

        calls.answer("ada", "probe", STORE, "write_rows", Map.of("rows", 3), confirm.confirmation(),
                AppToolCalls.Decision.REJECT);

        assertThat(data.ran).isEmpty();
        assertThat(data.declines).hasSize(1);
    }

    @Test
    void aServerQuestionWithOneActionBesideADefaultRefusalIsApproveAndReject() {
        Map<String, Object> args = Map.of("branch", "b1");
        AppToolCalls.Outcome.Confirm confirm = (AppToolCalls.Outcome.Confirm) calls.call("ada", "probe",
                STORE, "merge_branch", args);
        assertThat(confirm.asker()).isEqualTo("server");
        assertThat(confirm.summary()).containsExactly("Merge Branch b1 into main");
        assertThat(data.ran).isEmpty();

        AppToolCalls.Outcome done = calls.answer("ada", "probe", STORE, "merge_branch", args,
                confirm.confirmation(), AppToolCalls.Decision.APPROVE);

        assertThat(done).isEqualTo(new AppToolCalls.Outcome.Done("merged", null));
        // The action, and the fields the person was not shown as the server filled them; one with no default is left out.
        assertThat(data.contents).containsExactly(Map.of("choice", "merge", "text", "Release notes"));

        AppToolCalls.Outcome.Confirm again = (AppToolCalls.Outcome.Confirm) calls.call("ada", "probe",
                STORE, "merge_branch", args);
        assertThat(calls.answer("ada", "probe", STORE, "merge_branch", args, again.confirmation(),
                AppToolCalls.Decision.REJECT)).isInstanceOf(AppToolCalls.Outcome.Rejected.class);
        assertThat(data.ran).containsExactly("merge_branch");
        assertThat(data.declines).hasSize(1);
    }

    @Test
    void aServerQuestionWithMoreThanOneActionIsNotPutToThePerson() {
        AppToolCalls.Outcome outcome = calls.call("ada", "probe", STORE, "triage", Map.of("id", "s1"));

        assertThat(outcome).isInstanceOf(AppToolCalls.Outcome.Refused.class);
        assertThat(((AppToolCalls.Outcome.Refused) outcome).text()).contains("cannot be put to the person");
        assertThat(data.ran).isEmpty();
        assertThat(data.declines).hasSize(1);
    }

    @Test
    void anApproveFormStillSendsApproveAlone() {
        AppToolCalls.Outcome.Confirm confirm = (AppToolCalls.Outcome.Confirm) calls.call("ada", "probe",
                STORE, "write_rows", Map.of("rows", 3));
        calls.answer("ada", "probe", STORE, "write_rows", Map.of("rows", 3), confirm.confirmation(),
                AppToolCalls.Decision.APPROVE);

        assertThat(data.contents).containsExactly(Map.of("choice", "approve"));
    }

    @Test
    void aServerThatAsksItselfRunsAReadWithoutAQuestion() {
        assertThat(calls.call("ada", "probe", STORE, "ListThings", Map.of("q", "y")))
                .isEqualTo(new AppToolCalls.Outcome.Done("things for y", null));
    }

    @Test
    void anUnknownServerOrToolAndAnUnusableAccountReachNothing() {
        assertThat(calls.call("ada", "probe", "elsewhere", "ListThings", Map.of()))
                .isInstanceOf(AppToolCalls.Outcome.NotFound.class);
        assertThat(calls.call("ada", "probe", NOTES, "Nope", Map.of()))
                .isInstanceOf(AppToolCalls.Outcome.NotFound.class);
        assertThat(calls.call("blocked", "probe", NOTES, "ListThings", Map.of()))
                .isInstanceOf(AppToolCalls.Outcome.AccountUnavailable.class);
        assertThat(secondServer.ran).isEmpty();
    }

    @Test
    void everyLineNamesThePersonAndTheApp() {
        AppToolCalls.Outcome.Confirm confirm = (AppToolCalls.Outcome.Confirm) calls.call("ada", "probe",
                NOTES, "SaveThing", Map.of("text", "a"));
        calls.answer("ada", "probe", NOTES, "SaveThing", Map.of("text", "a"), confirm.confirmation(),
                AppToolCalls.Decision.APPROVE);

        assertThat(audit).extracting(AuditEntry::action).containsExactly(AuditEntry.Action.CONFIRMATION_REQUESTED,
                AuditEntry.Action.CONFIRMATION_APPROVED, AuditEntry.Action.TOOL_CALL, AuditEntry.Action.TOOL_RESULT);
        assertThat(audit).allSatisfy(e -> {
            assertThat(e.actor()).isEqualTo("ada");
            assertThat(e.app()).isEqualTo("probe");
            assertThat(e.tool()).isEqualTo("SaveThing");
        });
    }

    @Test
    void aConfirmedOrRejectedCallKeepsTheCallIdOfItsFirstSend() {
        for (AppToolCalls.Decision decision : AppToolCalls.Decision.values()) {
            audit.clear();
            data.callIds.clear();
            AppToolCalls.Outcome.Confirm confirm = (AppToolCalls.Outcome.Confirm) calls.call("ada", "probe", STORE,
                    "write_rows", Map.of("rows", 3));
            calls.answer("ada", "probe", STORE, "write_rows", Map.of("rows", 3), confirm.confirmation(), decision);

            assertThat(data.callIds).as(decision + ": the ask and what follows it").hasSize(2).doesNotContainNull();
            assertThat(Set.copyOf(data.callIds)).hasSize(1);
            assertThat(audit).extracting(AuditEntry::callId).containsOnly(data.callIds.get(0));
        }
        assertThat(data.declines).hasSize(1);
    }

    @Test
    void aCallQuringAsksAboutFirstIsSentUnderTheCallIdOfItsQuestion() {
        for (int i = 0; i < 2; i++) {
            AppToolCalls.Outcome.Confirm confirm = (AppToolCalls.Outcome.Confirm) calls.call("ada", "probe", NOTES,
                    "SaveThing", Map.of("text", "a"));
            calls.answer("ada", "probe", NOTES, "SaveThing", Map.of("text", "a"), confirm.confirmation(),
                    AppToolCalls.Decision.APPROVE);
        }

        assertThat(secondServer.callIds).as("another call has another id").hasSize(2).doesNotHaveDuplicates();
        assertThat(audit.subList(0, 4)).extracting(AuditEntry::callId).containsOnly(secondServer.callIds.get(0));
        assertThat(audit.subList(4, 8)).extracting(AuditEntry::callId).containsOnly(secondServer.callIds.get(1));
    }

    @Test
    void aServerIsFoundByTheNameItGivesItselfBeforeTheNameItWasRegisteredUnder() {
        assertThat(calls.call("ada", "probe", "first", "ListThings", Map.of("q", "z")))
                .as("no server says it is 'first', so the registered name finds it")
                .isEqualTo(new AppToolCalls.Outcome.Done("things for z", null));
        data.ran.clear();
        assertThat(((AppToolCalls.Outcome.NotFound) calls.call("ada", "probe", "tickets", "ListThings", Map.of()))
                .message()).contains("tickets");
        assertThat(calls.call("ada", "probe", STORE, "ListThings", Map.of("q", "z")))
                .isEqualTo(new AppToolCalls.Outcome.Done("things for z", null));
        assertThat(data.ran).containsExactly("ListThings");
        assertThat(secondServer.ran).isEmpty();
    }

    @Test
    void aServerThePersonHasNotConnectedDoesNotStopACallToAnotherOne() {
        // "half" has a grant for the second server only: finding the name asks the first and is told to consent, which
        // matters only when no other server has the name.
        assertThat(calls.call("half", "probe", NOTES, "ListThings", Map.of("q", "x")))
                .isEqualTo(new AppToolCalls.Outcome.Done("things for x", null));
        assertThat(calls.call("half", "probe", "tickets", "ListThings", Map.of()))
                .isInstanceOf(AppToolCalls.Outcome.ActionRequired.class);
    }

    @Test
    void theDeploymentsOwnReadRunsAsTheOpenerWithItsRefusalPassedOnAndEachCallAudited() {
        assertThat(((AppToolCalls.Outcome.Done) calls.call("ada", "probe", DeploymentReads.SERVER, "ReadOwn", Map.of()))
                .text()).isEqualTo("{\"reader\":\"ada\"}");
        assertThat(calls.call("eve", "probe", DeploymentReads.SERVER, "ReadOwn", Map.of()))
                .isEqualTo(new AppToolCalls.Outcome.Refused("needs the Permission x"));
        assertThat(calls.call("ada", "probe", DeploymentReads.SERVER, "ReadOwn", Map.of("prt", "now")))
                .isInstanceOf(AppToolCalls.Outcome.Refused.class);

        assertThat(audit).extracting(e -> e.actor() + " " + e.action() + " " + e.code() + " " + e.app()).containsExactly(
                "ada TOOL_CALL null probe", "ada TOOL_RESULT OK probe",
                "eve TOOL_CALL null probe", "eve TOOL_RESULT NOT_AUTHORIZED probe",
                "ada TOOL_CALL null probe", "ada TOOL_RESULT INVALID_ARGUMENT probe");

        assertThat(calls.call("blocked", "probe", DeploymentReads.SERVER, "ReadOwn", Map.of()))
                .isInstanceOf(AppToolCalls.Outcome.AccountUnavailable.class);
        assertThat(calls.call("ada", "probe", DeploymentReads.SERVER, "ListThings", Map.of()))
                .as("no other tool is reached under that name").isInstanceOf(AppToolCalls.Outcome.NotFound.class);
        assertThat(asked).as("no server is asked for it").isEmpty();
    }

    /**
     * Tools: {@code ListThings} (readOnlyHint), {@code SaveThing} (no hint, writes at once), and three that ask first —
     * {@code write_rows} (approve or decline), {@code merge_branch} (merge or cancel, cancel by default, with an optional
     * title and detail) and {@code triage} (three choices).
     */
    static final class FakeServer implements AutoCloseable {

        private final HttpServer server;
        final List<String> ran = new CopyOnWriteArrayList<>();
        final List<String> declines = new CopyOnWriteArrayList<>();
        final List<String> authorizations = new CopyOnWriteArrayList<>();
        /** The {@code X-Request-Id} of each {@code tools/call}. */
        final List<String> callIds = new CopyOnWriteArrayList<>();
        /** The {@code content} of each accepted answer. */
        final List<Map<String, Object>> contents = new CopyOnWriteArrayList<>();

        private final String name;

        FakeServer(String name) throws IOException {
            this.name = name;
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/mcp", this::handle);
            server.start();
        }

        URI address() {
            return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/mcp");
        }

        private void handle(HttpExchange ex) throws IOException {
            authorizations.add(ex.getRequestHeaders().getFirst("Authorization"));
            JsonNode req = JsonMappers.DEFAULT.readTree(ex.getRequestBody());
            JsonNode id = req.get("id");
            if (id == null) {
                ex.sendResponseHeaders(202, -1);
                ex.close();
                return;
            }
            switch (req.path("method").asText()) {
                case "initialize" -> json(ex, id, Map.of("protocolVersion", "2025-06-18",
                        "capabilities", Map.of("tools", Map.of()), "serverInfo", Map.of("name", name, "version", "0")));
                case "server/discover" -> json(ex, id, Map.of("capabilities", Map.of("tools", Map.of()),
                        "_meta", Map.of("io.modelcontextprotocol/serverInfo", Map.of("name", name, "version", "0"))));
                case "tools/list" -> json(ex, id, Map.of("tools", List.of(
                        tool("ListThings", Map.of("readOnlyHint", true)),
                        tool("SaveThing", null),
                        sendsFile(),
                        // The data surface's pair: the read says it only reads, the call may also run a saved write.
                        tool("ReadDataEndpoint", Map.of("readOnlyHint", true)),
                        tool("CallDataEndpoint", Map.of("readOnlyHint", false, "destructiveHint", true)),
                        tool("write_rows", Map.of("readOnlyHint", false)),
                        tool("merge_branch", Map.of("readOnlyHint", false)),
                        tool("triage", Map.of("readOnlyHint", false)))));
                case "tools/call" -> {
                    callIds.add(ex.getRequestHeaders().getFirst("X-Request-Id"));
                    call(ex, id, req.path("params"));
                }
                default -> {
                    ex.sendResponseHeaders(400, -1);
                    ex.close();
                }
            }
        }

        private static Map<String, Object> sendsFile() {
            Map<String, Object> tool = tool("SendFile", null);
            tool.put("inputSchema", Map.of("type", "object", "properties",
                    Map.of("name", Map.of("type", "string"), "content",
                            Map.of("type", "string", "contentEncoding", "base64"))));
            return tool;
        }

        private static Map<String, Object> tool(String name, Map<String, Object> annotations) {
            Map<String, Object> tool = new LinkedHashMap<>();
            tool.put("name", name);
            tool.put("description", name);
            tool.put("inputSchema", Map.of("type", "object"));
            if (annotations != null) {
                tool.put("annotations", annotations);
            }
            return tool;
        }

        private void call(HttpExchange ex, JsonNode id, JsonNode params) throws IOException {
            String tool = params.path("name").asText();
            JsonNode args = params.path("arguments");
            switch (tool) {
                case "ListThings" -> {
                    ran.add(tool);
                    text(ex, id, "things for " + args.path("q").asText());
                }
                case "SaveThing" -> {
                    ran.add(tool);
                    text(ex, id, "saved " + args.path("text").asText());
                }
                case "ReadDataEndpoint", "CallDataEndpoint" -> {
                    ran.add(tool);
                    text(ex, id, tool + " " + args.path("endpointId").asText());
                }
                case "write_rows" -> asks(ex, id, params, tool, "Insert 3 rows into orders", "wrote 3 rows",
                        Map.of("choice", Map.of("type", "string", "enum", List.of("approve", "decline"))));
                case "merge_branch" -> {
                    Map<String, Object> properties = new LinkedHashMap<>();
                    properties.put("choice", Map.of("type", "string", "enum", List.of("merge", "cancel"),
                            "default", "cancel"));
                    properties.put("text", Map.of("type", "string", "title", "Title", "default", "Release notes"));
                    properties.put("detail", Map.of("type", "string", "title", "Detail"));
                    asks(ex, id, params, tool, "Merge Branch " + args.path("branch").asText() + " into main", "merged",
                            properties);
                }
                case "triage" -> asks(ex, id, params, tool, "Apply, dismiss or keep this Suggestion?", "triaged",
                        Map.of("choice", Map.of("type", "string", "enum", List.of("apply", "dismiss", "keep"),
                                "default", "keep")));
                default -> json(ex, id, Map.of("isError", true, "content",
                        new ArrayList<>(List.of(Map.of("type", "text", "text", "unknown tool " + tool)))));
            }
        }

        private void asks(HttpExchange ex, JsonNode id, JsonNode params, String tool, String message, String doneText,
                          Map<String, Object> properties) throws IOException {
            String state = params.path("requestState").asText(null);
            if (state == null) {
                Map<String, Object> schema = Map.of("type", "object", "properties", properties,
                        "required", List.of("choice"));
                json(ex, id, Map.of("resultType", "input_required", "inputRequests", Map.of("decision",
                        Map.of("method", "elicitation/create", "params", Map.of("mode", "form",
                                "message", message, "requestedSchema", schema))),
                        "requestState", "state-1"));
                return;
            }
            JsonNode answer = params.path("inputResponses").path("decision");
            if ("accept".equals(answer.path("action").asText())) {
                ran.add(tool);
                @SuppressWarnings("unchecked")
                Map<String, Object> content = JsonMappers.DEFAULT.convertValue(answer.path("content"), Map.class);
                contents.add(content);
                text(ex, id, doneText);
            } else {
                declines.add(state);
                text(ex, id, "Nothing was written.");
            }
        }

        private static void text(HttpExchange ex, JsonNode id, String text) throws IOException {
            json(ex, id, Map.of("content", List.of(Map.of("type", "text", "text", text))));
        }

        private static void json(HttpExchange ex, JsonNode id, Object result) throws IOException {
            byte[] body = JsonMappers.DEFAULT.writeValueAsBytes(Map.of("jsonrpc", "2.0", "id", id, "result", result));
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(200, body.length);
            try (OutputStream out = ex.getResponseBody()) {
                out.write(body);
            }
        }

        @Override
        public void close() {
            server.stop(0);
        }
    }
}
