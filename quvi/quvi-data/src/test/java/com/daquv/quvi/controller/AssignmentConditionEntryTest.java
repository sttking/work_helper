package com.daquv.quvi.controller;

import com.daquv.quvi.QuviApplication;
import com.daquv.quvi.config.security.SessionAuthenticationStrategy;
import com.daquv.quvi.config.security.SessionUser;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.fixture.ApiKeyFixtures;
import com.daquv.quvi.fixture.TestDatabases;
import com.daquv.quvi.repository.ApiKeyRepository;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.repository.UserRoleRepository;
import com.daquv.quvi.service.auth.SignedKeyVerifier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static com.daquv.quvi.fixture.TestConstants.API_KEY_VALUE;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Purpose: invariant — Assignment Condition 판정은 신원과 Request Attribute 를 같은 주체가 세운 경로에서만
 * 건다. API key 로 선 호출은 등급이 customer 여도 닿고(login 배정의 주 대상이 customer 다), session 으로
 * 선 호출은 등급이 무엇이든 닿지 않는다(session 주인은 Request Attribute header 를 스스로 적을 수 있다).
 *
 * Rule: UNI-I15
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
class AssignmentConditionEntryTest {

    private static final String REASSIGN = "/universes/reassign-by-attributes";
    private static final String CUSTOMER_ID = "assign-customer";
    private static final String ADMIN_ID = "assign-admin";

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

    @BeforeEach
    void seed() {
        when(signedKeyVerifier.verify(anyString())).thenReturn(true);
        apiKeyRepository.save(ApiKeyFixtures.createApiKey());
        userRepository.save(user(CUSTOMER_ID));
        // session 주인은 저장소에 있어야 한다 — 없으면 신원이 서지 않아 역할 판정 전에 401 로 끝난다.
        userRepository.save(user(ADMIN_ID));
        UserFixtures.grant(userRoleRepository, ADMIN_ID, UserFixtures.OPERATOR_ROLES);
    }

    @Test
    void customerArrivingThroughTheApiKeyReachesIt() throws Exception {
        mockMvc.perform(post(REASSIGN)
                        .header("Authorization", "Bearer " + API_KEY_VALUE)
                        .header("X-Quvi-User-Id", CUSTOMER_ID))
                .andExpect(status().isOk());
    }

    @Test
    void customerSessionDoesNotReachIt() throws Exception {
        mockMvc.perform(post(REASSIGN).session(sessionOf(CUSTOMER_ID)))
                .andExpect(status().isForbidden());
    }

    @Test
    void adminSessionDoesNotReachItEither() throws Exception {
        mockMvc.perform(post(REASSIGN).session(sessionOf(ADMIN_ID)))
                .andExpect(status().isForbidden());
    }

    private MockHttpSession sessionOf(String userId) {
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(SessionAuthenticationStrategy.SESSION_USER_ATTRIBUTE,
                new SessionUser(userId, userRepository.findLive(userId).orElseThrow().getPasswordChangedAt()));
        return session;
    }

    private static User user(String userId) {
        return User.builder().userId(userId).userNm(userId).build();
    }
}
