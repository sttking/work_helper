package com.daquv.quvi.controller;

import com.daquv.quvi.QuviApplication;
import com.daquv.quvi.fixture.TestDatabases;
import com.daquv.quvi.service.auth.SignedKeyVerifier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.availability.AvailabilityChangeEvent;
import org.springframework.boot.availability.LivenessState;
import org.springframework.boot.availability.ReadinessState;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static org.hamcrest.Matchers.emptyString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Purpose: boundary — 앞단·감시가 인증 없이 부르는 상태 경로. 살아 있음·준비·제품 version 을 GET 으로 답하고, 기동 이관
 *          중에는 준비만 503 이며(살아 있음과 version 은 열려 있다), 응답은 상태와 빌드 정보 외에 아무것도 싣지 않는다.
 *
 * Rule: DEP-D14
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
// StartupMigrationGateTest 와 같은 설정·같은 DB 이름 — 컨텍스트를 새로 띄우지 않고 나눠 쓴다.
@TestPropertySource(properties = TestDatabases.OWN + "mcp-server-boundary" + TestDatabases.OPTIONS)
class HealthEndpointsTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ApplicationContext context;

    @MockBean
    private SignedKeyVerifier signedKeyVerifier;

    @Test
    void anonymousCallerGetsLivenessReadinessAndVersion() throws Exception {
        mockMvc.perform(get("/health/live"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.version", not(emptyString())));
        mockMvc.perform(get("/health/ready"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
        mockMvc.perform(get("/version"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version", not(emptyString())));
    }

    @Test
    void responsesCarryNothingButStatusAndVersion() throws Exception {
        mockMvc.perform(get("/health/ready")).andExpect(jsonPath("$.*", hasSize(2)));
        mockMvc.perform(get("/health/live")).andExpect(jsonPath("$.*", hasSize(2)));
        // 테스트 빌드에는 커밋이 박히지 않아 License 없이 서비스하는 개발 빌드다.
        mockMvc.perform(get("/version")).andExpect(jsonPath("$.*", hasSize(2)))
                .andExpect(jsonPath("$.license.*", hasSize(1)))
                .andExpect(jsonPath("$.license.status").value("development"));
    }

    @Test
    void whileStartupMigrationRunsOnlyReadinessSaysNotYet() throws Exception {
        AvailabilityChangeEvent.publish(context, ReadinessState.REFUSING_TRAFFIC);
        try {
            mockMvc.perform(get("/health/ready"))
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.status").value("OUT_OF_SERVICE"))
                    .andExpect(jsonPath("$.*", hasSize(2)));
            mockMvc.perform(get("/health/live"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("UP"));
            mockMvc.perform(get("/version")).andExpect(status().isOk());
        } finally {
            AvailabilityChangeEvent.publish(context, ReadinessState.ACCEPTING_TRAFFIC);
        }
    }

    @Test
    void brokenLivenessIsReportedAsDown() throws Exception {
        AvailabilityChangeEvent.publish(context, LivenessState.BROKEN);
        try {
            mockMvc.perform(get("/health/live"))
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.status").value("DOWN"));
        } finally {
            AvailabilityChangeEvent.publish(context, LivenessState.CORRECT);
        }
    }
}
