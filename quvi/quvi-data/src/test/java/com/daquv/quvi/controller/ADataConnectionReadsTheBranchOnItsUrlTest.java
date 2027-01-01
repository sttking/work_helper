package com.daquv.quvi.controller;

import com.daquv.quvi.QuviApplication;
import com.daquv.quvi.entity.AuditLog;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.fixture.ApiKeyFixtures;
import com.daquv.quvi.fixture.TestDatabases;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.ApiKeyRepository;
import com.daquv.quvi.repository.AuditLogRepository;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.repository.UserRoleRepository;
import com.daquv.quvi.service.auth.SignedKeyVerifier;
import com.daquv.quvi.service.mcp.oauth.PkceUtil;
import com.daquv.quvi.service.mcp.server.McpBranchRead;
import com.daquv.quvi.service.mcp.server.McpDataPlaneService;
import com.daquv.quvi.service.mcp.server.McpServer;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthServer;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.daquv.quvi.fixture.TestConstants.USER_PASSWORD;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Purpose: boundary — through the real filter chain and controller, a data connection that names a Branch on its URL is
 * refused for a Branch the person cannot read and for a Branch that is not open; a readable Branch opens a connection,
 * on any of the three paths, whose instructions name it, whose list holds only the tools that read, which refuses a tool
 * that keeps something, whose session id is unknown on a URL without the Branch, and which fails its calls once the
 * Branch is closed instead of reading main. The stateless revision resolves the Branch on every request alike. A tool
 * call refused because the Branch cannot be read leaves one blocked line in the Audit Log on both revisions.
 *
 * Rule: MSF-ID15, MSF-ID16, TI-I96, AU-I3
 */
@SpringBootTest(
        classes = {QuviApplication.class, McpServerBoundaryTest.DisableWebSocketConfig.class},
        properties = {
                "quvi.mcp-server.enabled=true",
                // 이 컨텍스트를 나눠 쓰는 클래스가 모두 같은 목록을 든다(SpringContextBudgetTest) — 함께 움직인다.
                "quvi.mcp-server.stream-enabled=true",
                "quvi.mcp-event.enabled=true",
                "quvi.auth.login-pause.max-failures=0",
                "spring.main.allow-bean-definition-overriding=true"
        }
)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@ResourceLock("h2-mcp-server-boundary")
@Transactional
@TestPropertySource(properties = TestDatabases.OWN + "mcp-server-boundary" + TestDatabases.OPTIONS)
class ADataConnectionReadsTheBranchOnItsUrlTest {

    private static final String CURATOR = "branch-read-curator";
    private static final String ASKER = "branch-read-asker";
    private static final long UNIVERSE = 7_105_001L;
    private static final String BRANCH = "fix-sales";
    private static final String REDIRECT = "http://127.0.0.1:33418/callback";
    private static final String STATELESS = "2026-07-28";
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static final String INIT_BODY =
            "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{}}";
    private static final String LIST_BODY = "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\",\"params\":{}}";

    @Autowired private MockMvc mockMvc;
    @Autowired private McpOAuthServer oauth;
    @Autowired private ApiKeyRepository apiKeyRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private UserRoleRepository userRoleRepository;
    @Autowired private LayerVersionRepository versions;
    @Autowired private AuditLogRepository auditLogs;
    @Autowired private PasswordEncoder passwordEncoder;

    @MockBean
    private SignedKeyVerifier signedKeyVerifier;

    private LayerVersion branch;

    @BeforeEach
    void seed() {
        when(signedKeyVerifier.verify(anyString())).thenReturn(true);
        apiKeyRepository.save(ApiKeyFixtures.createApiKey());
        for (String userId : List.of(CURATOR, ASKER)) {
            User user = User.builder()
                    .userId(userId)
                    .userPwd(UserFixtures.encodedPassword(passwordEncoder, USER_PASSWORD))
                    .userNm(userId)
                    .build();
            user.assignUniverse(UNIVERSE);
            userRepository.save(user);
        }
        UserFixtures.grant(userRoleRepository, CURATOR, UserFixtures.OPERATOR_ROLES);
        LayerVersion main = versions.save(LayerVersion.builder().universeId(UNIVERSE).version(1).message("init")
                .branchName(LayerVersion.MAIN_BRANCH_NAME).status(LayerVersionStatus.ACTIVE).createdBy("system")
                .build());
        branch = versions.save(LayerVersion.builder().universeId(UNIVERSE).version(1).message("b")
                .branchName(BRANCH).sourceVersionId(main.getVersionId()).status(LayerVersionStatus.ACTIVE)
                .createdBy("tester").build());
    }

