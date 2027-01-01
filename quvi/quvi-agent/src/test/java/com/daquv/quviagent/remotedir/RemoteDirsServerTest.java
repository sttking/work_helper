package com.daquv.quviagent.remotedir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.allowance.Allowances;
import com.daquv.quviagent.atrest.DeploymentSecrets;
import com.daquv.quviagent.atrest.SignedPayloads;
import com.daquv.quviagent.commandrule.AlwaysAskPatterns;
import com.daquv.quviagent.commandrule.CommandRulesService;
import com.daquv.quviagent.issuer.IssuerSettings;
import com.daquv.quviagent.mcp.HttpMcpClient;
import com.daquv.quviagent.mcp.McpServer;
import com.daquv.quviagent.mcpregistry.McpServers;
import com.daquv.quviagent.nativeapp.NativeLinks;
import com.daquv.quviagent.pccall.PcCallTokens;
import com.daquv.quviagent.pccall.PcCalls;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.CardSecrets;
import com.daquv.quviagent.relay.Decision;
import com.daquv.quviagent.relay.DecisionResult;
import com.daquv.quviagent.relay.GateWorkflow;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.RelaySettings;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.relay.ToolRules;
import com.daquv.quviagent.store.SessionOwners;
import com.daquv.quviagent.store.SessionStore;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * invariant — the agent attaches a remote server only by asking the conversation's maker: its call to the remote servers MCP
 * Server raises a card in the conversation whose form lists the servers the maker may use, and nothing is attached until the
 * maker confirms with the server and directory they picked. A decline is told to the agent in words and attaches nothing; a turn
 * of anyone but the maker is refused in words and raises no card. The result names the alias, host, directory and kind, and that
 * alias is what the next `ssh` of the same conversation finds. A place the maker attached in the app's picker or the chat's window while
 * the card waited is what their confirm tells the agent, not a refusal. Detaching is the same: a card, then the alias is gone.
 * A turn value made for another server is not taken, whatever host the request names.
 *
 * Rule: RD-I8, RD-C9, QAP-I7
 */
class RemoteDirsServerTest {

    private static final String SESSION = "s1";
    private static final String MAKER = "maker";
    private static final SessionRemoteDirs.Candidate BOX = new SessionRemoteDirs.Candidate("box-1", "fleet", 2, "vpn", true, null,
            MAKER, null);
    private static final SessionRemoteDirs.Candidate ACME = new SessionRemoteDirs.Candidate("acme", "customer", null, "customer_vpn",
            true, null, null, "/srv/acme");
    private static final SessionRemoteDirs.Candidate OFF = new SessionRemoteDirs.Candidate("off", "customer", null, "customer_vpn",
            false, "이 서버의 '대화 에이전트 허용'이 꺼져 있어요.", null, "/srv/off");

    private HttpServer http;
    private RemoteDirsMcpController controller;
    private final List<QuringSessionRemoteDir> held = new CopyOnWriteArrayList<>();
    private final QuringSessionRemoteDirRepository rows = mock(QuringSessionRemoteDirRepository.class);
    private final NativeLinks links = mock(NativeLinks.class);
    private final SessionStore sessions = mock(SessionStore.class);
    private final McpServers servers = mock(McpServers.class);
    private final SessionOwners owners = mock(SessionOwners.class);
    private final List<AuditEntry> audit = new CopyOnWriteArrayList<>();
    private final List<OrchestratorEvent> events = new CopyOnWriteArrayList<>();
    private SessionRemoteDirs dirs;
    private Relay relay;
    private PcCallTokens turns;

