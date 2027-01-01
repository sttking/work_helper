package com.daquv.quvi.controller;

import com.daquv.quvi.QuviApplication;
import com.daquv.quvi.fixture.TestDatabases;
import com.daquv.quvi.service.auth.SignedKeyVerifier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.availability.AvailabilityChangeEvent;
import org.springframework.boot.availability.ReadinessState;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Purpose: incident — 2026-10-14: 업그레이드 기동 이관이 도는 동안 요청이 들어와 main 의 Eval Case 가 0건으로 보였고,
 * 그때 만든 branch 를 merge 하면 Eval Case 가 지워졌다. 기동 이관이 끝나기 전(readiness 가 트래픽을 받지 않는 동안)에 온
 * 요청은 503 과 {@code Retry-After} 로 돌려보내지고, 받기 시작하면 평소대로 지나간다.
 *
 * Rule: DEP-D13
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
class StartupMigrationGateTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ApplicationContext context;

    @MockBean
    private SignedKeyVerifier signedKeyVerifier;

    @Test
    void requestsAreTurnedAwayUntilTrafficIsAccepted() throws Exception {
        AvailabilityChangeEvent.publish(context, ReadinessState.REFUSING_TRAFFIC);
        try {
            mockMvc.perform(get("/semantic-layer/versions").param("universeId", "1"))
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(header().exists(HttpHeaders.RETRY_AFTER));
        } finally {
            AvailabilityChangeEvent.publish(context, ReadinessState.ACCEPTING_TRAFFIC);
        }

        // 문을 지나 인증 단계에 닿는다 — 익명이라 401.
        mockMvc.perform(get("/semantic-layer/versions").param("universeId", "1"))
                .andExpect(status().isUnauthorized());
    }
}
