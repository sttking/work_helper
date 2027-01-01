package com.daquv.quvi.controller;

import com.daquv.quvi.QuviApplication;
import com.daquv.quvi.config.security.SessionAuthenticationStrategy;
import com.daquv.quvi.config.security.SessionUser;
import com.daquv.quvi.entity.ApiKey;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.fixture.ApiKeyFixtures;
import com.daquv.quvi.fixture.TestDatabases;
import com.daquv.quvi.repository.ApiKeyRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.auth.SignedKeyVerifier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static com.daquv.quvi.fixture.TestConstants.API_KEY_VALUE;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Purpose: invariant — web_quvi 로그 ring 에 줄을 쓰는 push 경로는 web_quvi 가 안쪽 홉에 싣는 key 만 연다.
 * 로그인한 사용자의 session 으로도, REST 위임용으로 나간 다른 유효한 API key 로도 닿지 않는다 — 닿으면 그 주체가
 * getLog·Slow Log 가 web_quvi 의 줄로 읽는 것을 위조한다.
 * PUSH 로 등록되지 않은 source 로 미는 호출은 오류 본문(success=false)의 400 으로 거절된다 — 성공 본문을 실은 400 은
 * 본문을 보는 호출자와 status 를 보는 호출자가 서로 다르게 읽는다.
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
// McpServerBoundaryTest 형제들과 같은 설정·같은 DB 이름 — 컨텍스트를 새로 띄우지 않고 나눠 쓴다.
@TestPropertySource(properties = TestDatabases.OWN + "mcp-server-boundary" + TestDatabases.OPTIONS)
class LogIngestAuthTest {

    private static final String INGEST = "/internal/logs/ingest";
    private static final String USER_ID = "log-ingest-user";
    private static final String BODY = "{\"sourceName\":\"web_quvi\",\"lines\":[]}";

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private SignedKeyVerifier signedKeyVerifier;

    @Autowired
    private ApiKeyRepository apiKeyRepository;

    @Autowired
    private UserRepository userRepository;

    @Value("${app.quvibot.hop-api-key}")
    private String hopKey;

    @BeforeEach
    void seed() {
        when(signedKeyVerifier.verify(anyString())).thenReturn(true);
        apiKeyRepository.save(ApiKeyFixtures.createApiKey());
        apiKeyRepository.save(ApiKey.builder().apiKey(hopKey).keyName("web-quvi-hop").build());
        // session 주인은 저장소에 있어야 한다 — 없으면 신원이 서지 않아 인가 판정 전에 401 로 끝난다.
        userRepository.save(user());
    }

    @Test
    void hopKeyReachesIt() throws Exception {
        mockMvc.perform(post(INGEST)
                        .header("Authorization", "Bearer " + hopKey)
                        .header("X-Quvi-User-Id", USER_ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(BODY))
                .andExpect(status().isOk());
    }

    @Test
    void delegationKeyDoesNotReachIt() throws Exception {
        mockMvc.perform(post(INGEST)
                        .header("Authorization", "Bearer " + API_KEY_VALUE)
                        .header("X-Quvi-User-Id", USER_ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sourceName\":\"web_quvi\",\"lines\":[\"forged\"]}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void signedInSessionDoesNotReachIt() throws Exception {
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(SessionAuthenticationStrategy.SESSION_USER_ATTRIBUTE,
                new SessionUser(USER_ID, userRepository.findLive(USER_ID).orElseThrow().getPasswordChangedAt()));

        mockMvc.perform(post(INGEST)
                        .session(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(BODY))
                .andExpect(status().isForbidden());
    }

    @Test
    void nonPushSourceIsRejectedWithErrorBody() throws Exception {
        mockMvc.perform(post(INGEST)
                        .header("Authorization", "Bearer " + hopKey)
                        .header("X-Quvi-User-Id", USER_ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sourceName\":\"quvi\",\"lines\":[\"forged\"]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false));
    }

    private static User user() {
        return User.builder().userId(USER_ID).userNm(USER_ID).build();
    }
}
