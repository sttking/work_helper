package com.daquv.quvi.controller;

import com.daquv.quvi.QuviApplication;
import com.daquv.quvi.entity.SavedSql;
import com.daquv.quvi.entity.SavedSqlSource;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.entity.WorkflowType;
import com.daquv.quvi.fixture.ApiKeyFixtures;
import com.daquv.quvi.fixture.McpPersonTokens;
import com.daquv.quvi.fixture.TestDatabases;
import com.daquv.quvi.repository.ApiKeyRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.repository.SavedSqlRepository;
import com.daquv.quvi.service.auth.SignedKeyVerifier;
import com.daquv.quvi.service.mcp.server.McpDataEndpointStore;
import com.daquv.quvi.service.mcp.server.McpSurface;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthServer;
import com.daquv.quvi.fixture.UserFixtures;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static com.daquv.quvi.fixture.TestConstants.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Purpose: boundary — 데이터 표면({@code /mcp/data})의 Data Endpoint 도구가 서는 문과 Data Endpoint 계약.
 * <ol>
 *   <li>신원은 사람이 동의해 내준 access token 이다 — token 없는 호출은 401 이고 위임 헤더는 신원이 아니다</li>
 *   <li>customer 가 선다 — 같은 계정이 문 하나에도 들어오되 Data Endpoint 도구만 받고 operator tools 는 받지 않는다</li>
 *   <li>Data Endpoint는 소유자만 부른다 — 남의 endpointId 는 없는 것과 같다</li>
 *   <li>Data Endpoint 를 만들고 부르는 호출은 운영자 trace 에 보고서 턴으로 남는다 — 목록만 읽는 호출은 남지 않는다</li>
 * </ol>
 *
 * <p>컨텍스트는 {@link McpServerSurfaceBoundaryTest} 와 같은 설정으로 띄워 캐시를 공유한다.
 *
 * Rule: MSF-IR2, MSF-IR4
 */
