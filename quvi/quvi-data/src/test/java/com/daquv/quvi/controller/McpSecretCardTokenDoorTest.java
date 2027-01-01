package com.daquv.quvi.controller;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.daquv.quvi.config.security.ApiKeyAuthenticationStrategy;
import com.daquv.quvi.config.security.ConsoleHopKey;
import com.daquv.quvi.config.security.McpOAuthAuthenticationStrategy;
import com.daquv.quvi.config.security.QuviAuthenticationFilter;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.config.security.SessionAuthenticationStrategy;
import com.daquv.quvi.config.security.SessionUser;
import com.daquv.quvi.dto.tool.ConfirmCardApplied;
import com.daquv.quvi.exception.GlobalExceptionHandler;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.service.auth.ApiKeyGuard;
import com.daquv.quvi.service.auth.SystemExpiry;
import com.daquv.quvi.service.mcp.server.McpSecretCard;
import com.daquv.quvi.service.mcp.server.McpServer;
import com.daquv.quvi.service.mcp.server.McpSessionStore;
import com.daquv.quvi.service.mcp.server.McpSurface;
import com.daquv.quvi.service.mcp.server.oauth.McpExternalIssuer;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthServer;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthTokens;
import com.daquv.quvi.service.sql.access.AttributeMappingService;
import com.daquv.quvi.service.sql.access.RequestAttributeContext;
import com.daquv.quvi.service.user.DeletedUserIdService;
import com.daquv.quvi.service.user.UserRoleService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Purpose: invariant — a secret card is opened at the MCP door's address {@code /mcp/data/secret-cards} by the person's own MCP
 * access token and by nothing else: the token names the person, while a delegation header (an API key with
 * {@code X-Quvi-User-Id}) and a login cookie name no one there. The door runs the same card code as the console path
 * ({@code /quvi-bot/secret-cards}), which keeps working for the hop key as before.
 *
 * Rule: MSF-C9, SEC-I8, SEC-I9
 */
class McpSecretCardTokenDoorTest {

    private static final String TOKEN = McpOAuthTokens.PREFIX + "payload.signature";
    private static final String CARD = "card-token";
    private static final String PASSWORD = "typed-pw-9f2c";