    @Test
    void aBranchOnTheUrlOfAnyPathOpensTheSameDataConnection() throws Exception {
        for (String path : List.of(McpServer.ENDPOINT_DATA, McpServer.ENDPOINT_LEGACY)) {
            initialize(CURATOR, path + "?branch=" + BRANCH)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.result.instructions").value(containsString("reads Branch '" + BRANCH + "'")))
                    .andExpect(jsonPath("$.result.instructions").value(not(containsString(McpServer.QUVIBOT_SKILL))));
        }
    }

    @Test
    void aBranchThePersonCannotRead_orThatIsNotOpen_isRefused() throws Exception {
        initialize(ASKER, McpServer.ENDPOINT_DATA + "?branch=" + BRANCH)
                .andExpect(status().isBadRequest())
                .andExpect(header().doesNotExist(McpServer.SESSION_HEADER))
                .andExpect(jsonPath("$.error.message").value(containsString("cannot be read by this account")));
        initialize(CURATOR, McpServer.ENDPOINT_DATA + "?branch=no-such-branch")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.message").value(containsString("No open Branch named 'no-such-branch'")));
    }

    @Test
    void mainNamedExplicitlyIsMain() throws Exception {
        initialize(CURATOR, McpServer.ENDPOINT_DATA + "?branch=main")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.instructions").value(not(containsString("reads Branch"))));
    }

    @Test
    void aReadableBranchOpensAConnectionThatOnlyReads() throws Exception {
        String url = McpServer.ENDPOINT_DATA + "?branch=" + BRANCH;
        String token = personToken(CURATOR);
        String session = initialize(CURATOR, url, token)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.instructions").value(containsString("reads Branch '" + BRANCH + "'")))
                .andExpect(jsonPath("$.result.instructions").value(not(containsString("CreateDataEndpoint"))))
                .andReturn().getResponse().getHeader(McpServer.SESSION_HEADER);

        JsonNode list = MAPPER.readTree(sessionCall(url, token, session, LIST_BODY)
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        List<String> names = new ArrayList<>();
        list.path("result").path("tools").forEach(t -> names.add(t.path("name").asText()));
        assertThat(names).contains(McpDataPlaneService.TOOL_LIST_TABLES)
                .allSatisfy(name -> assertThat(McpDataPlaneService.readsTheBranch(name)).as(name).isTrue());

        sessionCall(url, token, session, call("CreateDataEndpoint", "{\"sql\":\"SELECT 1\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.isError").value(true))
                .andExpect(jsonPath("$.result.content[0].text").value(containsString("not offered on this connection")));

        sessionCall(McpServer.ENDPOINT_DATA, token, session, LIST_BODY)
                .andExpect(status().isNotFound());
    }

    @Test
    void aBranchClosedWhileConnected_failsTheCallInsteadOfReadingMain() throws Exception {
        String url = McpServer.ENDPOINT_DATA + "?branch=" + BRANCH;
        String token = personToken(CURATOR);
        String session = initialize(CURATOR, url, token)
                .andExpect(status().isOk())
                .andReturn().getResponse().getHeader(McpServer.SESSION_HEADER);
        branch.close("tester");
        versions.saveAndFlush(branch);

        sessionCall(url, token, session, call(McpDataPlaneService.TOOL_LIST_TABLES, "{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.isError").value(true))
                .andExpect(jsonPath("$.result.content[0].text").value(containsString("merged, closed or deleted")));
    }

    @Test
    void theStatelessRevisionResolvesTheBranchOnEveryRequest() throws Exception {
        String token = personToken(CURATOR);
        String body = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\",\"params\":{\"_meta\":{"
                + "\"io.modelcontextprotocol/protocolVersion\":\"" + STATELESS + "\","
                + "\"io.modelcontextprotocol/clientCapabilities\":{}}}}";

        JsonNode list = MAPPER.readTree(mockMvc.perform(post(McpServer.ENDPOINT_DATA + "?branch=" + BRANCH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + token)
                        .header("MCP-Protocol-Version", STATELESS)
                        .header("Mcp-Method", "tools/list")
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist(McpServer.SESSION_HEADER))
                .andReturn().getResponse().getContentAsString());
        assertThat(list.path("result").path("tools").size()).isPositive();
        list.path("result").path("tools").forEach(t ->
                assertThat(McpDataPlaneService.readsTheBranch(t.path("name").asText())).isTrue());

        mockMvc.perform(post(McpServer.ENDPOINT_DATA + "?branch=no-such-branch")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + token)
                        .header("MCP-Protocol-Version", STATELESS)
                        .header("Mcp-Method", "tools/list")
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.message").value(containsString("No open Branch named")));
    }

    @Test
    void aToolCallRefusedBecauseTheBranchCannotBeRead_leavesOneBlockedLine() throws Exception {
        String url = McpServer.ENDPOINT_DATA + "?branch=" + BRANCH;
        String token = personToken(CURATOR);
        String session = initialize(CURATOR, url, token)
                .andExpect(status().isOk())
                .andReturn().getResponse().getHeader(McpServer.SESSION_HEADER);
        branch.close("tester");
        versions.saveAndFlush(branch);

        sessionCall(url, token, session, call("ExecuteSql", "{\"sql\":\"SELECT 71 FROM ORDERS\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.isError").value(true));
        sessionCall(url, token, session, call("NoSuchTool", "{\"sql\":\"SELECT 71 FROM ORDERS\"}"))
                .andExpect(status().isOk());
        assertOneBlockedLine("SELECT 71 FROM ORDERS", "merged, closed or deleted");

        mockMvc.perform(post(url)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + token)
                        .header("MCP-Protocol-Version", STATELESS)
                        .header("Mcp-Method", "tools/call")
                        .header("Mcp-Name", "ExecuteSql")
                        .content("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{"
                                + "\"name\":\"ExecuteSql\",\"arguments\":{\"sql\":\"SELECT 72 FROM ORDERS\"},\"_meta\":{"
                                + "\"io.modelcontextprotocol/protocolVersion\":\"" + STATELESS + "\","
                                + "\"io.modelcontextprotocol/clientCapabilities\":{}}}}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.message").value(containsString("No open Branch named")));
        assertOneBlockedLine("SELECT 72 FROM ORDERS", "No open Branch named");
    }