@SpringBootTest(
        classes = {QuviApplication.class, McpServerBoundaryTest.DisableWebSocketConfig.class},
        properties = {
                "quvi.mcp-server.enabled=true",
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
class McpServerDataEndpointBoundaryTest {

    private static final String REPORT = "/mcp/data";
    private static final String CUSTOMER_USER_ID = "report-customer";
    private static final String OTHER_USER_ID = "report-other";
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static final String INIT_BODY =
            "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{}}";
    private static final String TOOLS_LIST_BODY =
            "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\",\"params\":{}}";

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private SignedKeyVerifier signedKeyVerifier;

    @Autowired
    private ApiKeyRepository apiKeyRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private McpDataEndpointStore endpointStore;

    @Autowired
    private SavedSqlRepository savedSqlRepository;

    @Autowired
    private TransactionTemplate tx;

    @Autowired
    private WorkflowRepository workflowRepository;

    @Autowired
    private McpOAuthServer oauth;

    @BeforeEach
    void seed() {
        when(signedKeyVerifier.verify(anyString())).thenReturn(true);
        apiKeyRepository.save(ApiKeyFixtures.createApiKey());
        for (String userId : List.of(CUSTOMER_USER_ID, OTHER_USER_ID)) {
            userRepository.save(User.builder()
                    .userId(userId)
                    .userPwd(UserFixtures.encodedPassword(passwordEncoder, USER_PASSWORD))
                    .userNm(userId)
                    .build());
        }
    }

    @Test
    void aCustomerOpensTheDataSurface_andTheOneDoorWithoutAnyOperatorTool() throws Exception {
        mockMvc.perform(post(REPORT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + tokenOf(CUSTOMER_USER_ID, McpSurface.DATA))
                        .content(INIT_BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.serverInfo.name").value("quvi-data"))
                .andExpect(jsonPath("$.result.instructions").isNotEmpty())
                .andExpect(jsonPath("$.result.capabilities.prompts").exists());

        String personToken = McpPersonTokens.of(oauth, CUSTOMER_USER_ID);
        String session = mockMvc.perform(post("/mcp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + personToken)
                        .content(INIT_BODY))
                .andExpect(status().isOk())
                .andReturn().getResponse().getHeader("Mcp-Session-Id");
        String listed = mockMvc.perform(post("/mcp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Mcp-Session-Id", session)
                        .header("Authorization", "Bearer " + personToken)
                        .content(TOOLS_LIST_BODY))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(listed).contains("\"CreateDataEndpoint\"").doesNotContain("\"EditIssues\"").doesNotContain("\"ListContexts\"");
    }

    @Test
    void initializeWithoutATokenIsUnauthorized_andTheDelegationHeaderIsNoIdentity() throws Exception {
        mockMvc.perform(post(REPORT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-Quvi-User-Id", CUSTOMER_USER_ID)
                        .content(INIT_BODY))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post(REPORT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + API_KEY_VALUE)
                        .header("X-Quvi-User-Id", CUSTOMER_USER_ID)
                        .content(INIT_BODY))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void aCallWithoutATokenIsUnauthorized() throws Exception {
        mockMvc.perform(post(REPORT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Mcp-Session-Id", initialize(CUSTOMER_USER_ID))
                        .content(toolsCallBody("ListDataEndpoints", "{}")))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void catalogCarriesNoIdentityArgument() throws Exception {
        String session = initialize(CUSTOMER_USER_ID);
        JsonNode tools = MAPPER.readTree(mockMvc.perform(post(REPORT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Mcp-Session-Id", session)
                        .header("Authorization", "Bearer " + tokenOf(CUSTOMER_USER_ID, McpSurface.DATA))
                        .content(TOOLS_LIST_BODY))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).path("result").path("tools");

        List<String> names = new ArrayList<>();
        tools.forEach(t -> {
            names.add(t.path("name").asText());
            t.path("inputSchema").path("properties").fieldNames().forEachRemaining(p ->
                    assertThat(p.toLowerCase()).doesNotContain("user").doesNotContain("sender"));
        });
        // Data Endpoint 도구는 데이터 도구와 한 표면에 선다 — 보고서 초안을 만들어 주는 도구는 없다.
        assertThat(names).contains("CreateDataEndpoint", "CallDataEndpoint", "ListDataEndpoints", "DeleteDataEndpoint")
                .doesNotContain("MakeReport");
    }

    @Test
    void anEndpointCallLeavesAReportTurnButAListDoesNot() throws Exception {
        String session = initialize(CUSTOMER_USER_ID);
        long before = reportTurns();

        JsonNode saved = call(session, "CreateDataEndpoint", "{\"question\":\"q\",\"sql\":\"select 1\"}");
        call(session, "ListDataEndpoints", "{}");

        assertThat(saved.path("isError").asBoolean()).as("이 test 의 범위에는 실행할 DB 소스가 없다").isTrue();
        assertThat(reportTurns()).isEqualTo(before + 1);
    }

    private long reportTurns() {
        return workflowRepository.findAll().stream()
                .filter(w -> CUSTOMER_USER_ID.equals(w.getUserId()))
                .filter(w -> WorkflowType.REPORT.equals(w.getWorkflowType()))
                .count();
    }

    @Test
    void aDataEndpointBelongsToItsCreator() throws Exception {
        String othersEndpoint = tx.execute(status -> {
            SavedSql row = savedSqlRepository.save(SavedSql.builder()
                    .userId(OTHER_USER_ID).universeId(1L).source(SavedSqlSource.ENDPOINT).build());
            return endpointStore.create(OTHER_USER_ID, "q", row.getBookmarkId()).endpointId();
        });

        JsonNode run = call(initialize(CUSTOMER_USER_ID), "CallDataEndpoint", "{\"endpointId\":\"" + othersEndpoint + "\"}");
        JsonNode delete = call(initialize(CUSTOMER_USER_ID), "DeleteDataEndpoint", "{\"endpointId\":\"" + othersEndpoint + "\"}");
        JsonNode mine = call(initialize(CUSTOMER_USER_ID), "ListDataEndpoints", "{}");
        JsonNode theirs = callAs(OTHER_USER_ID, initialize(OTHER_USER_ID), "ListDataEndpoints", "{}");

        assertThat(run.path("isError").asBoolean()).isTrue();
        assertThat(text(run)).contains("unknown endpointId");
        assertThat(delete.path("isError").asBoolean()).isTrue();
        assertThat(text(mine)).doesNotContain(othersEndpoint);
        assertThat(text(theirs)).contains(othersEndpoint);
    }

    private JsonNode call(String session, String tool, String argumentsJson) throws Exception {
        return callAs(CUSTOMER_USER_ID, session, tool, argumentsJson);
    }

    private JsonNode callAs(String userId, String session, String tool, String argumentsJson) throws Exception {
        return MAPPER.readTree(mockMvc.perform(post(REPORT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Mcp-Session-Id", session)
                        .header("Authorization", "Bearer " + tokenOf(userId, McpSurface.DATA))
                        .content(toolsCallBody(tool, argumentsJson)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).path("result");
    }

    private static String toolsCallBody(String tool, String argumentsJson) {
        return "{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"tools/call\",\"params\":{\"name\":\""
                + tool + "\",\"arguments\":" + argumentsJson + "}}";
    }

    private static String text(JsonNode result) {
        return result.path("content").path(0).path("text").asText();
    }

    private String tokenOf(String userId, McpSurface surface) {
        return oauth.firstPartyAccess(userId, surface, null);
    }

    private String initialize(String userId) throws Exception {
        return mockMvc.perform(post(REPORT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + tokenOf(userId, McpSurface.DATA))
                        .content(INIT_BODY))
                .andExpect(status().isOk())
                .andReturn().getResponse().getHeader("Mcp-Session-Id");
    }
}