    @BeforeEach
    void setUp() throws IOException {
        inMemoryRows();
        RemoteDirSettings settings = new RemoteDirSettings("", "", "", List.of());
        dirs = spy(new SessionRemoteDirs(rows, mock(ReachFileReader.class), new CustomerDomainStore(settings),
                mock(CustomerDomainAccess.class), mock(BoxSwitches.class), links));
        doReturn(List.of(ACME, BOX, OFF)).when(dirs).candidates(MAKER);
        doReturn(List.of()).when(dirs).recent(anyString(), any());

        http = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        DeploymentSecrets secrets = mock(DeploymentSecrets.class);
        when(secrets.derive(anyString(), anyString())).thenReturn(new byte[32]);
        SignedPayloads signed = new SignedPayloads(secrets, Clock.systemUTC());
        turns = new PcCallTokens(signed, servers, owners);
        @SuppressWarnings("unchecked")
        ObjectProvider<IssuerSettings> issuer = mock(ObjectProvider.class);
        controller = new RemoteDirsMcpController(new RemoteDirsMcp(dirs, sessions, signed), turns, issuer, person -> "ko",
                address().toString());

        http.createContext(RemoteDirsMcpController.PATH, this::serve);
        http.start();
        when(servers.attachable()).thenReturn(List.of(new McpServer("remote", address(), false, true)));
        when(servers.scopesHeld(MAKER, "remote")).thenReturn(Set.of(PcCallTokens.SCOPE));
        when(servers.scopesHeld("guest", "remote")).thenReturn(Set.of(PcCallTokens.SCOPE));
        when(owners.of(SESSION)).thenReturn(Optional.of(new SessionOwners.Standing(MAKER, MAKER, SessionOwners.State.ACTIVE)));

        relay = new Relay(new RelaySettings(100_000, Duration.ofMinutes(30), Duration.ofHours(1), Duration.ofMillis(20)),
                Clock.systemUTC(), audit::add);
        relay.turnTokens(turns);
    }

    @AfterEach
    void stop() {
        http.stop(0);
    }

    private URI address() {
        return URI.create("http://127.0.0.1:" + http.getAddress().getPort() + RemoteDirsMcpController.PATH);
    }

    // The door as the deployment runs it, reached over HTTP at the address it is registered at.
    private void serve(HttpExchange ex) throws IOException {
        JsonNode body = JsonMappers.DEFAULT.readTree(ex.getRequestBody());
        ResponseEntity<JsonNode> answer = controller.post(ex.getRequestHeaders().getFirst("X-Quring-Turn"), body);
        byte[] out = answer.getBody() == null ? new byte[0] : JsonMappers.DEFAULT.writeValueAsBytes(answer.getBody());
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.sendResponseHeaders(answer.getStatusCode().value(), out.length == 0 ? -1 : out.length);
        try (OutputStream o = ex.getResponseBody()) {
            o.write(out);
        }
    }

    private void inMemoryRows() {
        when(rows.findBySessionIdOrderByAttachedAtAscAliasAsc(anyString())).thenAnswer(i -> held.stream()
                .filter(r -> r.getSessionId().equals(i.getArgument(0))).toList());
        when(rows.save(any())).thenAnswer(i -> {
            held.add(i.getArgument(0));
            return i.getArgument(0);
        });
        when(rows.findById(any())).thenAnswer(i -> held.stream().filter(r -> key(r).equals(i.getArgument(0))).findFirst());
        when(rows.existsById(any())).thenAnswer(i -> held.stream().anyMatch(r -> key(r).equals(i.getArgument(0))));
        doAnswer(i -> held.removeIf(r -> key(r).equals(i.getArgument(0)))).when(rows).deleteById(any());
    }

    private static QuringSessionRemoteDir.Key key(QuringSessionRemoteDir r) {
        return new QuringSessionRemoteDir.Key(r.getSessionId(), r.getAlias());
    }

    private ToolGate gateOf(String person) {
        return relay.gate(person, SESSION, HttpMcpClient.stateless(address(), () -> "tok"), ToolRules.NONE, null);
    }

    private final GateWorkflow workflow = new GateWorkflow() {
        @Override
        public String workflowId() {
            return "wf-1";
        }

        @Override
        public boolean isCancelled() {
            return false;
        }

        @Override
        public void emit(OrchestratorEvent event) {
            events.add(event);
        }

        @Override
        public String modelNote(String toolCallId) {
            return null;
        }
    };

    private CompletableFuture<String> callAsync(String person, Map<String, Object> args) {
        ToolGate gate = gateOf(person);
        return CompletableFuture.supplyAsync(() -> gate.call(workflow, "call-1", RemoteDirsMcp.EDIT, args));
    }

    private Entry.Confirmation card() throws InterruptedException {
        for (int i = 0; i < 500; i++) {
            for (OrchestratorEvent e : events) {
                if (e instanceof OrchestratorEvent.EntryStarted s && s.entry() instanceof Entry.Confirmation c) {
                    return c;
                }
            }
            Thread.sleep(10);
        }
        throw new AssertionError("no card was raised");
    }

