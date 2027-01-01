package com.daquv.quvi.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.service.mcp.server.McpServer;
import com.daquv.quvi.service.mcp.server.McpServerStreamStore;
import com.daquv.quvi.service.mcp.server.McpSession;
import com.daquv.quvi.service.mcp.server.McpSessionStore;
import com.daquv.quvi.service.mcp.server.McpSurface;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthServer;

/**
 * Purpose: invariant — 문 하나의 수신 스트림 GET 도 다른 후속 호출과 같은 관문을 지난다: 이 요청이 세운 신원. session id 만 쥔 요청은
 * 스트림을 열지도, session 시계를 돌리지도 못한다. 실패는 body 없이 status 로만 답한다.
 *
 * Rule: MSF-I11
 */
class McpOneDoorStreamGateTest {

    private static final String CHALLENGE = "Bearer resource_metadata=\"https://quvi.example.com/prm\"";

    private McpServerStreamStore streams;
    private McpSessionStore sessions;
    private McpServerController controller;

    @BeforeEach
    void setUp() {
        streams = new McpServerStreamStore(true, 60_000L, 3_600_000L, 0L);
        sessions = new McpSessionStore(streams, 3600L);
        McpOAuthServer oauth = mock(McpOAuthServer.class);
        when(oauth.challengeOf(McpSurface.ONE)).thenReturn(CHALLENGE);
        controller = McpServerControllerBuilder.controller().oauthServer(oauth)
                .sessionStore(sessions).streamStore(streams).build();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        streams.shutdown();
    }

    @Test
    void aTokenSessionWithoutAnIdentityIsUnauthorized_andTheSessionClockStandsStill() throws Exception {
        McpSession session = sessions.create(McpSurface.ONE, "qv_op", 1L, true);
        long before = session.getLastAccessMs();
        Thread.sleep(10); // 밀리초 해상도의 시계가 실제로 움직이도록

        ResponseEntity<?> response = controller.doorStream(streamRequest(session));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(response.getHeaders().getFirst(HttpHeaders.WWW_AUTHENTICATE)).isEqualTo(CHALLENGE);
        assertThat(response.getBody()).isNull(); // Accept: text/event-stream 에 JSON body 를 주면 406 이 401 을 가린다
        assertThat(streams.activeCount()).isZero();
        assertThat(sessions.peek(session.getSessionId()).orElseThrow().getLastAccessMs()).isEqualTo(before);
    }

    @Test
    void aSignedInPersonOpensTheStream() {
        McpSession session = sessions.create(McpSurface.ONE, "qv_op", 1L, true);
        signIn("qv_op");

        ResponseEntity<?> response = controller.doorStream(streamRequest(session));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(streams.activeCount()).isEqualTo(1);
    }

    @Test
    void anUnknownSessionIsStillNotFound_soTheClientReinitializes() {
        McpSession session = sessions.create(McpSurface.ONE, "qv_op", 1L, true);
        sessions.remove(session.getSessionId());
        signIn("qv_op");

        ResponseEntity<?> response = controller.doorStream(streamRequest(session));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    private static void signIn(String userId) {
        User user = User.builder().userId(userId).userNm(userId).build();
        QuviUserDetails details = new QuviUserDetails(user, Set.of());
        SecurityContextHolder.getContext()
                .setAuthentication(new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
    }

    private static MockHttpServletRequest streamRequest(McpSession session) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", McpServer.ENDPOINT_LEGACY);
        request.addHeader(McpServer.SESSION_HEADER, session.getSessionId());
        return request;
    }
}
