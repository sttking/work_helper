package com.daquv.quvi.controller;

import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.UserRoleRepository;
import com.daquv.quvi.QuviApplication;
import com.daquv.quvi.dto.mcpevent.McpEventCondition;
import com.daquv.quvi.dto.mcpevent.McpEventEntry;
import com.daquv.quvi.dto.mcpevent.McpEventSubscription;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.fixture.ApiKeyFixtures;
import com.daquv.quvi.fixture.TestDatabases;
import com.daquv.quvi.repository.ApiKeyRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.auth.SignedKeyVerifier;
import com.daquv.quvi.service.mcp.server.McpSurface;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthServer;
import com.daquv.quvi.service.mcpevent.McpEventStore;
import com.jayway.jsonpath.JsonPath;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Base64;
import java.util.List;

import static com.daquv.quvi.fixture.TestConstants.API_KEY_VALUE;
import static com.daquv.quvi.fixture.TestConstants.USER_ID;
import static com.daquv.quvi.fixture.TestConstants.USER_NAME;
import static com.daquv.quvi.fixture.TestConstants.USER_PASSWORD;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Purpose: boundary — 데이터 표면이 Events 확장({@code io.modelcontextprotocol/events})을 session 없는 revision 의 wire 로 낸다:
 * <ol>
 *   <li>{@code server/discover} 의 capabilities.extensions 에 확장이 서고, 옛 revision 의 {@code initialize} 에는 없다</li>
 *   <li>{@code events/list} 가 그 사람의 Universe 에서 켜진 조건만 name·description·delivery·inputSchema·payloadSchema 로 낸다</li>
 *   <li>{@code events/poll} 의 첫 호출(cursor null)은 "지금부터" — 알림 없이 cursor 를 주고, 구독은 그 사람의 것으로 선다</li>
 *   <li>{@code Mcp-Name} 이 없으면 {@code -32020}, 모르는 event 는 {@code -32023}(kind event), 틀린 인자는 {@code -32602}</li>
 *   <li>client 주소로의 webhook 은 기본 꺼짐이라 목록에 없고 {@code -32026} 로 거절된다, 없는 구독의 해지는 {@code -32023}</li>
 *   <li>승인되지 않은 조건과 꺼진 조건은 목록에 없다</li>
 *   <li>조건을 꺼도 있던 구독은 읽히고 기한이 늘어난다 — 새 구독만 {@code -32023}(kind event) 이다</li>
 *   <li>{@code events/stream} 은 SSE 로 열리고 첫 프레임이 {@code notifications/events/active} 다</li>
 * </ol>
 *
 * <p>컨텍스트는 {@link McpServerBoundaryTest} 와 같은 설정으로 띄워 캐시를 공유한다.
 *
 * Rule: MEV-I6, MEV-I7, MEV-I9, MEV-T1, MEV-T2, MEV-T3, MEV-T4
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
class McpServerEventsBoundaryTest {

    private static final String DATA = "/mcp/data";
    private static final String VERSION = "2026-07-28";
    private static final String SUBSCRIBER = "events-subscriber";
    private static final long UNIVERSE = 4242L;
    private static final String EVENT = "sales.daily_drop";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRoleRepository userRoleRepository;

    @MockBean
    private SignedKeyVerifier signedKeyVerifier;

    @Autowired
    private ApiKeyRepository apiKeyRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private McpOAuthServer oauth;

    @Autowired
    private McpEventStore store;

    @BeforeEach
    void seed() {
        when(signedKeyVerifier.verify(anyString())).thenReturn(true);
        apiKeyRepository.save(ApiKeyFixtures.createApiKey());
        userRepository.save(User.builder().userId(USER_ID).userPwd(UserFixtures.encodedPassword(passwordEncoder, USER_PASSWORD))
                .userNm(USER_NAME).build());
        UserFixtures.grant(userRoleRepository, USER_ID, UserFixtures.OPERATOR_ROLES);
        User subscriber = User.builder().userId(SUBSCRIBER).userPwd(UserFixtures.encodedPassword(passwordEncoder, USER_PASSWORD))
                .userNm("events subscriber").build();
        subscriber.assignUniverse(UNIVERSE);
        userRepository.save(subscriber);
        store.changeEntries(UNIVERSE, list -> {
            list.clear();
            list.add(entry("c1", EVENT, true, true));
            list.add(entry("c2", "inventory.off", false, true));
            list.add(entry("c3", "waiting.approval", false, false));
        });
    }

