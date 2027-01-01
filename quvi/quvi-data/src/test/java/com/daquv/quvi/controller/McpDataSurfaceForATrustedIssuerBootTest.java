package com.daquv.quvi.controller;

import com.daquv.quvi.entity.UserRoleSource;
import com.daquv.quvi.entity.UserRole;
import static org.assertj.core.api.Assertions.tuple;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItems;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quvi.QuviApplication;
import com.daquv.quvi.client.egress.EgressHttpClient;
import com.daquv.quvi.config.security.McpOAuthAuthenticationStrategy;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.fixture.ApiKeyFixtures;
import com.daquv.quvi.fixture.TestDatabases;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.ApiKeyRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.repository.UserRoleRepository;
import com.daquv.quvi.service.auth.SignedKeyVerifier;
import com.daquv.quvi.service.mcp.server.McpSurface;
import com.daquv.quvi.service.mcp.server.oauth.McpExternalIssuer;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthServer;
import com.daquv.quvi.util.JsonMappers;

/**
 * Purpose: boundary — a deployment that keeps only quvi-data serves a person whose client brings a trusted issuer's
 * access token straight to {@code /mcp/data}, with no web_quvi in front: the session revision and the session-less one
 * both answer, a token for another audience or an unverified email does not, a person quvi-data does not have is refused and
 * not made, and the roles the issuer gave stay whatever claims a call carries.
 *
 * Rule: MSF-IA10
 */
// McpServerBoundaryTest 의 컨텍스트를 나눠 쓴다(SpringContextBudgetTest) — 발급자 설정을 부트 property 로 켜면 컨텍스트가 하나 더
// 뜨므로, 켠 발급자를 인증 전략에 끼우고 끝나면 되돌린다.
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
class McpDataSurfaceForATrustedIssuerBootTest {

    private static final String DATA = "/mcp/data";
    private static final String STATELESS = "2026-07-28";
    private static final String ISSUER = "https://auth.boot.example.com/realms/acme";
    private static final String KIM = "kim@boot.example.com";
    private static final String NEWCOMER = "new@boot.example.com";
    private static final String ACCESS_ADMIN = "boot-access-admin";

    private static KeyPair key;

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
    private McpOAuthServer oauth;

    @Autowired
    private McpOAuthAuthenticationStrategy strategy;

    private Object bootIssuer;

    @BeforeAll
    static void newKey() throws Exception {
        KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
        gen.initialize(2048);
        key = gen.generateKeyPair();
    }

    @BeforeEach
    void seed() throws Exception {
        bootIssuer = ReflectionTestUtils.getField(strategy, "externalIssuer");
        trustIssuer();
        when(signedKeyVerifier.verify(anyString())).thenReturn(true);
        apiKeyRepository.save(ApiKeyFixtures.createApiKey());
        userRepository.save(User.builder().userId(KIM).userNm("Kim").build());
        userRepository.save(User.builder().userId(ACCESS_ADMIN).userNm("admin").build());
        UserFixtures.grant(userRoleRepository, ACCESS_ADMIN, Set.of(QuviRole.ACCESS_ADMIN));
    }

    @AfterEach
    void restoreIssuer() {
        ReflectionTestUtils.setField(strategy, "externalIssuer", bootIssuer);
    }

