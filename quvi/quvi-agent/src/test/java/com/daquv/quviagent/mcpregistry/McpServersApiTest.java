package com.daquv.quviagent.mcpregistry;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.net.URI;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.daquv.quviagent.apps.AppPermissions;
import com.daquv.quviagent.contract.McpServersApi;
import com.daquv.quviagent.identity.IdentityVerifier;
import com.daquv.quviagent.identity.TestPeople;
import com.daquv.quviagent.mcp.McpServer;
import com.daquv.quviagent.mcp.oauth.McpOAuthService;
import com.daquv.quviagent.mcp.PcRoute;
import com.daquv.quviagent.mcp.PcRouteUnavailable;
import com.daquv.quviagent.permission.PermissionCatalog;
import com.daquv.quviagent.permission.TestPermissions;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * invariant — an MCP Server is registered on quring by a holder of its Permission and at any address but a loopback,
 * a link-local; the name and the address are one per deployment; only a holder reads the list or removes one; each
 * registration and removal leaves an Audit Log line without the address, and a removed name is no longer attached to a
 * conversation or an app's call. A server is registered only when its own protected resource metadata names its
 * address; one that names quring as its authorization server is called with a token quring mints, and the
 * scopes it declares, as the server wrote them, become Permissions of its name that no built-in role holds, of which a person carries to it
 * only those they hold at that moment. Any other server is called with the grant its people give at its own authorization
 * server, and says itself whether it asks before it writes. Before registering, a holder reads an address and is told,
 * step by step, how far it got and what to do; a registration's answer about asking before writes is changed without
 * registering again. An address quring cannot reach is read again through the PC of the conversation that asks, and is then
 * registered as reached only that way. An address may list several servers: each is checked, the first names the registration.
 *
 * Rule: PID-I18, PID-I36, ET-I6
 */
@SpringBootTest
@AutoConfigureMockMvc
class McpServersApiTest {

    /** The server's own answer to a metadata read — by default the server names its address and quring. */
    static class Servers implements ProtectedResources {
        volatile Function<URI, Metadata> answer;
        volatile Unreadable unreadable;
        volatile Function<String, AuthorizationServer> authorization;
        volatile Optional<ServerInfo> info;
        final List<URI> reads = new CopyOnWriteArrayList<>();

        void reset() {
            answer = address -> new Metadata(address.toString(), List.of(QURING), List.of());
            unreadable = new Unreadable(Stage.HTTP, "HTTP 404");
            authorization = issuer -> new AuthorizationServer(true, true, true);
            info = Optional.empty();
            reads.clear();
        }

        @Override
        public Metadata read(URI address) throws Unreadable {
            reads.add(address);
            Metadata metadata = answer.apply(address);
            if (metadata == null) {
                throw unreadable;
            }
            return metadata;
        }

        @Override
        public AuthorizationServer authorizationServer(String issuer) throws Unreadable {
            AuthorizationServer read = authorization.apply(issuer);
            if (read == null) {
                throw new Unreadable(Stage.HTTP, "HTTP 404");
            }
            return read;
        }

        @Override
        public Optional<ServerInfo> serverInfo(URI address) {
            return info;
        }
    }

    @TestConfiguration
    static class Identity {
        @Bean
        @Primary
        IdentityVerifier testIdentityVerifier() {
            return TestPeople.verifier();
        }

        @Bean
        @Primary
        Servers outsideServers() {
            return new Servers();
        }
    }

    // src/test/resources/application.properties 의 quvi.agent.issuer.url
    private static final String QURING = "https://quring.example";