    private void assertOneBlockedLine(String sql, String reason) {
        List<AuditLog> lines = auditLogs
                .findByActorOrderByLoggedAtDescAuditLogIdDesc(CURATOR, PageRequest.of(0, 50)).getContent().stream()
                .filter(line -> line.getRequestSummary() != null && line.getRequestSummary().contains(sql))
                .toList();
        assertThat(lines).singleElement().satisfies(line -> {
            assertThat(line.getAction()).isEqualTo("tool.ExecuteSql");
            assertThat(line.isAllowed()).isFalse();
            assertThat(line.getReason()).contains(reason);
        });
    }

    private ResultActions initialize(String userId, String url) throws Exception {
        return initialize(userId, url, personToken(userId));
    }

    private ResultActions initialize(String userId, String url, String token) throws Exception {
        return mockMvc.perform(post(url)
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "Bearer " + token)
                .content(INIT_BODY));
    }

    private ResultActions sessionCall(String url, String token, String session, String body) throws Exception {
        return mockMvc.perform(post(url)
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "Bearer " + token)
                .header(McpServer.SESSION_HEADER, session)
                .content(body));
    }

    private static String call(String tool, String arguments) {
        return "{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"tools/call\",\"params\":{\"name\":\"" + tool
                + "\",\"arguments\":" + arguments + "}}";
    }

    // 사람이 client 에 동의해 내준 token — 동의 화면 뒤의 code 를 바꾼 것이다.
    private String personToken(String userId) {
        String clientId = (String) oauth.register(Map.of("client_name", "Claude Code",
                "redirect_uris", List.of(REDIRECT))).get("client_id");
        String verifier = PkceUtil.newVerifier();
        Map<String, String> params = new LinkedHashMap<>();
        params.put("response_type", "code");
        params.put("client_id", clientId);
        params.put("redirect_uri", REDIRECT);
        params.put("code_challenge", PkceUtil.challengeS256(verifier));
        params.put("code_challenge_method", "S256");
        params.put("resource", oauth.issuer() + McpServer.ENDPOINT_DATA);
        params.put("state", "s");
        String code = oauth.issueCode(userId, oauth.validateAuthorize(params), null);
        return oauth.token(Map.of("grant_type", "authorization_code", "client_id", clientId, "code", code,
                "redirect_uri", REDIRECT, "code_verifier", verifier), null).accessToken();
    }
}
