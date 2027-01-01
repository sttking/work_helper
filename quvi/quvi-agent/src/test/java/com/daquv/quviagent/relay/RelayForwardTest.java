package com.daquv.quviagent.relay;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.transaction.PlatformTransactionManager;

import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.coordination.AgentInstance;
import com.daquv.quviagent.coordination.InstanceRole;
import com.daquv.quviagent.coordination.PeerForward;
import com.daquv.quviagent.mcp.McpAnswer;
import com.daquv.quviagent.mcp.McpCallResult;
import com.daquv.quviagent.mcp.McpClient;
import com.daquv.quviagent.mcp.McpToolSpec;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpServer;

/**
 * boundary — a relay call that lands on an instance that did not issue its turn token is answered by the one that did, with
 * the orchestrator's own token, once. When that instance cannot be reached nothing is called and the answer stays 503.
 *
 * Rule: AGH-A6, AGH-C10f
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "quvi.agent.instance-id=relay-new", "quvi.agent.instance-address=http://127.0.0.1:1",
        "quvi.agent.instance-key=relay-key"})
class RelayForwardTest {

    private static final AgentInstance OLD = new AgentInstance("relay-old", "boot-old", true);

    @LocalServerPort
    private int port;
    @Autowired
    private QuringWorkflowTokenRepository tokens;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private Relay here;
    @Autowired
    private InstanceRole role;
    @Autowired
    private AgentInstance self;
    @Autowired
    private JdbcTemplate jdbc;

    private final List<String> forwardedBy = new CopyOnWriteArrayList<>();
    private final List<Object> asked = new CopyOnWriteArrayList<>();
    private volatile int dropAfterReading;
    private HttpServer old;
    private Relay there;

    private static final class Turn implements GateWorkflow {
        @Override
        public String workflowId() {
            return "relay-turn";
        }

        @Override
        public boolean isCancelled() {
            return false;
        }

        @Override
        public void emit(OrchestratorEvent event) {
        }

        @Override
        public String modelNote(String toolCallId) {
            return null;
        }
    }

    private final McpClient upstream = new McpClient() {
        @Override
        public List<McpToolSpec> listTools() {
            return List.of(new McpToolSpec("lookup", "look up", Map.of("type", "object")));
        }

        @Override
        public McpCallResult call(String tool, Map<String, Object> arguments, McpAnswer answer) {
            asked.add(arguments.get("q"));
            return new McpCallResult.Done("answer for " + arguments.get("q"));
        }
    };

    @BeforeEach
    void theInstanceThatRunsTheTurn() throws IOException {
        there = new Relay(RelaySettings.DEFAULT, Clock.systemUTC(), AuditLog.none(),
                new DbWorkflowTokenStore(tokens, transactionManager, OLD));
        RelayFace face = new RelayFace(there);
        old = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        old.setExecutor(Executors.newCachedThreadPool());
        old.createContext(RelayFace.PATH, exchange -> {
            forwardedBy.add(String.valueOf(exchange.getRequestHeaders().getFirst(PeerForward.HEADER)));
            byte[] body = exchange.getRequestBody().readAllBytes();
            if (dropAfterReading > 0) {
                exchange.close();
                return;
            }
            RelayFace.Reply reply = face.handle(exchange.getRequestHeaders().getFirst("Authorization"),
                    JsonMappers.DEFAULT.readTree(body));
            byte[] answer = reply.body() == null ? new byte[0] : reply.body().toString().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(reply.status(), answer.length == 0 ? -1 : answer.length);
            exchange.getResponseBody().write(answer);
            exchange.close();
        });
        old.start();
        live(old.getAddress().getPort());
    }

    @AfterEach
    void stop() {
        old.stop(0);
        jdbc.update("DELETE FROM quring_instance WHERE instance_id = 'relay-old'");
        jdbc.update("DELETE FROM quring_workflow_token");
    }

    private void live(int at) {
        jdbc.update("DELETE FROM quring_instance WHERE instance_id = 'relay-old'");
        jdbc.update("INSERT INTO quring_instance (instance_id, boot_id, started_at, seen_at, address) VALUES (?, ?, "
                + "CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, ?)", OLD.instanceId(), OLD.bootId(), "http://127.0.0.1:" + at);
    }

    private String token() {
        return there.openWorkflow("ada", "relay-c", new Turn(), there.gate("ada", "relay-c", upstream)).token();
    }

    private static String lookup(String q) {
        return JsonMappers.DEFAULT.valueToTree(Map.of("jsonrpc", "2.0", "id", 7, "method", "tools/call", "params",
                Map.of("name", "lookup", "arguments", Map.of("q", q)))).toString();
    }

    private HttpResponse<String> call(String token, String body, String... headers) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + RelayFace.PATH))
                .header("Authorization", "Bearer " + token).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        for (int i = 0; i < headers.length; i += 2) {
            request.header(headers[i], headers[i + 1]);
        }
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void theInstanceThatIssuedTheTokenAnswersTheCall() throws Exception {
        String big = "가".repeat(400_000);

        HttpResponse<String> answered = call(token(), lookup(big));

        assertThat(answered.statusCode()).isEqualTo(200);
        JsonNode body = JsonMappers.DEFAULT.readTree(answered.body());
        assertThat(body.path("id").asInt()).isEqualTo(7);
        assertThat(body.path("result").path("content").get(0).path("text").asText()).startsWith("answer for 가");
        assertThat(asked).as("the argument arrives whole, once").containsExactly(big);
        assertThat(forwardedBy).containsExactly(self.instanceId());
    }

    @Test
    void aTokenTakenOverIsAnsweredHereThroughAGateOfItsOwn_andTheOneThatLeftHandsCallsOn() throws Exception {
        String token = token();
        there.leaveWorkflow("relay-turn");
        assertThat(call(token, lookup("between")).statusCode()).as("left and not taken yet").isEqualTo(503);
        forwardedBy.clear();

        McpClient own = new McpClient() {
            @Override
            public List<McpToolSpec> listTools() {
                return upstream.listTools();
            }

            @Override
            public McpCallResult call(String tool, Map<String, Object> arguments, McpAnswer answer) {
                return new McpCallResult.Done("answered by the new process");
            }
        };
        assertThat(here.takeOverWorkflows("relay-c", OLD, name -> new WorkflowBinding("ada", "relay-c", name,
                here.gate("ada", "relay-c", own), new Turn()))).containsExactly("relay-turn");

        HttpResponse<String> answered = call(token, lookup("a"));
        assertThat(answered.statusCode()).isEqualTo(200);
        assertThat(answered.body()).contains("answered by the new process");
        assertThat(forwardedBy).isEmpty();
        assertThat(asked).as("the gate of the process before").isEmpty();
        assertThat(there.holder(token)).as("where the other one sends a call that still reaches it")
                .contains(new AgentInstance(self.instanceId(), self.bootId()));
        here.closeWorkflow("relay-turn");
    }

    @Test
    void aNotificationKeepsItsEmptyAnswerAndAnUnknownTokenNeverLeavesThisInstance() throws Exception {
        assertThat(call(token(), "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}").statusCode()).isEqualTo(202);
        forwardedBy.clear();

        assertThat(call("qrt1.nobody", lookup("a")).statusCode()).isEqualTo(401);

        assertThat(forwardedBy).isEmpty();
    }

    @Test
    void aForwardedCallIsNotForwardedAgain() throws Exception {
        HttpResponse<String> answered = call(token(), lookup("a"), PeerForward.HEADER, "relay-other");

        assertThat(answered.statusCode()).isEqualTo(503);
        assertThat(forwardedBy).isEmpty();
    }

    @Test
    void anInstanceThatIsGoneLeavesTheCallUndoneAndTheTokenKnown() throws Exception {
        String token = token();
        old.stop(0);

        HttpResponse<String> unreached = call(token, lookup("a"));
        assertThat(unreached.statusCode()).as("its row is not stale yet").isEqualTo(503);
        assertThat(unreached.body()).contains("workflow_on_another_instance");

        jdbc.update("DELETE FROM quring_instance WHERE instance_id = 'relay-old'");
        assertThat(call(token, lookup("a")).statusCode()).isEqualTo(503);
        assertThat(asked).isEmpty();
    }

    @Test
    void anInstanceLostAfterItTookTheCallIsNotAnsweredAsOneToSendAgain() throws Exception {
        dropAfterReading = 1;

        HttpResponse<String> lost = call(token(), lookup("a"));

        assertThat(lost.statusCode()).isEqualTo(502);
        assertThat(forwardedBy).as("sent once").hasSize(1);
    }

    @Test
    void withARelayPortTheOwnersRelayPortIsMetNotItsApiPort() throws Exception {
        String token = token();
        int relayPort = old.getAddress().getPort();
        live(1);
        MockHttpServletRequest request = new MockHttpServletRequest("POST", RelayFace.PATH);
        request.addHeader("Authorization", "Bearer " + token);
        request.setContentType("application/json");
        request.setContent(lookup("b").getBytes(StandardCharsets.UTF_8));
        MockHttpServletResponse response = new MockHttpServletResponse();

        new RelayForwardFilter(here, role, new PeerForward(self, Duration.ofSeconds(10)), relayPort)
                .doFilter(request, response, new MockFilterChain());

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(asked).containsExactly("b");
    }
}
