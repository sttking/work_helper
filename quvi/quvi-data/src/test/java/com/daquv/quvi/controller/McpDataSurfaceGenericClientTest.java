package com.daquv.quvi.controller;

import com.daquv.quvi.QuviApplication;
import com.daquv.quvi.entity.StarterQuestion;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.fixture.ApiKeyFixtures;
import com.daquv.quvi.fixture.TestDatabases;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.ApiKeyRepository;
import com.daquv.quvi.repository.StarterQuestionRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.auth.SignedKeyVerifier;
import com.daquv.quvi.service.mcp.oauth.PkceUtil;
import com.daquv.quvi.service.mcp.server.McpDataResponseTool;
import com.daquv.quvi.service.mcp.server.McpSurface;
import com.daquv.quvi.service.mcp.server.McpToolRoles;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthServer;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;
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
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.daquv.quvi.fixture.TestConstants.USER_PASSWORD;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Purpose: boundary — an MCP client that knows nothing about QUVI attaches to the data surface the way any client does
 * (a person consents through OAuth, then plain JSON-RPC over HTTP: initialize, tools/list, prompts/list, prompts/get,
 *          skills/list, resources/read, tools/call) and finds there, by MCP's standard fields alone, what an agent needs to
 *          behave as QUVI's own agent does: hints on whether a tool writes, a declared output schema that the tool's
 *          structured result honours, which tools a screen may call, which arguments take SQL, the person's Starter
 *          Questions as prompts, and the data-side procedures as skills.
 *
 * <p>The context is the one {@link McpServerDataPlaneBoundaryTest} starts, so it adds no context variant.
 *
 * Rule: MSF-DC1, MSF-DC2, MSF-DC4, MSF-DC5, MSF-IC5, MSF-SC11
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
class McpDataSurfaceGenericClientTest {

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;
    private static final JsonSchemaFactory SCHEMAS = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012);
    private static final String DATA = "/mcp/data";
    private static final String REDIRECT = "http://127.0.0.1:33418/callback";
    private static final String USER_ID = "generic-client-user";
    private static final long UNIVERSE = 7_094_201L;
    private static final String FIRST_QUESTION = "Sales by month this year";
    private static final String SECOND_QUESTION = "Top five regions by orders";

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private SignedKeyVerifier signedKeyVerifier;

    @Autowired
    private ApiKeyRepository apiKeyRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private StarterQuestionRepository starterQuestionRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private McpOAuthServer oauth;

    private String token;
    private String session;
    private int nextId = 1;

    @BeforeEach
    void attach() throws Exception {
        when(signedKeyVerifier.verify(anyString())).thenReturn(true);
        apiKeyRepository.save(ApiKeyFixtures.createApiKey());
        User user = User.builder()
                .userId(USER_ID)
                .userPwd(UserFixtures.encodedPassword(passwordEncoder, USER_PASSWORD))
                .userNm("generic client user")
                .build();
        user.assignUniverse(UNIVERSE);
        userRepository.save(user);
        starterQuestionRepository.save(StarterQuestion.builder().universeId(UNIVERSE).question(FIRST_QUESTION)
                .sortOrder(0).build());
        starterQuestionRepository.save(StarterQuestion.builder().universeId(UNIVERSE).question(SECOND_QUESTION)
                .sortOrder(1).build());
        token = consentedToken();

        MvcResult opened = mockMvc.perform(post(DATA).contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + token)
                        .content(request("initialize", "{\"protocolVersion\":\"2025-06-18\",\"capabilities\":{},"
                                + "\"clientInfo\":{\"name\":\"generic-mcp-client\",\"version\":\"1.0\"}}")))
                .andExpect(status().isOk())
                .andReturn();
        session = opened.getResponse().getHeader("Mcp-Session-Id");
        JsonNode init = MAPPER.readTree(opened.getResponse().getContentAsString()).path("result");
        assertThat(init.path("capabilities").has("tools")).isTrue();
        assertThat(init.path("capabilities").has("prompts")).as("the data surface serves prompts").isTrue();
        assertThat(init.path("capabilities").path("extensions").has("io.modelcontextprotocol/skills")).isTrue();
        assertThat(init.path("instructions").asText())
                .contains("MakeDataResponse", "first M of N rows");
    }

    @Test
    void theToolListCarriesHintsSchemasVisibilityAndSqlArguments() throws Exception {
        Map<String, JsonNode> tools = tools();

        for (String read : List.of("ListTables", "MakeDataResponse", "ListDataEndpoints", "ReadDataEndpoint")) {
            assertThat(tools.get(read).path("annotations").path("readOnlyHint").asBoolean(false))
                    .as("%s is a read", read).isTrue();
        }
        // The one that may also run a saved write says so, which is what a client that asks before a write goes by.
        assertThat(tools.get("CallDataEndpoint").path("annotations").path("readOnlyHint").asBoolean(true)).isFalse();
        // The read takes what the call takes and answers in the same shape: a client moves its reads over by the name alone.
        assertThat(tools.get("ReadDataEndpoint").path("inputSchema")).isEqualTo(tools.get("CallDataEndpoint").path("inputSchema"));
        assertThat(tools.get("ReadDataEndpoint").path("outputSchema")).isEqualTo(tools.get("CallDataEndpoint").path("outputSchema"));
        assertThat(tools.get("CallDataEndpoint").path("description").asText()).contains("ReadDataEndpoint");
        for (String write : List.of("CreateDataEndpoint", "DeleteDataEndpoint")) {
            JsonNode hints = tools.get(write).path("annotations");
            assertThat(hints.path("readOnlyHint").isBoolean()).as(write).isTrue();
            assertThat(hints.path("readOnlyHint").asBoolean()).as("%s writes", write).isFalse();
            assertThat(hints.path("destructiveHint").isBoolean()).as(write).isTrue();
        }

        // 모델을 부르는 도구는 목록에 없다 — 그 outputSchema 를 기대할 client 도 없다.
        assertThat(tools).doesNotContainKeys("AskData", "GetAnswer", "CancelAnswer", "AddToAnswer", "GetResultPage");
        assertThat(tools.get("MakeDataResponse").path("outputSchema").path("required"))
                .extracting(JsonNode::asText).contains("text", "parts", "tables");
        assertThat(tools.get("MakeDataResponse").path("_meta").path("ui").path("resourceUri").asText())
                .isEqualTo(McpDataResponseTool.UI_URI);

        assertThat(tools.get("ListTables").path("_meta").path("ui").path("visibility"))
                .extracting(JsonNode::asText).containsExactly("model", "app");

        JsonNode tableSql = tools.get("MakeDataResponse").path("inputSchema").path("properties").path("tables")
                .path("items").path("properties").path("sql");
        assertThat(tableSql.path("contentMediaType").asText()).isEqualTo("application/sql");
        assertThat(tools.get("CreateDataEndpoint").path("inputSchema").path("properties").path("sql")
                .path("contentMediaType").asText()).isEqualTo("application/sql");
    }

    @Test
    void theInquiryPurposeSettingsAndChoiceAreMarkedByRoleInMetaAndOnlyTheToolsTheRoleCatalogNamesAre() throws Exception {
        Map<String, JsonNode> tools = tools();

        assertThat(tools.get("GetInquiryPurpose").path("_meta").path("com.daquv.quvi/role").asText())
                .isEqualTo("inquiry-purpose-policy");
        assertThat(tools.get("ChooseInquiryPurpose").path("_meta").path("com.daquv.quvi/role").asText())
                .isEqualTo("inquiry-purpose-choice");
        assertThat(tools.get("GetInquiryPurpose").path("_meta").path("ui").path("visibility"))
                .as("the role is beside the standard marks, not instead of them")
                .extracting(JsonNode::asText).containsExactly("app");
        // 자리 이름은 McpToolRoles 가 밝힌 도구에만, 그 도구의 자리 이름 그대로 붙는다 — 밝히지 않은 도구는 달지 않는다.
        assertThat(tools.values().stream().filter(t -> t.path("_meta").has("com.daquv.quvi/role"))
                .filter(t -> !t.path("_meta").path("com.daquv.quvi/role").asText()
                        .equals(McpToolRoles.of(t.path("name").asText())))
                .map(t -> t.path("name").asText()).toList()).isEmpty();
    }

    @Test
    void aStructuredResultHonoursTheSchemaItsToolDeclared() throws Exception {
        Map<String, JsonNode> tools = tools();

        // No Data Endpoint in this fixture: a call ends with a result or a tool error — either way what it carries
        // as structured content must pass the schema the list declared.
        for (String call : List.of(
                "{\"name\":\"ListDataEndpoints\",\"arguments\":{}}",
                "{\"name\":\"CallDataEndpoint\",\"arguments\":{\"endpointId\":\"no-such-endpoint\"}}",
                "{\"name\":\"ReadDataEndpoint\",\"arguments\":{\"endpointId\":\"no-such-endpoint\"}}")) {
            JsonNode params = MAPPER.readTree(call);
            JsonNode result = rpcResult("tools/call", call);
            JsonNode structured = result.get("structuredContent");
            if (!result.path("isError").asBoolean(false)) {
                assertThat(structured).as("a successful %s carries structured content", params.path("name")).isNotNull();
            }
            if (structured != null) {
                JsonNode schema = tools.get(params.path("name").asText()).path("outputSchema");
                assertThat(SCHEMAS.getSchema(schema).validate(structured)).as(structured.toString()).isEmpty();
            }
        }
    }

    @Test
    void thePersonsStarterQuestionsArePromptsAnyClientCanGet() throws Exception {
        JsonNode listed = rpcResult("prompts/list", "{}");
        List<String> titles = new ArrayList<>();
        listed.path("prompts").forEach(p -> titles.add(p.path("title").asText()));
        assertThat(titles).containsExactly(FIRST_QUESTION, SECOND_QUESTION);
        JsonNode first = listed.path("prompts").get(0);
        assertThat(first.has("arguments")).as("a Starter Question takes no argument").isFalse();

        JsonNode got = rpcResult("prompts/get", "{\"name\":\"" + first.path("name").asText() + "\"}");
        assertThat(got.path("messages").get(0).path("role").asText()).isEqualTo("user");
        assertThat(got.path("messages").get(0).path("content").path("text").asText()).isEqualTo(FIRST_QUESTION);

        JsonNode unknown = rpc("prompts/get", "{\"name\":\"starter-000000000000\"}");
        assertThat(unknown.path("error").path("code").asInt()).isEqualTo(-32602);
    }

    @Test
    void theDataSideProceduresAreSkills_withoutTheAgentSideTools() throws Exception {
        JsonNode listed = rpcResult("skills/list", "{}");
        Map<String, String> uris = new LinkedHashMap<>();
        listed.path("skills").forEach(s -> uris.put(s.path("frontmatter").path("name").asText(), s.path("uri").asText()));
        assertThat(uris).containsKeys("reports-and-charts", "data-analysis-and-forecasting");

        String report = rpcResult("resources/read", "{\"uri\":\"" + uris.get("reports-and-charts") + "\"}")
                .path("contents").get(0).path("text").asText();
        assertThat(report).contains("CreateDataEndpoint", "ReadDataEndpoint")
                .doesNotContain("OpenInCanvas", "LookAtCanvas", "WriteFile", "Bash");
    }

    private Map<String, JsonNode> tools() throws Exception {
        Map<String, JsonNode> byName = new LinkedHashMap<>();
        rpcResult("tools/list", "{}").path("tools").forEach(t -> byName.put(t.path("name").asText(), t));
        return byName;
    }

    private JsonNode rpcResult(String method, String params) throws Exception {
        JsonNode response = rpc(method, params);
        assertThat(response.has("result")).as(response.toString()).isTrue();
        return response.path("result");
    }

    private JsonNode rpc(String method, String params) throws Exception {
        String body = mockMvc.perform(post(DATA).contentType(MediaType.APPLICATION_JSON)
                        .header("Mcp-Session-Id", session)
                        .header("MCP-Protocol-Version", "2025-06-18")
                        .header("Authorization", "Bearer " + token)
                        .content(request(method, params)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return MAPPER.readTree(body);
    }

    private String request(String method, String params) {
        ObjectNode request = MAPPER.createObjectNode().put("jsonrpc", "2.0").put("id", nextId++).put("method", method);
        try {
            request.set("params", MAPPER.readTree(params));
        } catch (Exception e) {
            throw new IllegalArgumentException(params, e);
        }
        return request.toString();
    }

    // The client registers itself, the person consents, and the code becomes the access token — as any MCP client.
    private String consentedToken() {
        String clientId = (String) oauth.register(Map.of("client_name", "generic-mcp-client",
                "redirect_uris", List.of(REDIRECT))).get("client_id");
        String verifier = PkceUtil.newVerifier();
        Map<String, String> params = new LinkedHashMap<>();
        params.put("response_type", "code");
        params.put("client_id", clientId);
        params.put("redirect_uri", REDIRECT);
        params.put("code_challenge", PkceUtil.challengeS256(verifier));
        params.put("code_challenge_method", "S256");
        params.put("resource", oauth.resourceOf(McpSurface.DATA));
        params.put("state", "s");
        String code = oauth.issueCode(USER_ID, oauth.validateAuthorize(params), null);
        return oauth.token(Map.of("grant_type", "authorization_code", "client_id", clientId, "code", code,
                "redirect_uri", REDIRECT, "code_verifier", verifier), null).accessToken();
    }
}