    @Test
    void discoverAdvertisesTheExtensionOnTheDataSurface() throws Exception {
        mockMvc.perform(data("server/discover", body("server/discover", null)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.capabilities.extensions['io.modelcontextprotocol/events']").exists());
    }

    @Test
    void listShowsTheEnabledConditionsOfThePersonsUniverse() throws Exception {
        mockMvc.perform(data("events/list", body("events/list", null)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.events.length()").value(1))
                .andExpect(jsonPath("$.result.events[0].name").value(EVENT))
                .andExpect(jsonPath("$.result.events[0].delivery[0]").value("poll"))
                .andExpect(jsonPath("$.result.events[0].delivery[1]").value("push"))
                .andExpect(jsonPath("$.result.events[0].delivery.length()").value(2))
                .andExpect(jsonPath("$.result.events[0].inputSchema.properties.threshold.type").value("number"))
                .andExpect(jsonPath("$.result.events[0].inputSchema.properties.threshold.default").value(20))
                .andExpect(jsonPath("$.result.events[0].payloadSchema.properties.rowCount.type").value("integer"))
                .andExpect(jsonPath("$.result.events[0].payloadSchema.properties.notices.properties.access.type").value("array"))
                .andExpect(jsonPath("$.result.events[0].payloadSchema.properties.accessRules.type").value("array"))
                .andExpect(jsonPath("$.result.resultType").value("complete"));
    }

    @Test
    void theFirstPollStartsFromNowAndTheSubscriptionIsThePersons() throws Exception {
        mockMvc.perform(data("events/poll", body("events/poll",
                        "\"name\":\"" + EVENT + "\",\"arguments\":{\"threshold\":15},\"cursor\":null"))
                        .header("Mcp-Name", EVENT))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.events.length()").value(0))
                .andExpect(jsonPath("$.result.cursor").isString())
                .andExpect(jsonPath("$.result.truncated").value(false))
                .andExpect(jsonPath("$.result.hasMore").value(false))
                .andExpect(jsonPath("$.result.nextPollMs").value(600000));
        List<McpEventSubscription> subs = store.subscriptions(UNIVERSE);
        assertThat(subs).hasSize(1);
        assertThat(subs.get(0).getUserId()).isEqualTo(SUBSCRIBER);
        assertThat(subs.get(0).getMode()).isEqualTo(McpEventSubscription.Mode.POLL);
        assertThat(subs.get(0).getArguments()).containsEntry("threshold", "15");
    }

    @Test
    void theWireRefusesWhatTheExtensionRefuses() throws Exception {
        mockMvc.perform(data("events/poll", body("events/poll", "\"name\":\"" + EVENT + "\",\"cursor\":null")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value(-32020));
        mockMvc.perform(data("events/poll", body("events/poll", "\"name\":\"nope\",\"cursor\":null"))
                        .header("Mcp-Name", "nope"))
                .andExpect(jsonPath("$.error.code").value(-32023))
                .andExpect(jsonPath("$.error.data.kind").value("event"));
        mockMvc.perform(data("events/poll", body("events/poll",
                        "\"name\":\"" + EVENT + "\",\"arguments\":{\"threshold\":\"many\"},\"cursor\":null"))
                        .header("Mcp-Name", EVENT))
                .andExpect(jsonPath("$.error.code").value(-32602));
        mockMvc.perform(data("events/poll", body("events/poll",
                        "\"name\":\"" + EVENT + "\",\"arguments\":{\"other\":1},\"cursor\":null"))
                        .header("Mcp-Name", EVENT))
                .andExpect(jsonPath("$.error.code").value(-32602));
    }

    @Test
    void turningAConditionOffKeepsItsSubscriptionsReadable() throws Exception {
        String cursor = JsonPath.read(mockMvc.perform(data("events/poll", body("events/poll",
                        "\"name\":\"" + EVENT + "\",\"arguments\":{\"threshold\":15},\"cursor\":null"))
                        .header("Mcp-Name", EVENT))
                .andReturn().getResponse().getContentAsString(), "$.result.cursor");
        String id = store.subscriptions(UNIVERSE).get(0).getId();
        Instant almostLapsed = Instant.now().plusSeconds(60);
        store.change(UNIVERSE, id, s -> s.setExpiresAt(almostLapsed));
        store.changeEntries(UNIVERSE, list -> list.stream().filter(e -> "c1".equals(e.getId())).forEach(e -> e.setEnabled(false)));

        mockMvc.perform(data("events/poll", body("events/poll",
                        "\"name\":\"" + EVENT + "\",\"arguments\":{\"threshold\":15},\"cursor\":\"" + cursor + "\""))
                        .header("Mcp-Name", EVENT))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.events.length()").value(0))
                .andExpect(jsonPath("$.result.truncated").value(false))
                .andExpect(jsonPath("$.result.cursor").value(cursor));
        assertThat(store.subscription(UNIVERSE, id).orElseThrow().getExpiresAt()).isAfter(almostLapsed.plusSeconds(3600));

        mockMvc.perform(data("events/poll", body("events/poll",
                        "\"name\":\"" + EVENT + "\",\"arguments\":{\"threshold\":30},\"cursor\":null"))
                        .header("Mcp-Name", EVENT))
                .andExpect(jsonPath("$.error.code").value(-32023))
                .andExpect(jsonPath("$.error.data.kind").value("event"));
        assertThat(store.subscriptions(UNIVERSE)).hasSize(1);
    }

    @Test
    void webhookDeliveryIsRefusedWhileItIsOff() throws Exception {
        String secret = "whsec_" + Base64.getEncoder().encodeToString(new byte[32]);
        mockMvc.perform(data("events/subscribe", body("events/subscribe", "\"name\":\"" + EVENT
                        + "\",\"delivery\":{\"mode\":\"webhook\",\"url\":\"https://hooks.example.com/x\",\"secret\":\""
                        + secret + "\"},\"cursor\":null")).header("Mcp-Name", EVENT))
                .andExpect(jsonPath("$.error.code").value(-32026))
                .andExpect(jsonPath("$.error.data.value").value("webhook"));
        mockMvc.perform(data("events/subscribe", body("events/subscribe", "\"name\":\"" + EVENT
                        + "\",\"delivery\":{\"mode\":\"push\"},\"cursor\":null")).header("Mcp-Name", EVENT))
                .andExpect(jsonPath("$.error.code").value(-32026))
                .andExpect(jsonPath("$.error.data.feature").value("deliveryMode"))
                .andExpect(jsonPath("$.error.data.value").value("webhook"));
        mockMvc.perform(data("events/unsubscribe", body("events/unsubscribe", "\"name\":\"" + EVENT
                        + "\",\"delivery\":{\"url\":\"https://hooks.example.com/x\"}")).header("Mcp-Name", EVENT))
                .andExpect(jsonPath("$.error.code").value(-32023))
                .andExpect(jsonPath("$.error.data.kind").value("subscription"));
    }

    @Test
    void streamOpensAsServerSentEventsAndSaysActiveFirst() throws Exception {
        MvcResult opened = mockMvc.perform(data("events/stream", body("events/stream",
                        "\"name\":\"" + EVENT + "\",\"cursor\":null")).header("Mcp-Name", EVENT))
                .andExpect(request().asyncStarted())
                .andReturn();
        assertThat(opened.getResponse().getContentAsString())
                .contains("notifications/events/active")
                .contains("io.modelcontextprotocol/subscriptionId");
    }

    @Test
    void theSessionRevisionHasNoEventMethods() throws Exception {
        String token = oauth.firstPartyAccess(SUBSCRIBER, McpSurface.DATA, null);
        String sessionId = mockMvc.perform(post(DATA).contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + token)
                        .content("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.capabilities.extensions['io.modelcontextprotocol/events']").doesNotExist())
                .andReturn().getResponse().getHeader("Mcp-Session-Id");
        mockMvc.perform(post(DATA).contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + token)
                        .header("Mcp-Session-Id", sessionId)
                        .content("{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"events/list\",\"params\":{}}"))
                .andExpect(jsonPath("$.error.code").value(-32601));
    }

    private MockHttpServletRequestBuilder data(String method, String body) {
        return post(DATA)
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "Bearer " + oauth.firstPartyAccess(SUBSCRIBER, McpSurface.DATA, null))
                .header("MCP-Protocol-Version", VERSION)
                .header("Mcp-Method", method)
                .content(body);
    }

    private static String body(String method, String params) {
        String meta = "\"_meta\":{\"io.modelcontextprotocol/protocolVersion\":\"" + VERSION + "\","
                + "\"io.modelcontextprotocol/clientCapabilities\":{}}";
        return "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"" + method + "\",\"params\":{"
                + (params == null ? meta : params + "," + meta) + "}}";
    }

    private static McpEventEntry entry(String id, String name, boolean enabled, boolean approved) {
        McpEventEntry e = new McpEventEntry();
        e.setId(id);
        e.setName(name);
        e.setEnabled(enabled);
        McpEventEntry.Revision r = new McpEventEntry.Revision();
        r.setRevision(1);
        r.setKind(McpEventEntry.Kind.REGISTER);
        r.setStatus(approved ? McpEventEntry.Status.ACTIVE : McpEventEntry.Status.PENDING);
        r.setDefinition(definition());
        r.setRequestedBy(USER_ID);
        e.getRevisions().add(r);
        if (approved) e.setActive(definition());
        return e;
    }

    private static McpEventCondition definition() {
        McpEventCondition c = new McpEventCondition();
        c.setDescription("Daily sales fell below the 7-day average");
        c.setSql("SELECT store_code FROM v_sales WHERE drop_pct > :threshold");
        c.setParameters(List.of(new McpEventCondition.Parameter("threshold", McpEventCondition.ParameterType.NUMBER,
                "Drop in percent", "20")));
        c.setEveryMinutes(10);
        c.setNotifyOn(McpEventCondition.Notify.BECOMES_MET);
        c.setPayload(McpEventCondition.Payload.COUNT);
        c.setEnabled(true);
        return c;
    }
}
