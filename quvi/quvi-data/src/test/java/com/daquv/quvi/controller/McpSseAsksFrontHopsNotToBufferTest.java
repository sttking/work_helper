package com.daquv.quvi.controller;

import com.daquv.quvi.service.mcp.server.McpServer;
import com.daquv.quvi.service.mcp.server.McpServerStreamStore;
import com.daquv.quvi.service.mcp.server.McpSession;
import com.daquv.quvi.service.mcp.server.McpSessionStore;
import com.daquv.quvi.service.mcp.server.McpSurface;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.core.context.SecurityContextHolder;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — quvi-data 가 MCP 경로에서 내는 SSE 답은 앞단에 버퍼링하지 말라고 신호한다({@code X-Accel-Buffering: no},
 * {@code Cache-Control: no-transform}). quvi 단독 배포에서 MCP client 가 quvi-data 에 바로 닿아도 완결되지 않는 스트림이
 * 앞단에 모여 멈추지 않게 한다.
 *
 * Rule: DEP-D11
 */
class McpSseAsksFrontHopsNotToBufferTest {

    private McpServerStreamStore streamStore;

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        if (streamStore != null) {
            streamStore.shutdown();
        }
    }

    @Test
    void theSessionStreamCarriesTheNoBufferingSignal() {
        streamStore = new McpServerStreamStore(true, 60_000L, 3_600_000L, 0L);
        McpSessionStore sessions = new McpSessionStore(streamStore, 3600L);
        McpSession session = sessions.create(McpSurface.ONE, "qv_op", 1L, true);
        McpServerStreamGateTest.signInAsOperator();
        McpServerController controller = McpServerControllerBuilder.controller().sessionStore(sessions)
                .streamStore(streamStore).build();
        MockHttpServletRequest request = new MockHttpServletRequest("GET", McpServer.ENDPOINT_DATA);
        request.addHeader(McpServer.SESSION_HEADER, session.getSessionId());

        ResponseEntity<?> opened = controller.doorStream(request);

        assertThat(opened.getHeaders().getFirst("X-Accel-Buffering")).isEqualTo("no");
        assertThat(opened.getHeaders().getFirst(HttpHeaders.CACHE_CONTROL)).contains("no-transform");
    }
}