    @Test
    void theToolRaisesACardAndAttachesOnlyOnTheMakersConfirmAndTheAliasWorksForTheNextSsh() throws Exception {
        CompletableFuture<String> result = callAsync(MAKER, Map.of("op", "attach", "host", "box-1", "dir", "~/app"));

        Entry.Confirmation card = card();
        assertThat(card.tool()).isEqualTo(RemoteDirsMcp.EDIT);
        @SuppressWarnings("unchecked")
        Map<String, Object> fields = (Map<String, Object>) card.form().get("properties");
        assertThat(fields).containsOnlyKeys("host", "dir", "alias");
        assertThat(JsonMappers.DEFAULT.valueToTree(fields.get("host")).path("oneOf").findValuesAsText("const"))
                .as("only the servers the maker may use now").containsExactly("acme", "box-1");
        assertThat(JsonMappers.DEFAULT.valueToTree(fields.get("dir")).path("default").asText()).isEqualTo("~/app");
        assertThat(held).as("nothing is attached before the maker confirms").isEmpty();

        assertThat(relay.decide(card.id(), Decision.APPROVE, MAKER, CardSecrets.NONE, Map.of()))
                .as("a confirm without the form's fields is not taken").isEqualTo(DecisionResult.FORM_INVALID);
        assertThat(relay.decide(card.id(), Decision.APPROVE, "guest", CardSecrets.NONE,
                Map.of("host", "acme", "dir", "/srv/acme", "alias", "acme")).accepted()).as("only the maker confirms").isFalse();
        assertThat(relay.decide(card.id(), Decision.APPROVE, MAKER, CardSecrets.NONE,
                Map.of("host", "box-1", "dir", "~/work", "alias", "work"))).isEqualTo(DecisionResult.ACCEPTED);

        String told = result.get(10, TimeUnit.SECONDS);
        assertThat(told).contains("`work` = box-1:~/work (internal box)").contains("ssh work");
        assertThat(held).extracting(QuringSessionRemoteDir::getAlias, QuringSessionRemoteDir::getHost, QuringSessionRemoteDir::getDir)
                .containsExactly(tuple("work", "box-1", "~/work"));
        verify(sessions).markListChanged(SESSION);
        assertThat(audit).extracting(AuditEntry::action).contains(AuditEntry.Action.CONFIRMATION_REQUESTED,
                AuditEntry.Action.CONFIRMATION_APPROVED);

        // What the sandbox's commands read for the conversation now holds the alias, and the next ssh on it is made.
        SandboxRemoteDirs sandbox = new SandboxRemoteDirs(rows, dirs);
        assertThat(sandbox.list(SESSION).toString()).contains("\"alias\":\"work\"").contains("\"host\":\"box-1\"");
        PcCalls calls = mock(PcCalls.class);
        when(calls.create(any(), any())).thenReturn("0123abcd");
        when(links.isReachable(MAKER)).thenReturn(true);
        RemoteDirSettings settings = new RemoteDirSettings("", "", "", List.of());
        RemoteCalls remote = new RemoteCalls(mock(RemoteCallToken.class), owners, rows, dirs, new CustomerDomainStore(settings),
                links, new CommandRulesService(settings), mock(AlwaysAskPatterns.class), mock(Allowances.class), calls);
        ObjectNode exec = JsonMappers.DEFAULT.createObjectNode().put("alias", "work").put("command", "ls");
        assertThat(remote.make(new RemoteCalls.Caller(SESSION, MAKER, MAKER), RemoteCalls.Op.EXEC, exec).status()).isEqualTo(200);
    }

    @Test
    void aPlaceTheMakerAttachedInTheAppWhileTheCardWaitedIsWhatTheConfirmTellsTheAgent() throws Exception {
        CompletableFuture<String> result = callAsync(MAKER, Map.of("op", "attach", "host", "box-1"));
        Entry.Confirmation card = card();
        assertThat(JsonMappers.DEFAULT.valueToTree(card.form()).at("/properties/dir/x-quring-picker").asText())
                .as("the card is told which picker of the app fills it").isEqualTo("remote-server");

        assertThat(dirs.add(SESSION, MAKER, "box", "box-1", "/home/maker/work").ok()).isTrue();
        assertThat(relay.decide(card.id(), Decision.APPROVE, MAKER, CardSecrets.NONE,
                Map.of("host", "box-1", "dir", "/home/maker/work/", "alias", "box-1"))).isEqualTo(DecisionResult.ACCEPTED);

        assertThat(result.get(10, TimeUnit.SECONDS)).contains("`box` = box-1:/home/maker/work").contains("ssh box");
        assertThat(held).as("attached once").hasSize(1);
    }