    @Test
    void theSessionRevisionAnswersFromInitializeToAToolCall() throws Exception {
        String token = token(claims(KIM));
        String session = mockMvc.perform(post(DATA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + token)
                        .content(rpc("initialize", "{}")))
                .andExpect(status().isOk())
                .andReturn().getResponse().getHeader("Mcp-Session-Id");
        assertThat(session).isNotBlank();

        mockMvc.perform(post(DATA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + token)
                        .header("Mcp-Session-Id", session)
                        .content(rpc("tools/list", "{}")))
                .andExpect(status().isOk())
                // ExecuteSql 은 seed 가 심는 도구라 이 컨텍스트의 목록에는 없다.
                .andExpect(jsonPath("$.result.tools[*].name", hasItems("ListTables", "CallDataEndpoint")));

        mockMvc.perform(post(DATA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + token)
                        .header("Mcp-Session-Id", session)
                        .content(rpc("tools/call", "{\"name\":\"ListDataEndpoints\",\"arguments\":{}}")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.error").doesNotExist())
                .andExpect(jsonPath("$.result.isError").value(not(true)));
    }

    // quring 이 쓰는 revision — initialize 없이 매 호출이 token 하나로 선다.
    @Test
    void theSessionLessRevisionAnswersOnTheTokenAlone() throws Exception {
        callTool(token(claims(KIM)))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist("Mcp-Session-Id"))
                .andExpect(jsonPath("$.error").doesNotExist())
                .andExpect(jsonPath("$.result.isError").value(not(true)));
    }

    @Test
    void aTokenForAnotherAudienceOrAnUnverifiedEmailIsRefusedWithTheWayToSignIn() throws Exception {
        Map<String, Object> elsewhere = claims(KIM);
        elsewhere.put("aud", "https://other.example.com/mcp");
        Map<String, Object> unverified = claims(KIM);
        unverified.put("email_verified", false);

        for (Map<String, Object> refused : List.of(elsewhere, unverified)) {
            callTool(token(refused))
                    .andExpect(status().isUnauthorized())
                    .andExpect(header().string("WWW-Authenticate", containsString("resource_metadata")));
        }
    }

    // token 은 계정이 지닌 속성만 싣는다 — 그것으로 역할을 맞추면 발급자의 로그인이 준 IdP 역할을 호출마다 거둔다.
    @Test
    void theRolesTheIssuerGaveStayWhateverClaimsTheTokenCarries() throws Exception {
        UserFixtures.grant(userRoleRepository, KIM, Set.of(QuviRole.SL_EDITOR));
        userRoleRepository.saveAndFlush(UserRole.builder().userId(KIM).role(QuviRole.UNIVERSE_ADMIN)
                .source(UserRoleSource.IDP).grantedBy("idp").build());
        Map<String, Object> another = claims(KIM);
        another.put("groups", List.of("sales"));

        for (Map<String, Object> claims : List.of(claims(KIM), another)) {
            callTool(token(claims)).andExpect(status().isOk());
            assertThat(userRoleRepository.findByUserId(KIM)).extracting(UserRole::getRole, UserRole::getSource)
                    .containsExactlyInAnyOrder(tuple(QuviRole.SL_EDITOR, UserRoleSource.DIRECT),
                            tuple(QuviRole.UNIVERSE_ADMIN, UserRoleSource.IDP));
        }
    }

    @Test
    void aPersonQuviDataDoesNotHaveIsRefusedAndNotMade() throws Exception {
        callTool(token(claims(NEWCOMER))).andExpect(status().isUnauthorized());

        assertThat(userRepository.findLive(NEWCOMER)).isEmpty();
    }

    private ResultActions callTool(String token) throws Exception {
        return mockMvc.perform(post(DATA)
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "Bearer " + token)
                .header("MCP-Protocol-Version", STATELESS)
                .header("Mcp-Method", "tools/call")
                .header("Mcp-Name", "ListDataEndpoints")
                .content(rpc("tools/call", "{\"name\":\"ListDataEndpoints\",\"arguments\":{},\"_meta\":{"
                        + "\"io.modelcontextprotocol/protocolVersion\":\"" + STATELESS + "\","
                        + "\"io.modelcontextprotocol/clientCapabilities\":{\"elicitation\":{\"form\":{}}}}}")));
    }

    private void trustIssuer() throws Exception {
        EgressHttpClient egress = mock(EgressHttpClient.class);
        when(egress.getJson(any(), anyString(), anyMap(), anyLong())).thenReturn(jwks());
        ReflectionTestUtils.setField(strategy, "externalIssuer", new McpExternalIssuer(egress, oauth, ISSUER,
                ISSUER + "/certs", "email", "RS256"));
    }

    private Map<String, Object> claims(String email) {
        long now = Instant.now().getEpochSecond();
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("iss", ISSUER);
        claims.put("aud", List.of(oauth.resourceOf(McpSurface.DATA), "account"));
        claims.put("iat", now);
        claims.put("exp", now + 300);
        claims.put("jti", "boot-jti");
        claims.put("typ", "Bearer");
        claims.put("azp", "quring-quvi");
        claims.put("email", email);
        claims.put("email_verified", true);
        claims.put("name", "name of " + email);
        return claims;
    }

    private static String token(Map<String, Object> claims) throws Exception {
        String signed = b64(JsonMappers.DEFAULT.writeValueAsBytes(Map.of("alg", "RS256", "typ", "JWT", "kid", "boot")))
                + "." + b64(JsonMappers.DEFAULT.writeValueAsBytes(claims));
        Signature signature = Signature.getInstance("SHA256withRSA");
        signature.initSign(key.getPrivate());
        signature.update(signed.getBytes(StandardCharsets.US_ASCII));
        return signed + "." + b64(signature.sign());
    }

    private static String jwks() throws Exception {
        RSAPublicKey pub = (RSAPublicKey) key.getPublic();
        return JsonMappers.DEFAULT.writeValueAsString(Map.of("keys", List.of(Map.of("kty", "RSA", "use", "sig",
                "kid", "boot", "alg", "RS256", "n", b64(unsigned(pub.getModulus())),
                "e", b64(unsigned(pub.getPublicExponent()))))));
    }

    private static byte[] unsigned(BigInteger value) {
        byte[] bytes = value.toByteArray();
        return bytes[0] == 0 ? Arrays.copyOfRange(bytes, 1, bytes.length) : bytes;
    }

    private static String b64(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String rpc(String method, String params) {
        return "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"" + method + "\",\"params\":" + params + "}";
    }
}
