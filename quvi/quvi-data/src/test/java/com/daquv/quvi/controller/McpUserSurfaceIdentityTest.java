package com.daquv.quvi.controller;

import java.util.Set;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import com.daquv.quvi.config.security.McpOAuthAuthenticationStrategy;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.service.mcp.server.McpServer;
import com.daquv.quvi.service.mcp.server.McpServerStreamStore;
import com.daquv.quvi.service.mcp.server.McpSession;
import com.daquv.quvi.service.mcp.server.McpSessionStore;
import com.daquv.quvi.service.mcp.server.McpSurface;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthServer;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Purpose: incident — 2026-10-22 q-play 앱의 발견 단계가 token 없는 {@code ping} 의 200 때문에 "이 quvi-data 는 인가 서버가 없다"고
 * 오판했다. 문은 매 요청의 token 이 신원이라, 신원 없는 요청은 메서드와 무관하게 401 + {@code WWW-Authenticate} 여야
 * client 가 그 응답에서 authorization server 를 찾는다. 수신 스트림 GET 도 예외가 아니다 — session id 만 쥔 요청이 스트림을
 * 열지 못한다. session id 만 쥔 요청은 그 session 의 시계도 돌리지 못한다 — 돌리면 401 을 받으면서도 session 을 끝없이 살려 둔다.
 *
 * Rule: MSF-DC1, MSF-IA1, MSF-IA10, MSF-I11
 */
class McpUserSurfaceIdentityTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String CHALLENGE = "Bearer resource_metadata=\"https://quvi.example.com/prm\"";
    private static final String DATA_CHALLENGE = "Bearer resource_metadata=\"https://quvi.example.com/prm-data\"";

    private McpServerController controller;
    private McpSessionStore sessions;

    @BeforeEach
    void setUp() {
        McpOAuthServer oauth = mock(McpOAuthServer.class);
        when(oauth.challengeOf(McpSurface.ONE)).thenReturn(CHALLENGE);
        when(oauth.challengeOf(McpSurface.DATA)).thenReturn(DATA_CHALLENGE);
        sessions = new McpSessionStore(new McpServerStreamStore(false, 60_000L, 3_600_000L, 0L), 3600L);
        controller = McpServerControllerBuilder.controller().oauthServer(oauth).sessionStore(sessions).build();
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void everyMethodWithoutAnIdentityIsUnauthorized_andPointsAtTheAuthorizationServer() throws Exception {
        for (String method : List.of("ping", "notifications/initialized", "tools/list")) {
            ResponseEntity<?> response = controller.door(rpc(method), request());

            assertThat(response.getStatusCode()).as(method).isEqualTo(HttpStatus.UNAUTHORIZED);
            assertThat(response.getHeaders().getFirst(HttpHeaders.WWW_AUTHENTICATE)).as(method).isEqualTo(CHALLENGE);
        }
    }

    @Test
    void theDataSurfaceOfAFirstPartyConnectionPointsAtItsOwnResourceDocument() throws Exception {
        MockHttpServletRequest firstParty = request();
        firstParty.setAttribute(McpOAuthAuthenticationStrategy.ATTR_FIRST_PARTY, Boolean.TRUE);

        ResponseEntity<?> response = controller.door(rpc("tools/list"), firstParty);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(response.getHeaders().getFirst(HttpHeaders.WWW_AUTHENTICATE)).isEqualTo(DATA_CHALLENGE);
    }

    @Test
    void pingWithAnIdentityIsStillAnswered() throws Exception {
        signIn("kim@acme.com");

        ResponseEntity<?> response = controller.door(rpc("ping"), request());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void theReceiveStreamWithoutAnIdentityIsUnauthorized_evenWithALiveSession() {
        McpServerStreamStore streams = new McpServerStreamStore(true, 60_000L, 3_600_000L, 0L);
        try {
            McpSessionStore sessions = new McpSessionStore(streams, 3600L);
            McpSession session = sessions.create(McpSurface.ONE, "kim@acme.com", 1L, true);

            ResponseEntity<?> response = streamController(streams, sessions).doorStream(streamRequest(session));

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
            assertThat(response.getHeaders().getFirst(HttpHeaders.WWW_AUTHENTICATE)).isEqualTo(CHALLENGE);
            assertThat(response.getBody()).isNull(); // Accept: text/event-stream 에 JSON body 를 주면 406 이 401 을 가린다
            assertThat(streams.activeCount()).isZero();
        } finally {
            streams.shutdown();
        }
    }

    @Test
    void theReceiveStreamWithAnIdentityStillOpens() {
        McpServerStreamStore streams = new McpServerStreamStore(true, 60_000L, 3_600_000L, 0L);
        try {
            McpSessionStore sessions = new McpSessionStore(streams, 3600L);
            McpSession session = sessions.create(McpSurface.ONE, "kim@acme.com", 1L, true);
            signIn("kim@acme.com");

            ResponseEntity<?> response = streamController(streams, sessions).doorStream(streamRequest(session));

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(streams.activeCount()).isEqualTo(1);
        } finally {
            streams.shutdown();
        }
    }

    @Test
    void aRequestWithoutAnIdentityLeavesTheClockOfALiveSessionItCarriesAlone() throws Exception {
        McpSession session = sessions.create(McpSurface.ONE, "kim@acme.com", 1L, true);
        long before = session.getLastAccessMs();
        Thread.sleep(20); // 밀리초 해상도의 시계가 실제로 움직이도록

        for (String method : List.of("ping", "notifications/initialized", "tools/list")) {
            MockHttpServletRequest request = request();
            request.addHeader(McpServer.SESSION_HEADER, session.getSessionId());

            assertThat(controller.door(rpc(method), request).getStatusCode()).as(method).isEqualTo(HttpStatus.UNAUTHORIZED);
        }
        assertThat(sessions.peek(session.getSessionId()).orElseThrow().getLastAccessMs()).isEqualTo(before);
    }

    @Test
    void aPingWithAnIdentityAndALiveSessionAdvancesItsClock() throws Exception {
        McpSession session = sessions.create(McpSurface.ONE, "kim@acme.com", 1L, true);
        long before = session.getLastAccessMs();
        Thread.sleep(20);
        signIn("kim@acme.com");
        MockHttpServletRequest request = request();
        request.addHeader(McpServer.SESSION_HEADER, session.getSessionId());

        assertThat(controller.door(rpc("ping"), request).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(sessions.peek(session.getSessionId()).orElseThrow().getLastAccessMs()).isGreaterThan(before);
    }

    private static void signIn(String userId) {
        User user = User.builder().userId(userId).userNm("kim").build();
        QuviUserDetails details = new QuviUserDetails(user, Set.of());
        SecurityContextHolder.getContext()
                .setAuthentication(new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
    }

    private static McpServerController streamController(McpServerStreamStore streams, McpSessionStore sessions) {
        McpOAuthServer oauth = mock(McpOAuthServer.class);
        when(oauth.challengeOf(McpSurface.ONE)).thenReturn(CHALLENGE);
        return McpServerControllerBuilder.controller().oauthServer(oauth).sessionStore(sessions).streamStore(streams)
                .build();
    }

    private static MockHttpServletRequest streamRequest(McpSession session) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", McpServer.ENDPOINT_DATA);
        request.addHeader(McpServer.SESSION_HEADER, session.getSessionId());
        return request;
    }

    private static MockHttpServletRequest request() {
        return new MockHttpServletRequest("POST", McpServer.ENDPOINT_DATA);
    }

    private static JsonNode rpc(String method) throws Exception {
        return MAPPER.readTree("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"" + method + "\",\"params\":{}}");
    }
}