    @Test
    void aDeclineIsToldInWordsAndAttachesNothing() throws Exception {
        CompletableFuture<String> result = callAsync(MAKER, Map.of("op", "attach"));

        assertThat(relay.decide(card().id(), Decision.REJECT, MAKER)).isEqualTo(DecisionResult.ACCEPTED);

        assertThat(result.get(10, TimeUnit.SECONDS)).contains("CONFIRMATION_REJECTED").contains("The maker declined")
                .contains("no remote server was attached");
        assertThat(held).isEmpty();
        verify(sessions, never()).markListChanged(anyString());
    }

    @Test
    void anotherParticipantsTurnIsRefusedInWordsAndRaisesNoCard() throws Exception {
        String told = callAsync("guest", Map.of("op", "attach", "host", "acme")).get(10, TimeUnit.SECONDS);

        assertThat(told).contains("remote servers are its maker's").contains("Nothing was read or changed");
        assertThat(events).noneMatch(e -> e instanceof OrchestratorEvent.EntryStarted s && s.entry() instanceof Entry.Confirmation);
        assertThat(held).isEmpty();
        verify(dirs, never()).state(anyString(), anyString());
    }

    @Test
    void detachingIsACardTooAndTheAliasIsGoneOnConfirm() throws Exception {
        held.add(new QuringSessionRemoteDir(SESSION, "box", "box-1", "~/app", LocalDateTime.now()));
        CompletableFuture<String> result = callAsync(MAKER, Map.of("op", "detach", "alias", "box"));

        Entry.Confirmation card = card();
        assertThat(card.form()).as("a detach is approve or reject alone").isNull();
        assertThat(String.join("\n", card.summary())).contains("box (box-1:~/app)");
        assertThat(held).hasSize(1);
        assertThat(relay.decide(card.id(), Decision.APPROVE, MAKER)).isEqualTo(DecisionResult.ACCEPTED);

        assertThat(result.get(10, TimeUnit.SECONDS)).contains("detached remote server `box`");
        assertThat(held).isEmpty();
    }

    @Test
    void theReadListsWhatIsAttachedAndTheServersTheMakerMayAttach() {
        held.add(new QuringSessionRemoteDir(SESSION, "box", "box-1", "~/app", LocalDateTime.now()));

        String read = gateOf(MAKER).call(workflow, "call-2", RemoteDirsMcp.READ, Map.of());

        JsonNode state = readJson(read);
        assertThat(state.path("attached").findValuesAsText("alias")).containsExactly("box");
        assertThat(state.path("attached").get(0).path("kind").asText()).isEqualTo("internal box");
        assertThat(state.path("candidates").findValuesAsText("host")).containsExactly("acme", "box-1", "off");
        assertThat(state.path("candidates").get(2).path("usable").asBoolean()).isFalse();
        assertThat(new ArrayList<>(events)).isEmpty();
    }

    @Test
    void aTurnValueGivenToAnotherServerIsNotTakenHereEvenWhenTheRequestNamesThatServersHost() throws Exception {
        McpServer other = new McpServer("other", URI.create("http://other.example" + RemoteDirsMcpController.PATH), false, true);
        when(servers.attachable()).thenReturn(List.of(new McpServer("remote", address(), false, true), other));
        when(servers.scopesHeld(MAKER, "other")).thenReturn(Set.of(PcCallTokens.SCOPE));
        String theirs = turns.mint(MAKER, SESSION, other.audience(), Duration.ZERO);
        assertThat(theirs).isNotNull();
        ObjectNode call = JsonMappers.DEFAULT.createObjectNode().put("jsonrpc", "2.0").put("id", 1).put("method", "tools/call");
        call.putObject("params").put("name", RemoteDirsMcp.READ).putObject("arguments");
        MockMvc door = MockMvcBuilders.standaloneSetup(controller).build();

        JsonNode answer = readJson(door.perform(post("http://other.example" + RemoteDirsMcpController.PATH)
                .contentType(MediaType.APPLICATION_JSON).header("X-Quring-Turn", theirs).content(call.toString()))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));

        assertThat(answer.path("result").path("isError").asBoolean()).isTrue();
        assertThat(answer.path("result").path("content").get(0).path("text").asText()).contains("its maker's");
        String ours = turns.mint(MAKER, SESSION, address().toString(), Duration.ZERO);
        assertThat(controller.post(ours, call).getBody().path("result").path("isError").asBoolean()).isFalse();
    }

    private static JsonNode readJson(String text) {
        try {
            return JsonMappers.DEFAULT.readTree(text);
        } catch (IOException e) {
            throw new AssertionError(text, e);
        }
    }
}
