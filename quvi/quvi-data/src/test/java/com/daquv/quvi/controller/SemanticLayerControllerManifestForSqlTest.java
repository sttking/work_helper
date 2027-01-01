package com.daquv.quvi.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.daquv.quvi.dto.sl.ManifestForSqlRequest;
import com.daquv.quvi.dto.sl.ManifestForSqlResponse;
import com.daquv.quvi.dto.sl.SemanticScope;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.GlobalExceptionHandler;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.service.sl.ManifestForSqlService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Purpose: boundary — {@code POST /semantic-layer/manifest-for-sql} 의 HTTP 계약: (1) {@code @NotBlank}
 *          요청 검증 → 400 + ErrorResponse, (2) 인증 user 의 userId 가 service 로 전달되고 결과가
 *          {@code SuccessResponse} envelope 으로 래핑되어 200.
 *
 *          <p>matcher-level authz(/semantic-layer/** = admin 이상)는 {@code AdminCurationScopeAuthzTest}
 *          가 SecurityConfig 위에서 별도로 잠근다 — 본 테스트는 standalone MockMvc(security filter chain
 *          미경유)라 컨트롤러 계약만 본다. {@code AuthContext} 는 standalone 이 SecurityContext 를
 *          reset 하지 않으므로 {@link UserFixtures#setAuthentication} 로 직접 세팅한다.
 */
class SemanticLayerControllerManifestForSqlTest {

    private final ManifestForSqlService manifestForSqlService = mock(ManifestForSqlService.class);
    private final ObjectMapper objectMapper = JsonMappers.DEFAULT;
    private MockMvc mockMvc;
    private User authedUser;

    @BeforeEach
    void setUp() {
        // @RequiredArgsConstructor 순서: manifestForSqlService 만 의미 있고 나머지 의존성은 본 엔드포인트에서 미사용.
        // scopeGuard 도 null 이다 — 이 엔드포인트는 스코프를 요청이 아니라 인증 신원에서 유도해서
        // 범위 게이트를 안 거치는 유일한 표면이다(UniverseScopeGuardCoverageTest 의 allow-list 참조).
        // 여기 null 이 NPE 로 터지면 그 사실이 깨졌다는 신호다.
        SemanticLayerController controller = new SemanticLayerController(
                null, null, null, null, null, null, null, null, manifestForSqlService, null, null, null, null, null, null);
        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
        authedUser = UserFixtures.createAdminUser();
        UserFixtures.setAuthentication(authedUser, UserFixtures.OPERATOR_ROLES);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("유효 요청: 인증 userId 가 service 로 전달되고 결과가 SuccessResponse 로 래핑되어 200")
    void validRequest_forwardsAuthUserId_andWrapsInSuccessResponse() throws Exception {
        // Given — service 는 인증된 userId 로 호출될 때만 매칭(eq) → auth 경로를 behavior 로 잠근다.
        ManifestForSqlResponse response = ManifestForSqlResponse.builder()
                .scope("MINIMAL")
                .versionId(42L)
                .parsed(true)
                .matchedTables(List.of("Orders"))
                .unresolvedTables(List.of())
                .manifest(Map.of("semantic_tables", List.of(), "expressions", List.of(),
                        "join_graph", Map.of("edges", List.of()), "saved_queries", List.of()))
                .catalogSummary(null)
                .build();
        when(manifestForSqlService.build(eq(authedUser.getUserId()), any(ManifestForSqlRequest.class)))
                .thenReturn(response);

        String body = objectMapper.writeValueAsString(
                new ManifestForSqlRequest("SELECT 1 FROM orders", SemanticScope.MINIMAL));

        // When / Then
        mockMvc.perform(post("/semantic-layer/manifest-for-sql")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.scope").value("MINIMAL"))
                .andExpect(jsonPath("$.data.parsed").value(true))
                .andExpect(jsonPath("$.data.matchedTables[0]").value("Orders"));
    }

    @Test
    @DisplayName("빈 sql(@NotBlank 위반)은 400 + ErrorResponse")
    void blankSql_returns400() throws Exception {
        String body = objectMapper.writeValueAsString(
                new ManifestForSqlRequest("   ", SemanticScope.MINIMAL));

        mockMvc.perform(post("/semantic-layer/manifest-for-sql")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.message").exists());
    }
}
