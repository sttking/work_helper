package com.daquv.quvi.controller;

import com.daquv.quvi.QuviApplication;
import com.daquv.quvi.config.bootstrap.SeedLoader;
import com.daquv.quvi.entity.AgentCustomContext;
import com.daquv.quvi.entity.AgentCustomContextKind;
import com.daquv.quvi.entity.AgentCustomContextOwnerType;
import com.daquv.quvi.entity.AgentCustomContextStatus;
import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.StarterQuestion;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.fixture.ApiKeyFixtures;
import com.daquv.quvi.fixture.McpPersonTokens;
import com.daquv.quvi.fixture.TestDatabases;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.AgentCustomContextRepository;
import com.daquv.quvi.repository.ApiKeyRepository;
import com.daquv.quvi.repository.StarterQuestionRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.repository.UserRoleRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.agentcustomcontext.CustomContextScope;
import com.daquv.quvi.service.agentcustomcontext.CustomContextScopes;
import com.daquv.quvi.service.auth.SignedKeyVerifier;
import com.daquv.quvi.service.mcp.server.McpSurface;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthServer;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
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

import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.Map;

import static com.daquv.quvi.fixture.TestConstants.USER_PASSWORD;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Purpose: invariant — what an MCP client receives as context ({@code initialize} instructions, prompts/list and
 * prompts/get, the {@code skill://} resources) is the Universe's Semantic Context, its Starter Questions, the branch
 * prompt and the product's procedures. Rows a person owns change none of it, wherever they are placed.
 *
 * Rule: MSF-IC1, MSF-IC5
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
class McpServesTheSameContextWhateverPeopleOwnTest {

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;
    private static final String USER_ID = "same-context-user";
    private static final long UNIVERSE = 7_267_001L;
    private static final String QUESTION = "Sales by month this year";
    private static final String MEMORY_HEAD =
            "What this deployment's Semantic Layer asks agents that answer from it to follow:";

    @Autowired
    private MockMvc mockMvc;
    @MockBean
    private SignedKeyVerifier signedKeyVerifier;
    @Autowired
    private ApiKeyRepository apiKeyRepository;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private UserRoleRepository userRoleRepository;
    @Autowired
    private PasswordEncoder passwordEncoder;
    @Autowired
    private StarterQuestionRepository starterQuestionRepository;
    @Autowired
    private McpOAuthServer oauth;
    @Autowired
    private SlVersionService slVersionService;
    @Autowired
    private SeedLoader seedLoader;
    @Autowired
    private AgentCustomContextRepository customContexts;
    @Autowired
    private CustomContextScopes scopes;
    @Autowired
    private TextStoreService texts;

    private int nextId = 1;

    @BeforeEach
    void seed() {
        when(signedKeyVerifier.verify(anyString())).thenReturn(true);
        apiKeyRepository.save(ApiKeyFixtures.createApiKey());
        User user = User.builder().userId(USER_ID).userNm("same context user")
                .userPwd(UserFixtures.encodedPassword(passwordEncoder, USER_PASSWORD)).build();
        user.assignUniverse(UNIVERSE);
        userRepository.save(user);
        UserFixtures.grant(userRoleRepository, USER_ID, UserFixtures.OPERATOR_ROLES);
        Long main = slVersionService.createVersionForUniverse(UNIVERSE, "init").getVersionId();
        seedLoader.seedInto(main);
        starterQuestionRepository.save(StarterQuestion.builder().universeId(UNIVERSE).question(QUESTION).sortOrder(0)
                .build());
        universeItem(main, AgentCustomContextKind.MEMORY, "Units", null, "UNIVERSE-RULE");
        universeItem(main, AgentCustomContextKind.SKILL, "Closing procedure", "When a closing is asked",
                "UNIVERSE-STEPS");
    }

    @ParameterizedTest
    @EnumSource(value = McpSurface.class, names = {"ONE", "DATA"})
    void rowsAPersonOwnsChangeNothingAClientReceives(McpSurface surface) throws Exception {
        Map<String, JsonNode> without = received(surface);

        for (String[] at : new String[][] {{"NL2SQL", "SCHEMA_LINKING,SQL_AGENT,LABEL"}, {"ORCHESTRATOR", "ORCHESTRATOR"},
                {"NL2SQL", "SQL_AGENT,ORCHESTRATOR"}, {null, null}}) {
            personalItem(AgentCustomContextKind.MEMORY, "Own memory " + at[1], null, at);
            personalItem(AgentCustomContextKind.SKILL, "Own skill " + at[1], "When asked", at);
        }

        assertThat(received(surface)).isEqualTo(without);
        assertThat(without.toString()).doesNotContain("PERSONAL-TEXT");
    }

    @ParameterizedTest
    @EnumSource(value = McpSurface.class, names = {"ONE", "DATA"})
    void theThreeDoorsServeTheUniversesContext(McpSurface surface) throws Exception {
        personalItem(AgentCustomContextKind.MEMORY, "Own memory", null, new String[] {"NL2SQL", "SQL_AGENT"});

        Map<String, JsonNode> got = received(surface);

        String instructions = got.get("initialize").path("instructions").asText();
        assertThat(instructions).contains("account `" + USER_ID + "`", MEMORY_HEAD);
        assertThat(instructions.substring(instructions.indexOf(MEMORY_HEAD))).contains("UNIVERSE-RULE");

        JsonNode prompts = got.get("prompts/list").path("prompts");
        assertThat(prompts).extracting(p -> p.path("name").asText()).hasSize(2).contains("branch");
        assertThat(got.get("prompts/get branch").toString()).contains("main");
        assertThat(prompts).extracting(p -> p.path("title").asText()).contains(QUESTION);
        assertThat(got.entrySet()).filteredOn(e -> e.getKey().startsWith("prompts/get starter-"))
                .singleElement().satisfies(e -> assertThat(e.getValue().path("messages").get(0).path("content")
                        .path("text").asText()).isEqualTo(QUESTION));

        assertThat(got.get("skills/list").path("skills")).extracting(s -> s.path("uri").asText())
                .contains("skill://closing-procedure/SKILL.md", "skill://data-analysis-and-forecasting/SKILL.md");
        assertThat(got.get("resources/read skill://closing-procedure/SKILL.md").path("contents").get(0).path("text")
                .asText()).contains("name: closing-procedure", "description: \"When a closing is asked\"",
                "# Closing procedure", "UNIVERSE-STEPS");
    }

    private void universeItem(Long versionId, AgentCustomContextKind kind, String title, String when, String body) {
        AgentCustomContext saved = customContexts.saveAndFlush(AgentCustomContext.builder().versionId(versionId)
                .ownerType(AgentCustomContextOwnerType.UNIVERSE)
                .ownerKey(AgentCustomContextOwnerType.UNIVERSE_OWNER_KEY).kind(kind).title(title).description(when)
                .priority(0).status(AgentCustomContextStatus.ACTIVE).build());
        scopes.setForVersion(versionId, title,
                new CustomContextScope(EnumSet.of(AgentType.NL2SQL), EnumSet.of(NodeType.SQL_AGENT)));
        texts.write(TextStoreEntityType.AGENT_CUSTOM_CONTEXT, String.valueOf(saved.getId()), "body", body);
    }

    private void personalItem(AgentCustomContextKind kind, String title, String when, String[] at) {
        AgentCustomContext saved = customContexts.saveAndFlush(AgentCustomContext.builder()
                .ownerType(AgentCustomContextOwnerType.USER).ownerKey(USER_ID).kind(kind).title(title).description(when)
                .priority(0).status(AgentCustomContextStatus.ACTIVE).build());
        customContexts.place(saved.getId(), at[0], at[1]);
        texts.write(TextStoreEntityType.AGENT_CUSTOM_CONTEXT, String.valueOf(saved.getId()), "body", "PERSONAL-TEXT");
    }

    // 연결을 새로 열어 받는 것 전부 — instructions, prompt 마다의 본문, skill:// 자원마다의 본문.
    private Map<String, JsonNode> received(McpSurface surface) throws Exception {
        String token = McpPersonTokens.of(oauth, USER_ID, oauth.resourceOf(surface));
        MvcResult opened = call(surface, token, null, "initialize",
                "{\"protocolVersion\":\"2025-06-18\",\"capabilities\":{}}");
        String session = opened.getResponse().getHeader("Mcp-Session-Id");
        Map<String, JsonNode> out = new LinkedHashMap<>();
        out.put("initialize", result(opened));
        for (String list : new String[] {"prompts/list", "skills/list", "resources/list"}) {
            out.put(list, result(call(surface, token, session, list, "{}")));
        }
        for (JsonNode p : out.get("prompts/list").path("prompts")) {
            String name = p.path("name").asText();
            out.put("prompts/get " + name,
                    result(call(surface, token, session, "prompts/get", "{\"name\":\"" + name + "\"}")));
        }
        for (JsonNode s : out.get("skills/list").path("skills")) {
            String uri = s.path("uri").asText();
            out.put("resources/read " + uri,
                    result(call(surface, token, session, "resources/read", "{\"uri\":\"" + uri + "\"}")));
        }
        return out;
    }

    private MvcResult call(McpSurface surface, String token, String session, String method, String params)
            throws Exception {
        var request = post(surface == McpSurface.DATA ? "/mcp/data" : "/mcp").contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "Bearer " + token).header("MCP-Protocol-Version", "2025-06-18")
                .content("{\"jsonrpc\":\"2.0\",\"id\":" + nextId++ + ",\"method\":\"" + method + "\",\"params\":"
                        + params + "}");
        if (session != null) {
            request.header("Mcp-Session-Id", session);
        }
        return mockMvc.perform(request).andExpect(status().isOk()).andReturn();
    }

    private static JsonNode result(MvcResult answered) throws Exception {
        JsonNode body = MAPPER.readTree(answered.getResponse().getContentAsString());
        assertThat(body.has("result")).as(body.toString()).isTrue();
        return body.path("result");
    }
}