    private static final String SAM = "Bearer t|sam";
    private static final String BO = "Bearer t|bo";
    private static final String SERVERS = "/api/admin/mcp-servers";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private ObjectMapper json;
    @Autowired
    private McpServers servers;
    @Autowired
    private McpOAuthService grants;
    @Autowired
    private Servers outside;
    @Autowired
    private PermissionCatalog catalog;

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM quring_mcp_server");
        jdbc.update("DELETE FROM quring_mcp_server_scope");
        outside.reset();
        jdbc.update("DELETE FROM quring_audit_log");
        TestPermissions.clear(jdbc);
        TestPermissions.role(jdbc, "sam", "SYSTEM_ADMIN");
        TestPermissions.grantAll(jdbc, "sam");
        TestPermissions.account(jdbc, "bo");
    }

    @Test
    void aHolderRegistersReadsAndRemovesAndEachChangeIsRecorded() throws Exception {
        MockHttpServletResponse registered = send(SERVERS, SAM, Map.of("name", "erp",
                "address", " https://mcp.example.com/erp "));
        assertThat(registered.getStatus()).as(registered.getContentAsString()).isEqualTo(200);
        JsonNode server = body(registered);
        assertShape(McpServersApi.McpServer.class, server);
        assertThat(server.path("address").asText()).isEqualTo("https://mcp.example.com/erp");
        assertThat(server.path("registeredBy").asText()).isEqualTo("sam");
        assertThat(registered("erp")).contains(URI.create("https://mcp.example.com/erp"));

        JsonNode list = body(mvc.perform(get(SERVERS).header(HttpHeaders.AUTHORIZATION, SAM)).andReturn().getResponse());
        assertShape(McpServersApi.McpServerList.class, list);
        assertThat(list.path("items")).extracting(JsonNode::toString)
                .containsExactly(server.toString());

        assertThat(send(SERVERS + "/erp/delete", SAM, Map.of()).getStatus()).isEqualTo(204);
        assertThat(registered("erp")).isEmpty();
        assertThat(error(send(SERVERS + "/erp/delete", SAM, Map.of()), 404)).isEqualTo("mcpServer.notFound");

        assertThat(jdbc.queryForList("SELECT target, reason FROM quring_audit_log WHERE verb = 'MCP_SERVER_CHANGED'"
                + " AND actor = 'sam'")).extracting(r -> r.get("TARGET") + " " + r.get("REASON"))
                .containsExactlyInAnyOrder("mcp-server:erp register", "mcp-server:erp remove");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_audit_log WHERE target LIKE '%example%'",
                Integer.class)).isZero();
    }

    @Test
    void removingAServerDeletesItsToolScreensAndTheListSaysHowManyItHas() throws Exception {
        for (String name : List.of("erp", "mes")) {
            send(SERVERS, SAM, Map.of("name", name, "address", "https://" + name + ".example.com/mcp"));
            jdbc.update("INSERT INTO quring_tool_screen (screen_id, server_nm, tool_nm, version_no, drawn_version_no)"
                    + " VALUES (?, ?, 'ListOrders', 1, 1)", "s-" + name, name);
            jdbc.update("INSERT INTO quring_tool_screen_version (screen_id, version_no, change_kind, changed_by, changed_at)"
                    + " VALUES (?, 1, 'set', 'sam', CURRENT_TIMESTAMP)", "s-" + name);
            jdbc.update("INSERT INTO quring_text_store (entity_type, entity_id, field_name, seq, content)"
                    + " VALUES ('tool_screen', ?, 'html', 0, '<p>x</p>')", "s-" + name + ":1");
        }
        try {
            assertThat(servers.list("sam")).extracting(McpServersApi.McpServer::toolScreens).containsExactly(1, 1);

            assertThat(send(SERVERS + "/erp/delete", SAM, Map.of()).getStatus()).isEqualTo(204);

            assertThat(jdbc.queryForList("SELECT server_nm FROM quring_tool_screen", String.class)).containsExactly("mes");
            assertThat(jdbc.queryForList("SELECT screen_id FROM quring_tool_screen_version", String.class))
                    .containsExactly("s-mes");
            assertThat(jdbc.queryForList("SELECT entity_id FROM quring_text_store WHERE entity_type = 'tool_screen'",
                    String.class)).containsExactly("s-mes:1");
        } finally {
            servers.remove("sam", "mes");
        }
    }

    @Test
    void reachSaysPerRegisteredServerHowFarItsMetadataReads() throws Exception {
        send(SERVERS, SAM, Map.of("name", "erp", "address", "https://mcp.example.com/erp"));
        send(SERVERS, SAM, Map.of("name", "mes", "address", "https://mes.example/mcp"));
        outside.answer = address -> address.getHost().equals("mes.example") ? null
                : new ProtectedResources.Metadata(address.toString(), List.of(QURING), List.of());
        outside.unreadable = new ProtectedResources.Unreadable(ProtectedResources.Stage.UNREACHED, "no route");

        assertThat(servers.reach()).containsExactly(new McpServers.Reach("erp", "ok"),
                new McpServers.Reach("mes", "unreached"));
    }

    @Test
    void aServerOnlyAConversationsPcReachesIsRegisteredAsThatAndOneQuringReachesIsNot() throws Exception {
        PcRoute route = mock(PcRoute.class);
        String address = "https://erp.corp.example/mcp";
        outside.unreadable = new ProtectedResources.Unreadable(ProtectedResources.Stage.UNREACHED, "no route");
        outside.answer = a -> PcRoute.current() == route ? new ProtectedResources.Metadata(a.toString(), List.of(), List.of()) : null;

        assertThat(error(send(SERVERS, SAM, Map.of("name", "erp", "address", address)), 400))
                .as("the settings screen has no conversation").isEqualTo("mcpServer.unreached");
        assertThat(servers.probe("sam", address).registrable()).isFalse();

        McpServersApi.McpServerProbe probe = servers.probeFrom(route, "sam", address);
        assertThat(probe.registrable()).isTrue();
        assertThat(probe.reachedViaPc()).isTrue();
        assertThat(servers.registerFrom(route, "sam", "erp", address, false).reachedViaPc()).isTrue();
        assertThat(servers.attachable()).singleElement().matches(McpServer::viaPc);
        assertThat(servers.reach()).containsExactly(new McpServers.Reach("erp", "viaPc"));

        outside.answer = a -> new ProtectedResources.Metadata(a.toString(), List.of(QURING), List.of());
        assertThat(servers.registerFrom(route, "sam", "mes", "https://mes.example/mcp", false).reachedViaPc())
                .as("quring reaches it itself").isFalse();
        assertThat(PcRoute.current()).isNull();
    }

    @Test
    void whyThePcDidNotReachItIsTheReasonTheProbeStopsWith() {
        PcRoute route = mock(PcRoute.class);
        outside.unreadable = new ProtectedResources.Unreadable(ProtectedResources.Stage.UNREACHED, "no route");
        outside.answer = a -> {
            if (PcRoute.current() != null) {
                throw new PcRouteUnavailable(PcRouteUnavailable.Reason.SWITCH_OFF);
            }
            return null;
        };

        McpServersApi.McpServerProbe probe = servers.probeFrom(route, "sam", "https://erp.corp.example/mcp");

        assertThat(probe.registrable()).isFalse();
        assertThat(probe.steps()).filteredOn(s -> s.id().equals("reach")).singleElement()
                .satisfies(s -> assertThat(s.detail()).startsWith("no route; through the PC: ").contains("is off"));
    }

    @Test
    void onlyAHolderTouchesTheListAndEveryRefusalIsRecorded() throws Exception {
        send(SERVERS, SAM, Map.of("name", "erp", "address", "https://mcp.example.com/erp"));

        assertThat(error(send(SERVERS, BO, Map.of("name", "mes", "address", "https://mcp.example.com/mes")), 403))
                .isEqualTo("auth.forbidden");
        assertThat(error(mvc.perform(get(SERVERS).header(HttpHeaders.AUTHORIZATION, BO)).andReturn().getResponse(),
                403)).isEqualTo("auth.forbidden");
        assertThat(error(send(SERVERS + "/erp/delete", BO, Map.of()), 403)).isEqualTo("auth.forbidden");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_audit_log WHERE verb = 'PERMISSION_REFUSED'"
                + " AND actor = 'bo' AND target = ?", Integer.class, McpServerPermissions.MCP_SERVER_REGISTER))
                .isEqualTo(3);
        assertThat(registered("erp")).isPresent();
        assertThat(mvc.perform(get(SERVERS)).andReturn().getResponse().getStatus()).isEqualTo(401);

        // A Custom Role given the Permission opens it to anyone else.
        TestPermissions.grant(jdbc, "bo", McpServerPermissions.MCP_SERVER_REGISTER);
        assertThat(send(SERVERS, BO, Map.of("name", "mes", "address", "https://mes.example/mcp")).getStatus())
                .isEqualTo(200);
    }

    @Test
    void anyAddressIsRegisteredButALoopbackAndALinkLocal() throws Exception {
        int refusedBefore = refusals();
        Map<String, String> blocked = new LinkedHashMap<>();
        blocked.put("http://127.0.0.1:8080/mcp", "mcpServer.addressLoopback");
        blocked.put("http://localhost:8080/mcp", "mcpServer.addressLoopback");
        blocked.put("http://[::1]/mcp", "mcpServer.addressLoopback");
        blocked.put("http://2130706433/mcp", "mcpServer.addressLoopback");
        blocked.put("http://0.0.0.0/mcp", "mcpServer.addressLoopback");
        blocked.put("http://169.254.169.254/latest", "mcpServer.addressLinkLocal");
        blocked.put("http://[fe80::1]/mcp", "mcpServer.addressLinkLocal");
        blocked.put("ftp://mcp.example.com/a", "mcpServer.addressInvalid");
        blocked.put("https://user:pw@mcp.example.com/a", "mcpServer.addressInvalid");
        blocked.put("not an address", "mcpServer.addressInvalid");
        for (Map.Entry<String, String> e : blocked.entrySet()) {
            assertThat(error(send(SERVERS, SAM, Map.of("name", "erp", "address", e.getKey())), 400)).as(e.getKey())
                    .isEqualTo(e.getValue());
        }
        assertThat(outside.reads).as("nothing is sent to a refused address").isEmpty();
        assertThat(refusals() - refusedBefore).as("each refusal is recorded").isEqualTo(blocked.size());

        // A private network address is where an enterprise's MCP Server lives; no list of allowed addresses stands before it.
        // quring's own host is no forbidden address: quvi-data stands behind the same domain, told apart by path.
        for (String address : List.of("https://anywhere.example/mcp", "http://10.0.0.5:8080/mcp",
                "http://quvi-data:8080/mcp/data", QURING + "/mcp/data")) {
            String name = "s" + Math.abs(address.hashCode() % 1000);
            assertThat(send(SERVERS, SAM, Map.of("name", name, "address", address)).getStatus()).as(address)
                    .isEqualTo(200);
        }
    }

    @Test
    void anAddressListsSeveralServersInOrderAndTheFirstIsWhatNamesTheRegistration() throws Exception {
        String a = "https://a.example/mcp";
        String b = "https://b.example/mcp";
        String both = a + ", " + b;
        assertThat(error(send(SERVERS, SAM, Map.of("name", "erp", "address", a + ", http://169.254.169.254/mcp")), 400))
                .as("every listed server is checked").isEqualTo("mcpServer.addressLinkLocal");
        assertThat(outside.reads).isEmpty();
        assertThat(error(send(SERVERS, SAM, Map.of("name", "erp", "address", both)), 400))
                .as("the second server names itself, so it takes no token made out to the first")
                .isEqualTo("mcpServer.resourceMismatch");

        outside.answer = address -> address.getHost().equals("a.example") ? null
                : new ProtectedResources.Metadata(a, List.of(QURING), List.of());
        outside.unreadable = new ProtectedResources.Unreadable(ProtectedResources.Stage.UNREACHED, "no route");
        McpServersApi.McpServerProbe probe = servers.probe("sam", both);
        assertThat(probe.registrable()).as("one of them answers").isTrue();
        assertThat(probe.steps()).filteredOn(s -> s.id().equals("reach")).containsExactly(
                new McpServersApi.ProbeStep("reach", "warning", "partly", a));

        MockHttpServletResponse registered = send(SERVERS, SAM, Map.of("name", "erp", "address", both));
        assertThat(registered.getStatus()).as(registered.getContentAsString()).isEqualTo(200);
        assertThat(servers.attachable()).singleElement().satisfies(s -> {
            assertThat(s.audience()).isEqualTo(a);
            assertThat(s.listed()).containsExactly(URI.create(a), URI.create(b));
        });
        assertThat(servers.reach()).containsExactly(new McpServers.Reach("erp", "ok"));
        assertThat(servers.nameAt(a)).contains("erp");
        assertThat(servers.nameAt(b)).as("the second is a way there, not a name").isEmpty();
        assertThat(error(send(SERVERS, SAM, Map.of("name", "other", "address", b)), 409))
                .as("a listed server is not registered twice").isEqualTo("mcpServer.addressTaken");
    }

    @Test
    void theNameIsOneOfItsOwn() throws Exception {
        for (String name : List.of("quring", "Erp", "-erp", "erp-", "erp_v2", "erp.v2", "", "x".repeat(33))) {
            assertThat(error(send(SERVERS, SAM, Map.of("name", name, "address", "https://mcp.example.com/a")), 400))
                    .as(name).isEqualTo("mcpServer.nameInvalid");
        }
        assertThat(send(SERVERS, SAM, Map.of("name", "erp", "address", "https://mcp.example.com/erp")).getStatus())
                .isEqualTo(200);
        assertThat(error(send(SERVERS, SAM, Map.of("name", "erp", "address", "https://mcp.example.com/other")), 409))
                .as("a new address is another server — registered under another name").isEqualTo("mcpServer.nameTaken");
        assertThat(error(send(SERVERS, SAM, Map.of("name", "erp2", "address", "https://MCP.example.com/erp/")), 409))
                .as("one registration per address").isEqualTo("mcpServer.addressTaken");
        assertThat(registered("erp")).contains(URI.create("https://mcp.example.com/erp"));
    }

    @Test
    void aServerIsRegisteredOnlyWhenItSaysItIsAProtectedResource() throws Exception {
        String address = "https://mcp.example.com/erp";
        outside.answer = a -> null;
        assertThat(error(send(SERVERS, SAM, Map.of("name", "erp", "address", address)), 400))
                .as("no metadata").isEqualTo("mcpServer.metadataUnreadable");
        outside.unreadable = new ProtectedResources.Unreadable(ProtectedResources.Stage.UNREACHED, "connection refused");
        assertThat(error(send(SERVERS, SAM, Map.of("name", "erp", "address", address)), 400))
                .as("not reached").isEqualTo("mcpServer.unreached");
        outside.answer = a -> new ProtectedResources.Metadata("https://mcp.example.com/other", List.of(QURING),
                List.of());
        assertThat(error(send(SERVERS, SAM, Map.of("name", "erp", "address", address)), 400))
                .as("another resource").isEqualTo("mcpServer.resourceMismatch");
        assertThat(registered("erp")).isEmpty();

        // The same address with a trailing slash and another case of the host is the same resource.
        outside.answer = a -> new ProtectedResources.Metadata("HTTPS://MCP.example.com/erp/",
                List.of("https://idp.example", QURING + "/"), List.of());
        assertThat(send(SERVERS, SAM, Map.of("name", "erp", "address", address)).getStatus()).isEqualTo(200);
    }

    @Test
    void aServerThatTrustsAnotherAuthorizationServerIsCalledWithItsPeoplesOwnGrantAndDeclaresNoPermission()
            throws Exception {
        outside.answer = a -> new ProtectedResources.Metadata(a.toString(), List.of("https://idp.example"),
                List.of("erp.orders.read"));
        MockHttpServletResponse registered = send(SERVERS, SAM, Map.of("name", "erp", "address",
                "https://mcp.example.com/erp", "asksBeforeWrites", true));
        assertThat(registered.getStatus()).as(registered.getContentAsString()).isEqualTo(200);
        assertThat(body(registered).path("quringIssued").asBoolean(true)).isFalse();
        assertThat(body(registered).path("asksBeforeWrites").asBoolean()).isTrue();

        assertThat(servers.attachable()).singleElement().satisfies(s -> {
            assertThat(s.quringIssued()).isFalse();
            assertThat(s.asksBeforeWrites()).isTrue();
        });
        assertThat(catalog.find("erp.orders.read")).as("scopes of a server that does not trust quring").isEmpty();
    }

    @Test
    void aServerAsksBeforeWritesOnlyWhenItsRegistrationSaysSo() throws Exception {
        send(SERVERS, SAM, Map.of("name", "erp", "address", "https://mcp.example.com/erp"));
        assertThat(servers.attachable()).singleElement().satisfies(s -> {
            assertThat(s.asksBeforeWrites()).isFalse();
            assertThat(s.quringIssued()).isTrue();
        });
    }

    @Test
    void theScopesAServerDeclaresStayItsOwnWordsAndBecomePermissionsUnderItsName() throws Exception {
        String address = "https://mcp.example.com/erp";
        for (String bad : List.of("has space", "quote\"d", "back\\slash", "한글", "x".repeat(101), "___")) {
            outside.answer = a -> new ProtectedResources.Metadata(a.toString(), List.of(QURING), List.of(bad));
            assertThat(error(send(SERVERS, SAM, Map.of("name", "erp", "address", address)), 400))
                    .as(bad).isEqualTo("mcpServer.scopeInvalid");
        }
        outside.answer = a -> new ProtectedResources.Metadata(a.toString(), List.of(QURING), List.of("a:b", "a-b"));
        assertThat(error(send(SERVERS, SAM, Map.of("name", "erp", "address", address)), 400))
                .as("two scopes that name one Permission").isEqualTo("mcpServer.scopeInvalid");
        assertThat(catalog.find("erp.orders.read")).isEmpty();

        outside.answer = a -> new ProtectedResources.Metadata(a.toString(), List.of(QURING),
                List.of("erp.orders.read", "orders:write", "Orders.Read", "erp.orders.read"));
        assertThat(send(SERVERS, SAM, Map.of("name", "erp", "address", address)).getStatus()).isEqualTo(200);

        assertThat(catalog.find("erp.orders.read")).as("a scope already in the form is its own Permission")
                .hasValueSatisfying(p -> assertThat(p.component()).isEqualTo("erp"));
        assertThat(catalog.find("erp.scope.orders-write")).isPresent();
        assertThat(catalog.find("erp.scope.orders-read")).isPresent();
        assertThat(catalog.all()).extracting(p -> p.name()).contains("erp.orders.read", "erp.scope.orders-write",
                "erp.scope.orders-read", AppPermissions.APP_PUBLISH);

        send(SERVERS + "/erp/delete", SAM, Map.of());
        assertThat(catalog.find("erp.orders.read")).as("gone with the server").isEmpty();
        assertThat(catalog.find("erp.scope.orders-write")).isEmpty();
    }

    // The metadata quvi-data gives when it trusts quring: its own surface name as the one scope. It cannot know the name
    // the registering person will give, and a general MCP server never does.
    @Test
    void aServerThatKnowsNothingOfQuringsNamesIsRegisteredAndItsScopeIsSentAsItWroteIt() throws Exception {
        outside.answer = a -> new ProtectedResources.Metadata(a.toString(), List.of(QURING), List.of("quvi-data"));
        MockHttpServletResponse registered = send(SERVERS, SAM, Map.of("name", "data", "address",
                "https://mcp.example.com/mcp/data"));
        assertThat(registered.getStatus()).as(registered.getContentAsString()).isEqualTo(200);

        assertThat(catalog.find("data.scope.quvi-data")).isPresent();
        assertThat(servers.scopesHeld("bo", "data")).isEmpty();
        TestPermissions.grant(jdbc, "bo", "data.scope.quvi-data");
        assertThat(servers.scopesHeld("bo", "data")).as("the token carries the word the server wrote")
                .containsExactly("quvi-data");
    }

    @Test
    void aPersonCarriesOnlyTheScopesTheyHoldAtThatMomentAndNoneBeyondTheServersDeclaration() throws Exception {
        outside.answer = a -> new ProtectedResources.Metadata(a.toString(), List.of(QURING),
                List.of("erp.orders.read", "erp.orders.write"));
        send(SERVERS, SAM, Map.of("name", "erp", "address", "https://mcp.example.com/erp"));

        assertThat(servers.scopesHeld("sam", "erp")).as("System Admin holds none by role").isEmpty();
        assertThat(servers.scopesHeld("bo", "erp")).isEmpty();

        TestPermissions.grant(jdbc, "bo", "erp.orders.read");
        TestPermissions.grant(jdbc, "bo", AppPermissions.APP_PUBLISH);
        assertThat(servers.scopesHeld("bo", "erp")).containsExactly("erp.orders.read");

        jdbc.update("DELETE FROM quring_custom_role_permission");
        assertThat(servers.scopesHeld("bo", "erp")).as("taken away, gone at the next call").isEmpty();
    }

    private static final String PROBES = "/api/admin/mcp-server-probes";

    @Test
    void aHolderReadsAnAddressStepByStepBeforeRegisteringAndNothingIsKept() throws Exception {
        outside.info = Optional.of(new ProtectedResources.ServerInfo("Orders MCP Server", "Orders"));
        outside.answer = a -> new ProtectedResources.Metadata(a.toString(), List.of(QURING),
                List.of("orders.orders.read", "orders.orders.write", "orders.orders.read"));
        MockHttpServletResponse response = send(PROBES, SAM, Map.of("address", " https://mcp.example.com/orders "));
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(200);
        JsonNode probe = body(response);
        assertShape(McpServersApi.McpServerProbe.class, probe);
        assertThat(probe.path("registrable").asBoolean()).isTrue();
        assertThat(probe.path("address").asText()).isEqualTo("https://mcp.example.com/orders");
        assertThat(stepStates(probe)).containsExactly("address=ok", "reach=ok", "metadata=ok", "resource=ok",
                "authorization=ok");
        assertThat(probe.path("suggestedName").asText()).isEqualTo("orders-mcp-server");
        assertThat(probe.path("serverName").asText()).isEqualTo("Orders");
        assertThat(probe.path("quringIssued").asBoolean()).isTrue();
        assertThat(probe.path("scopes")).extracting(JsonNode::asText).containsExactly("orders.orders.read",
                "orders.orders.write");
        assertThat(servers.attachable()).as("reading is not registering").isEmpty();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_audit_log WHERE verb = 'MCP_SERVER_CHANGED'",
                Integer.class)).isZero();
    }

    @Test
    void aProbeSaysWhichStepStoppedAndSkipsTheRest() throws Exception {
        String address = "https://mcp.example.com/erp";

        outside.answer = a -> null;
        outside.unreadable = new ProtectedResources.Unreadable(ProtectedResources.Stage.UNREACHED, "connection refused");
        JsonNode unreached = body(send(PROBES, SAM, Map.of("address", address)));
        assertThat(unreached.path("registrable").asBoolean(true)).isFalse();
        assertThat(stepStates(unreached)).containsExactly("address=ok", "reach=failed", "metadata=skipped",
                "resource=skipped", "authorization=skipped");
        assertThat(step(unreached, "reach").path("code").asText()).isEqualTo("unreached");
        assertThat(step(unreached, "reach").path("detail").asText()).isEqualTo("connection refused");

        outside.unreadable = new ProtectedResources.Unreadable(ProtectedResources.Stage.HTTP, "HTTP 404");
        JsonNode missing = body(send(PROBES, SAM, Map.of("address", address)));
        assertThat(stepStates(missing)).containsExactly("address=ok", "reach=ok", "metadata=failed", "resource=skipped",
                "authorization=skipped");
        assertThat(step(missing, "metadata").path("code").asText()).isEqualTo("notFound");

        outside.unreadable = new ProtectedResources.Unreadable("the metadata is not JSON");
        assertThat(step(body(send(PROBES, SAM, Map.of("address", address))), "metadata").path("code").asText())
                .isEqualTo("malformed");

        outside.answer = a -> new ProtectedResources.Metadata("https://mcp.example.com/other", List.of(QURING),
                List.of());
        JsonNode other = body(send(PROBES, SAM, Map.of("address", address)));
        assertThat(stepStates(other)).containsExactly("address=ok", "reach=ok", "metadata=ok", "resource=failed",
                "authorization=skipped");
        assertThat(step(other, "resource").path("detail").asText()).isEqualTo("https://mcp.example.com/other");
        assertThat(other.has("suggestedName")).as("nothing is suggested from a server that is not this address").isFalse();
    }

    @Test
    void anAuthorizationServerAtAForbiddenAddressIsNotReadAndIsAWarning() throws Exception {
        String address = "https://mcp.example.com/erp";
        List<String> asked = new CopyOnWriteArrayList<>();
        outside.authorization = issuer -> {
            asked.add(issuer);
            return new ProtectedResources.AuthorizationServer(true, true, true);
        };
        for (String forbidden : List.of("http://127.0.0.1:8080", "https://169.254.169.254", "http://[::1]:9000",
                "http://[fe80::1]", "https://user@idp.example", "not-an-address")) {
            outside.answer = a -> new ProtectedResources.Metadata(a.toString(), List.of(forbidden), List.of());
            JsonNode probe = body(send(PROBES, SAM, Map.of("address", address)));
            assertThat(probe.path("registrable").asBoolean()).as(forbidden).isTrue();
            assertThat(step(probe, "authorization").path("state").asText()).as(forbidden).isEqualTo("warning");
            assertThat(step(probe, "authorization").path("code").asText()).as(forbidden).isEqualTo("forbidden");
        }
        assertThat(asked).as("a forbidden authorization server is never read").isEmpty();
    }

    @Test
    void anAuthorizationServerThatPeopleCannotConsentAtIsAWarningNotARefusal() throws Exception {
        String address = "https://mcp.example.com/erp";
        outside.answer = a -> new ProtectedResources.Metadata(a.toString(), List.of("https://idp.example"), List.of());
        outside.authorization = issuer -> new ProtectedResources.AuthorizationServer(true, true, false);
        JsonNode noRegistration = body(send(PROBES, SAM, Map.of("address", address)));
        assertThat(noRegistration.path("registrable").asBoolean()).isTrue();
        assertThat(step(noRegistration, "authorization").path("state").asText()).isEqualTo("warning");
        assertThat(step(noRegistration, "authorization").path("code").asText()).isEqualTo("noRegistration");
        assertThat(noRegistration.path("quringIssued").asBoolean(true)).isFalse();
        assertThat(noRegistration.path("scopes")).isEmpty();

        outside.authorization = issuer -> null;
        assertThat(step(body(send(PROBES, SAM, Map.of("address", address))), "authorization").path("code").asText())
                .isEqualTo("unreadable");
        outside.authorization = issuer -> new ProtectedResources.AuthorizationServer(true, false, true);
        assertThat(step(body(send(PROBES, SAM, Map.of("address", address))), "authorization").path("code").asText())
                .isEqualTo("noPkce");
        outside.answer = a -> new ProtectedResources.Metadata(a.toString(), List.of(), List.of());
        assertThat(step(body(send(PROBES, SAM, Map.of("address", address))), "authorization").path("code").asText())
                .isEqualTo("none");
        assertThat(send(SERVERS, SAM, Map.of("name", "erp", "address", address)).getStatus())
                .as("a warning does not stop the registration").isEqualTo(200);
    }

    @Test
    void aProbeSendsNothingToAForbiddenOrAlreadyRegisteredAddressAndOnlyAHolderProbes() throws Exception {
        for (String blocked : List.of("http://127.0.0.1/mcp", "http://169.254.169.254/", "ftp://a/b")) {
            JsonNode probe = body(send(PROBES, SAM, Map.of("address", blocked)));
            assertThat(stepStates(probe)).as(blocked).containsExactly(
                    "address=failed", "reach=skipped", "metadata=skipped", "resource=skipped", "authorization=skipped");
            assertThat(probe.path("registrable").asBoolean(true)).isFalse();
        }
        assertThat(step(body(send(PROBES, SAM, Map.of("address", "http://127.0.0.1/mcp"))), "address").path("code")
                .asText()).isEqualTo("loopback");
        assertThat(outside.reads).isEmpty();

        send(SERVERS, SAM, Map.of("name", "erp", "address", "https://mcp.example.com/erp"));
        outside.reads.clear();
        JsonNode taken = body(send(PROBES, SAM, Map.of("address", "https://MCP.example.com/erp/")));
        assertThat(step(taken, "address").path("code").asText()).isEqualTo("taken");
        assertThat(outside.reads).isEmpty();

        assertThat(error(send(PROBES, BO, Map.of("address", "https://mcp.example.com/mes")), 403))
                .isEqualTo("auth.forbidden");
        assertThat(outside.reads).as("a person without the Permission makes quring send nothing").isEmpty();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_audit_log WHERE verb = 'PERMISSION_REFUSED'"
                + " AND actor = 'bo'", Integer.class)).isEqualTo(1);
    }

    @Test
    void theSuggestedNameIsOfTheRegisteredFormAndFreeAndComesFromWhatTheServerSaidOfItself() throws Exception {
        Function<String, String> suggested = address -> {
            try {
                return body(send(PROBES, SAM, Map.of("address", address))).path("suggestedName").asText(null);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        };
        assertThat(suggested.apply("https://mcp.slack.example/mcp")).as("host, without the generic first label")
                .isEqualTo("slack");
        assertThat(suggested.apply("http://10.0.0.5:8080/mcp")).as("an IP address names nothing").isNull();

        outside.answer = a -> new ProtectedResources.Metadata(a.toString(), List.of(QURING), List.of(), "ERP — Orders!");
        assertThat(suggested.apply("https://mcp.example.com/erp")).as("the metadata's resource_name")
                .isEqualTo("erp-orders");
        outside.info = Optional.of(new ProtectedResources.ServerInfo("Acme Orders v2.1", null));
        assertThat(suggested.apply("https://mcp.example.com/erp")).as("serverInfo first").isEqualTo("acme-orders-v2-1");
        outside.info = Optional.of(new ProtectedResources.ServerInfo("quring", null));
        assertThat(suggested.apply("https://mcp.example.com/erp")).as("not a component's name")
                .isEqualTo("quring-2");

        send(SERVERS, SAM, Map.of("name", "acme-orders-v2-1", "address", "https://mcp.example.com/taken"));
        outside.info = Optional.of(new ProtectedResources.ServerInfo("Acme Orders v2.1", null));
        assertThat(suggested.apply("https://mcp.example.com/erp")).as("not a name already registered")
                .isEqualTo("acme-orders-v2-1-2");
    }

    @Test
    void aHolderChangesWhetherTheServerAsksBeforeWritesWithoutRegisteringAgainAndOnlyThat() throws Exception {
        send(SERVERS, SAM, Map.of("name", "erp", "address", "https://mcp.example.com/erp"));
        jdbc.update("DELETE FROM quring_audit_log");

        MockHttpServletResponse edited = send(SERVERS + "/erp", SAM, Map.of("asksBeforeWrites", true,
                "address", "https://mcp.example.com/elsewhere", "name", "other"));
        assertThat(edited.getStatus()).as(edited.getContentAsString()).isEqualTo(200);
        assertShape(McpServersApi.McpServer.class, body(edited));
        assertThat(body(edited).path("asksBeforeWrites").asBoolean()).isTrue();
        assertThat(body(edited).path("name").asText()).isEqualTo("erp");
        assertThat(servers.attachable()).singleElement().satisfies(s -> {
            assertThat(s.asksBeforeWrites()).as("from the next call, with no restart").isTrue();
            assertThat(s.url()).as("the address is not edited").isEqualTo(URI.create("https://mcp.example.com/erp"));
            assertThat(s.quringIssued()).isTrue();
        });
        assertThat(jdbc.queryForList("SELECT target, reason FROM quring_audit_log WHERE verb = 'MCP_SERVER_CHANGED'"))
                .extracting(r -> r.get("TARGET") + " " + r.get("REASON")).containsExactly("mcp-server:erp edit");

        assertThat(send(SERVERS + "/erp", SAM, Map.of("asksBeforeWrites", false)).getStatus()).isEqualTo(200);
        assertThat(servers.attachable()).singleElement().satisfies(s -> assertThat(s.asksBeforeWrites()).isFalse());

        jdbc.update("DELETE FROM quring_audit_log");
        assertThat(send(SERVERS + "/erp", SAM, Map.of()).getStatus()).as("nothing to change").isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_audit_log WHERE verb = 'MCP_SERVER_CHANGED'",
                Integer.class)).isZero();
        assertThat(error(send(SERVERS + "/nothing", SAM, Map.of("asksBeforeWrites", true)), 404))
                .isEqualTo("mcpServer.notFound");
        assertThat(error(send(SERVERS + "/erp", BO, Map.of("asksBeforeWrites", true)), 403)).isEqualTo("auth.forbidden");
        assertThat(servers.attachable()).singleElement().satisfies(s -> assertThat(s.asksBeforeWrites()).isFalse());
    }

    @Test
    void eachPersonReadsOnlyTheirOwnConnectionsAndNothingThatOpensOne() throws Exception {
        outside.answer = address -> new ProtectedResources.Metadata(address.toString(), List.of("https://as.example"),
                List.of());
        send(SERVERS, SAM, Map.of("name", "flow", "address", "https://flow.example.com/mcp"));
        send(SERVERS, SAM, Map.of("name", "keyed", "address", "https://keyed.example.com/mcp", "authMode", "PERSONAL_KEY"));
        URI flow = URI.create("https://flow.example.com/mcp");
        jdbc.update("DELETE FROM quring_mcp_client_grant");
        jdbc.update("INSERT INTO quring_mcp_client_grant (grant_id, user_id, server_url, client_id, access_token,"
                + " refresh_token, created_at, updated_at) VALUES ('g1', 'bo', ?, 'c', 'sealed-access', 'sealed-refresh', ?, ?)",
                flow.toString(), Timestamp.valueOf("2026-12-28 02:09:00"), Timestamp.valueOf("2026-12-28 05:00:00"));
        try {
            JsonNode bo = body(connections(BO));
            assertShape(McpServersApi.PersonalConnectionList.class, bo);
            assertThat(bo.path("items")).singleElement().satisfies(c -> {
                assertThat(c.path("serverName").asText()).isEqualTo("flow");
                assertThat(c.path("connected").asBoolean()).isTrue();
                assertThat(c.path("connectedAt").asText()).isEqualTo("2026-12-28T02:09:00Z");
            });
            assertThat(bo.toString()).doesNotContain("sealed", "flow.example.com", "ticket", "\"bo\"");

            JsonNode sam = body(connections(SAM));
            assertThat(sam.path("items")).singleElement().satisfies(c -> {
                assertThat(c.path("connected").asBoolean()).isFalse();
                assertThat(c.has("connectedAt")).isFalse();
                assertThat(c.path("ref").asText()).isEqualTo(refInLink("sam", flow))
                        .isNotEqualTo(bo.path("items").get(0).path("ref").asText());
            });
            assertThat(mvc.perform(get("/api/mcp-servers/my-connections")).andReturn().getResponse().getStatus())
                    .isEqualTo(401);
        } finally {
            jdbc.update("DELETE FROM quring_mcp_client_grant");
            jdbc.update("DELETE FROM quring_mcp_client_auth");
        }
    }

    private MockHttpServletResponse connections(String auth) throws Exception {
        return mvc.perform(get("/api/mcp-servers/my-connections").header(HttpHeaders.AUTHORIZATION, auth)).andReturn()
                .getResponse();
    }

    private String refInLink(String person, URI server) throws Exception {
        String ticket = grants.reconnect(person, server).split("ticket=")[1];
        return json.readTree(Base64.getUrlDecoder().decode(ticket.split("\\.")[1])).path("c").asText();
    }

    private int refusals() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM quring_audit_log WHERE verb = 'PERMISSION_REFUSED'",
                Integer.class);
    }

    private static List<String> stepStates(JsonNode probe) {
        List<String> out = new ArrayList<>();
        probe.path("steps").forEach(s -> out.add(s.path("id").asText() + "=" + s.path("state").asText()));
        return out;
    }

    private static JsonNode step(JsonNode probe, String id) {
        for (JsonNode s : probe.path("steps")) {
            if (s.path("id").asText().equals(id)) {
                return s;
            }
        }
        throw new AssertionError("no step " + id);
    }

    private Optional<URI> registered(String name) {
        return servers.attachable().stream().filter(s -> s.name().equals(name)).map(McpServer::url).findFirst();
    }

    private MockHttpServletResponse send(String path, String auth, Object body) throws Exception {
        MockHttpServletRequestBuilder request = post(path).header(HttpHeaders.AUTHORIZATION, auth)
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
        return mvc.perform(request).andReturn().getResponse();
    }

    private JsonNode body(MockHttpServletResponse response) throws Exception {
        return json.readTree(response.getContentAsString());
    }

    private String error(MockHttpServletResponse response, int status) throws Exception {
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(status);
        return body(response).path("code").asText();
    }

    private void assertShape(Class<?> type, JsonNode body) throws Exception {
        assertThat(json.readTree(json.writeValueAsString(json.treeToValue(body, type)))).isEqualTo(body);
    }
}
