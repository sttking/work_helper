package com.daquv.quvi.controller;

import com.daquv.quvi.QuviApplication;
import com.daquv.quvi.dto.audit.AuditLogCondition;
import com.daquv.quvi.entity.ApiKey;
import com.daquv.quvi.entity.AuditLog;
import com.daquv.quvi.fixture.TestDatabases;
import com.daquv.quvi.repository.ApiKeyRepository;
import com.daquv.quvi.repository.AuditLogQueryRepository;
import com.daquv.quvi.repository.AuditLogRepository;
import com.daquv.quvi.service.audit.AuditActionKind;
import com.daquv.quvi.service.auth.SignedKeyVerifier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Purpose: invariant — 앞단이 끝낸 session 은 나간 사람의 이름으로 logout 한 줄이 되고, 대상 자리에서 사람이
 * 나간 것과 만료된 것이 갈린다. 공통 입구가 같은 호출을 한 줄 더 남기지 않고, API key 가 없는 호출은 막힌 한 줄로 남는다.
 *
 * Rule: AU-I8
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
class LogoutRecordTest {

    private static final String LOGOUT_RECORD = "/api/auth/logout-record";

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private SignedKeyVerifier signedKeyVerifier;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @Autowired
    private AuditLogQueryRepository auditLogQueryRepository;

    @Autowired
    private ApiKeyRepository apiKeyRepository;

    @Test
    void aLogoutIsRecordedOnceUnderTheNameOfThePersonWhoLeft() throws Exception {
        String key = issuedKey();
        String userId = "audit-" + UUID.randomUUID();

        logout("Bearer " + key, userId, "user").andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        List<AuditLog> rows = rowsOf(userId);
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).getAction()).isEqualTo("logout");
        assertThat(rows.get(0).getTarget()).isEqualTo("user");
        assertThat(rows.get(0).isAllowed()).isTrue();
        assertThat(AuditActionKind.of(rows.get(0).getAction(), null)).isEqualTo(AuditActionKind.LOGIN);
        assertThat(auditLogQueryRepository.find(
                new AuditLogCondition(null, null, null, null, null, null, "POST " + LOGOUT_RECORD), 0, 10).total())
                .as("입구가 같은 호출을 한 줄 더 남기면 한 조작이 두 줄이 된다")
                .isZero();
    }

    @Test
    void anExpiredSessionIsTellableFromALogout() throws Exception {
        String key = issuedKey();
        String userId = "audit-" + UUID.randomUUID();

        logout("Bearer " + key, userId, "timeout").andExpect(status().isOk());

        assertThat(rowsOf(userId)).singleElement()
                .satisfies(row -> assertThat(row.getTarget()).isEqualTo("timeout"));
    }

    @Test
    void aCallWithoutTheKeyLeavesOneBlockedLine() throws Exception {
        String userId = "audit-" + UUID.randomUUID();

        logout(null, userId, "user").andExpect(status().isUnauthorized());

        assertThat(rowsOf(userId)).singleElement()
                .satisfies(row -> assertThat(row.isAllowed()).isFalse());
    }

    private ResultActions logout(String authorization, String userId, String ending) throws Exception {
        var request = post(LOGOUT_RECORD)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"userId\":\"" + userId + "\",\"ending\":\"" + ending + "\"}");
        if (authorization != null) {
            request.header("Authorization", authorization);
        }
        return mockMvc.perform(request);
    }

    private String issuedKey() {
        String key = "audit-key-" + UUID.randomUUID();
        apiKeyRepository.save(ApiKey.builder().apiKey(key).keyName("logout-record-test").build());
        when(signedKeyVerifier.verify(any())).thenReturn(true);
        return key;
    }

    private List<AuditLog> rowsOf(String actor) {
        return auditLogRepository.findByActorOrderByLoggedAtDescAuditLogIdDesc(actor, PageRequest.of(0, 10))
                .getContent();
    }
}
