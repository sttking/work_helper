package com.daquv.quvi.controller;

import com.daquv.quvi.QuviApplication;
import com.daquv.quvi.config.security.SessionAuthenticationStrategy;
import com.daquv.quvi.config.security.SessionUser;
import com.daquv.quvi.entity.AuditLog;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.fixture.ApiKeyFixtures;
import com.daquv.quvi.fixture.TestDatabases;
import com.daquv.quvi.repository.ApiKeyRepository;
import com.daquv.quvi.repository.AuditLogRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.auth.SignedKeyVerifier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.data.domain.PageRequest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

import static com.daquv.quvi.fixture.TestConstants.API_KEY_VALUE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Purpose: invariant — 공통 입구를 지나는 쓰기 요청은 통과한 것과 막힌 것 둘 다 Audit Log에 남는다.
 * 등급 floor(URL 매처)에서 막힌 것도, 핸들러의 등급 검사({@code @PreAuthorize})에서 막힌 것도 같은
 * 모양 — 허용=거짓, 사유=HTTP 403 — 이다. 핸들러가 자기 자리에서 남기는 경로(조건 배정)에 session 으로
 * 부른 사람이 인가에서 막혀도, 그 사람을 행위자로 같은 모양의 줄이 남는다 — 핸들러가 돌지 않아 다른 기록은 없다.
 * 앞단이 API key 로 불러 핸들러에 닿은 호출은 입구가 남기지 않는다 — 남기는 것은 핸들러다.
 *
 * Rule: AU-I2, AU-I4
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
class AuditLogRefusedWriteTest {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private SignedKeyVerifier signedKeyVerifier;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private ApiKeyRepository apiKeyRepository;

    @Test
    void writeRefusedByTheUrlGradeFloorIsRecorded() throws Exception {
        String customer = "audit-" + UUID.randomUUID();

        mockMvc.perform(post("/semantic-layer/tables/1").session(sessionOf(customer)))
                .andExpect(status().isForbidden());

        List<AuditLog> rows = rowsOf(customer);
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).isAllowed()).isFalse();
        assertThat(rows.get(0).getReason()).isEqualTo("HTTP 403");
    }

    @Test
    void writeRefusedByTheHandlerGradeCheckIsRecordedAsForbidden() throws Exception {
        String customer = "audit-" + UUID.randomUUID();

        mockMvc.perform(post("/users/someone/second-factor/reset").session(sessionOf(customer)))
                .andExpect(status().isForbidden());

        List<AuditLog> rows = rowsOf(customer);
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).isAllowed()).isFalse();
        assertThat(rows.get(0).getReason()).isEqualTo("HTTP 403");
    }

    @Test
    void sessionCallerRefusedAtAPathItsHandlerRecordsIsRecorded() throws Exception {
        String path = "/universes/reassign-by-attributes";
        String customer = "audit-" + UUID.randomUUID();

        mockMvc.perform(post(path).session(sessionOf(customer)))
                .andExpect(status().isForbidden());

        List<AuditLog> rows = rowsOf(customer);
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).getAction()).isEqualTo("POST " + path);
        assertThat(rows.get(0).isAllowed()).isFalse();
        assertThat(rows.get(0).getReason()).isEqualTo("HTTP 403");
    }

    @Test
    void frontEndCallReachingAPathItsHandlerRecordsLeavesNoEntranceLine() throws Exception {
        when(signedKeyVerifier.verify(anyString())).thenReturn(true);
        apiKeyRepository.save(ApiKeyFixtures.createApiKey());
        String customer = "audit-" + UUID.randomUUID();
        userRepository.save(User.builder().userId(customer).userNm(customer).build());

        // Assignment Condition 이 없어 핸들러도 남기지 않는다 — 줄이 있다면 입구가 남긴 것이다.
        mockMvc.perform(post("/universes/reassign-by-attributes")
                        .header("Authorization", "Bearer " + API_KEY_VALUE)
                        .header("X-Quvi-User-Id", customer))
                .andExpect(status().isOk());

        assertThat(rowsOf(customer)).isEmpty();
    }

    private List<AuditLog> rowsOf(String actor) {
        return auditLogRepository.findByActorOrderByLoggedAtDescAuditLogIdDesc(actor, PageRequest.of(0, 10))
                .getContent();
    }

    // session 주인은 저장소에 있어야 한다 — 지워진 사람의 session 은 신원이 서지 않아 401 이 된다.
    private MockHttpSession sessionOf(String userId) {
        User user = userRepository.save(User.builder()
                .userId(userId)
                .userNm(userId)
                .build());
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(SessionAuthenticationStrategy.SESSION_USER_ATTRIBUTE,
                new SessionUser(user.getUserId(), user.getPasswordChangedAt()));
        return session;
    }
}
