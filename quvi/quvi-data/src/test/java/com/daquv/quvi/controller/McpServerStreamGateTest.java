package com.daquv.quvi.controller;

import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.service.mcp.server.McpServer;
import com.daquv.quvi.service.mcp.server.McpServerStreamStore;
import com.daquv.quvi.service.mcp.server.McpSession;
import com.daquv.quvi.service.mcp.server.McpSessionStore;
import com.daquv.quvi.service.mcp.server.McpSurface;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: property — 수신 스트림 GET 이 돌려주는 두 답(405 · 200)의 갈림.
 *
 * <p>두 답이 client 에게 지시하는 행동이 다르므로 섞이면 안 된다:
 * <ul>
 *   <li><b>405</b> — 이 배포는 스트림 채널을 열지 않는다. client 는 POST 만으로 계속 쓴다.
 *       404 로 답하면 session 만료로 읽고 재-{@code initialize} 를 무한히 돈다.</li>
 *   <li><b>200 text/event-stream</b> — 열렸다.</li>
 * </ul>
 *
 * <p>Spring 컨텍스트를 띄우지 않는다 — 이 갈림은 store 의 상태와 게이트만 보므로, 컨텍스트 변종을
 * 하나 더 만들 값이 없다(CLAUDE.md 테스트 정책). 쓰이지 않는 협력자는 null 로 둔다.
 *
 * Rule: MSF-I11
 */
class McpServerStreamGateTest {

    private static final long NO_KEEPALIVE = 3_600_000L;
    private static final long NO_IDLE_RECLAIM = 0L;
    private static final long ONE_HOUR_TTL_SECONDS = 3600L;

    private McpServerStreamStore streamStore;

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        if (streamStore != null) {
            streamStore.shutdown();
        }
    }

    @Test
    void disabledStream_is405NotFoundOr404() {
        streamStore = store(false);
        McpSessionStore sessions = new McpSessionStore(streamStore, ONE_HOUR_TTL_SECONDS);
        McpSession session = sessions.create(McpSurface.ONE, "qv_op", 1L);

        ResponseEntity<?> response = controller(streamStore, sessions)
                .doorStream(streamRequest(session.getSessionId()));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.METHOD_NOT_ALLOWED);
        assertThat(streamStore.activeCount()).isZero(); // 게이트는 store 에 닿기 전에 막는다
    }

    @Test
    void enabledStream_is200EventStream_andCoexistsWithOtherSessions() {
        streamStore = store(true);
        McpSessionStore sessions = new McpSessionStore(streamStore, ONE_HOUR_TTL_SECONDS);
        McpServerController controller = controller(streamStore, sessions);
        McpSession first = sessions.create(McpSurface.ONE, "qv_op", 1L, true);
        McpSession second = sessions.create(McpSurface.ONE, "qv_op", 1L, true);
        signInAsOperator();

        ResponseEntity<?> opened = controller.doorStream(streamRequest(first.getSessionId()));
        ResponseEntity<?> alsoOpened = controller.doorStream(streamRequest(second.getSessionId()));

        assertThat(opened.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(opened.getHeaders().getContentType()).isEqualTo(MediaType.TEXT_EVENT_STREAM);
        assertThat(alsoOpened.getStatusCode()).isEqualTo(HttpStatus.OK);
        // 같은 사용자·표면의 다른 session 이라도 서로 밀어내지 않는다.
        assertThat(streamStore.activeCount()).isEqualTo(2);
    }

    // 스트림도 후속 호출의 관문(이 요청의 신원)을 지난다 — 여기서 보는 것은 그 뒤의 갈림이다.
    static void signInAsOperator() {
        User user = User.builder().userId("qv_op").userNm("qv_op").build();
        QuviUserDetails details = new QuviUserDetails(user, Set.of(QuviRole.UNIVERSE_ADMIN));
        SecurityContextHolder.getContext()
                .setAuthentication(new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
    }

    private static McpServerController controller(McpServerStreamStore streams, McpSessionStore sessions) {
        // 스트림 개시 경로가 보는 협력자는 이 둘뿐이다.
        return McpServerControllerBuilder.controller().sessionStore(sessions).streamStore(streams).build();
    }

    private McpServerStreamStore store(boolean enabled) {
        return new McpServerStreamStore(enabled, 60_000L, NO_KEEPALIVE, NO_IDLE_RECLAIM);
    }

    private static MockHttpServletRequest streamRequest(String sessionId) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", McpServer.ENDPOINT_DATA);
        request.addHeader(McpServer.SESSION_HEADER, sessionId);
        return request;
    }
}