    private final McpOAuthServer oauth = mock(McpOAuthServer.class);
    private final UserRoleService roles = mock(UserRoleService.class);
    private final ApiKeyGuard apiKeys = mock(ApiKeyGuard.class);
    private final McpSecretCard secretCards = mock(McpSecretCard.class);
    private McpOAuthAuthenticationStrategy tokenStrategy;
    private ApiKeyAuthenticationStrategy apiKeyStrategy;
    private SessionAuthenticationStrategy sessionStrategy;
    private MockMvc door;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        McpExternalIssuer external = mock(McpExternalIssuer.class);
        tokenStrategy = new McpOAuthAuthenticationStrategy(oauth, external, mock(McpSessionStore.class), roles,
                mock(DeletedUserIdService.class), mock(AttributeMappingService.class), new SystemExpiry(""),
                mock(ObjectProvider.class));
        apiKeyStrategy = new ApiKeyAuthenticationStrategy(apiKeys, roles, mock(ConsoleHopKey.class));
        sessionStrategy = new SessionAuthenticationStrategy(roles);
        when(oauth.verifyAccess(TOKEN, McpSurface.ONE))
                .thenReturn(Optional.of(new McpOAuthServer.Access("user1", null)));
        when(roles.authenticationOf("user1")).thenReturn(Optional.of(new UsernamePasswordAuthenticationToken(
                new QuviUserDetails(UserFixtures.createUser("user1"), Set.of()), null, List.of())));
        when(secretCards.view(eq(CARD), eq("user1"))).thenReturn(Map.of("answered", false));
        when(secretCards.apply(eq(CARD), anyMap(), eq("user1"))).thenReturn(new ConfirmCardApplied(Map.of(), List.of()));
        door = MockMvcBuilders.standaloneSetup(new McpSecretCardController(secretCards))
                .setControllerAdvice(new GlobalExceptionHandler())
                .addFilters(new QuviAuthenticationFilter(List.of(tokenStrategy, apiKeyStrategy, sessionStrategy),
                        mock(AttributeMappingService.class)))
                .build();
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
        RequestAttributeContext.clear();
    }

    private static MockHttpServletRequest on(String method, String path) {
        MockHttpServletRequest request = new MockHttpServletRequest(method, path);
        request.setServletPath(path);
        return request;
    }

    @Test
    void theDoorIsOnTheForwardListSoNoDelegationHeaderStandsThere() {
        for (String path : List.of(McpServer.ENDPOINT_SECRET_CARDS, McpServer.ENDPOINT_SECRET_CARD_APPLY,
                McpServer.ENDPOINT_SECRET_CARD_CANCEL)) {
            MockHttpServletRequest request = on("POST", path);
            request.addHeader("Authorization", "Bearer a-delegating-api-key");
            request.addHeader("X-Quvi-User-Id", "user1");

            assertThat(McpServer.ENDPOINT_MATCHER.matches(request)).as(path).isTrue();
            assertThat(McpServer.surfaceOf(request)).as(path).contains(McpSurface.ONE);
            assertThat(apiKeyStrategy.authenticate(request)).as(path).isNull();
        }
        verifyNoInteractions(apiKeys);
        assertThat(McpServer.ENDPOINT_MATCHER.matches(on("POST", "/mcp/oauth/token"))).isFalse();
        assertThat(McpServer.ENDPOINT_MATCHER.matches(on("POST", "/mcp/data/secret-cards/other"))).isFalse();
    }

    @Test
    void aLoginCookieNamesNoOneAtTheDoor() {
        MockHttpServletRequest request = on("GET", McpServer.ENDPOINT_SECRET_CARDS);
        request.getSession(true).setAttribute(SessionAuthenticationStrategy.SESSION_USER_ATTRIBUTE,
                new SessionUser("user1"));

        assertThat(sessionStrategy.authenticate(request)).isNull();
        verifyNoInteractions(roles);
    }

    @Test
    void thePersonsAccessTokenOpensTheCardAsThatPerson() throws Exception {
        door.perform(get(McpServer.ENDPOINT_SECRET_CARDS).servletPath(McpServer.ENDPOINT_SECRET_CARDS)
                        .param("card", CARD).header("Authorization", "Bearer " + TOKEN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.answered").value(false));

        verify(secretCards).view(CARD, "user1");
    }

    @Test
    void theTypedSecretsGoToTheSameApplyAsTheConsolePathDoes() throws Exception {
        door.perform(post(McpServer.ENDPOINT_SECRET_CARD_APPLY).servletPath(McpServer.ENDPOINT_SECRET_CARD_APPLY)
                        .header("Authorization", "Bearer " + TOKEN).contentType("application/json")
                        .content("{\"card\":\"" + CARD + "\",\"secrets\":{\"dbUserPw\":\"" + PASSWORD + "\"}}"))
                .andExpect(status().isOk());

        verify(secretCards).apply(CARD, Map.of("dbUserPw", PASSWORD), "user1");
    }

    @Test
    void cancelIsPressedAtTheDoorToo() throws Exception {
        door.perform(post(McpServer.ENDPOINT_SECRET_CARD_CANCEL).servletPath(McpServer.ENDPOINT_SECRET_CARD_CANCEL)
                        .header("Authorization", "Bearer " + TOKEN).contentType("application/json")
                        .content("{\"card\":\"" + CARD + "\"}"))
                .andExpect(status().isOk());

        verify(secretCards).cancel(CARD, "user1");
    }

    @Test
    void aDelegatedCallerGetsNothingAtTheDoorAndTheCardIsNeverTouched() throws Exception {
        door.perform(get(McpServer.ENDPOINT_SECRET_CARDS).servletPath(McpServer.ENDPOINT_SECRET_CARDS)
                        .param("card", CARD).header("Authorization", "Bearer a-delegating-api-key")
                        .header("X-Quvi-User-Id", "user1"))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(secretCards);
    }

    @Test
    void aTokenThatDoesNotVerifyIsNobody() throws Exception {
        when(oauth.verifyAccess(TOKEN, McpSurface.ONE)).thenReturn(Optional.empty());

        door.perform(post(McpServer.ENDPOINT_SECRET_CARD_APPLY).servletPath(McpServer.ENDPOINT_SECRET_CARD_APPLY)
                        .header("Authorization", "Bearer " + TOKEN).contentType("application/json")
                        .content("{\"card\":\"" + CARD + "\",\"secrets\":{\"dbUserPw\":\"" + PASSWORD + "\"}}"))
                .andExpect(status().isUnauthorized());

        verify(secretCards, never()).apply(any(), any(), any());
    }

    @Test
    void theConsolePathStillAnswersTheCallerTheHopSetsUp() throws Exception {
        // 콘솔 길은 web_quvi 가 로그인한 사람을 실어 부른다 — 전략이 신원을 세운 뒤의 모양만 본다.
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                new QuviUserDetails(UserFixtures.createUser("user1"), Set.of()), null, List.of()));
        MockMvc console = MockMvcBuilders.standaloneSetup(new McpSecretCardController(secretCards))
                .setControllerAdvice(new GlobalExceptionHandler()).build();

        console.perform(get("/quvi-bot/secret-cards").param("card", CARD)).andExpect(status().isOk());

        verify(secretCards).view(CARD, "user1");
    }

    @Test
    void nobodyIsRefusedBeforeTheCardIsRead() throws Exception {
        MockHttpServletResponse response = door.perform(get("/quvi-bot/secret-cards").param("card", CARD))
                .andExpect(status().isUnauthorized()).andReturn().getResponse();

        assertThat(response.getContentAsString()).doesNotContain(CARD);
        verifyNoInteractions(secretCards);
    }
}
