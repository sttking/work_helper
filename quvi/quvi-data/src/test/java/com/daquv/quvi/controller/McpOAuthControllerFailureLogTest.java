package com.daquv.quvi.controller;

import com.daquv.quvi.service.mcp.McpToolClient;
import com.daquv.quvi.service.mcp.oauth.McpOAuthService;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: refactor-safety — MCP OAuth consent 의 실패 안내 뒤 로그: 정해진 실패(만료 state·ticket, AS 거절)는 사유 문장
 * 한 줄로, 그 밖(NPE·DB 장애)은 예외 class 와 stack 째 남는다. 문장만 남기면 message 가 null 인 NPE 는 ": null" 한 줄이
 * 되어 오류 ID 로 찾아가도 원인이 없다.
 *
 * <p>{@code @Isolated}: 로그를 붙잡는다.
 */
@Isolated
class McpOAuthControllerFailureLogTest {

    private final McpOAuthService oauthService = mock(McpOAuthService.class);
    private final McpOAuthController controller = new McpOAuthController(oauthService);

    private Logger logger;
    private ListAppender<ILoggingEvent> appender;

    @BeforeEach
    void setUp() {
        logger = (Logger) LoggerFactory.getLogger(McpOAuthController.class);
        appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(appender);
    }

    @Test
    void unexpectedCallbackFailureIsLoggedWithItsStack() {
        when(oauthService.completeCallback(eq("s1"), eq("c1"), any())).thenThrow(new NullPointerException());

        controller.callback("c1", "s1", null, new MockHttpServletRequest());

        ILoggingEvent warn = onlyWarn();
        assertThat(warn.getThrowableProxy()).isNotNull();
        assertThat(warn.getThrowableProxy().getClassName()).isEqualTo(NullPointerException.class.getName());
    }

    @Test
    void expectedCallbackFailureIsLoggedAsItsReasonWithoutStack() {
        when(oauthService.completeCallback(eq("s1"), eq("c1"), any()))
                .thenThrow(new McpToolClient.McpClientException("알 수 없는/만료된 state"));

        controller.callback("c1", "s1", null, new MockHttpServletRequest());

        ILoggingEvent warn = onlyWarn();
        assertThat(warn.getThrowableProxy()).isNull();
        assertThat(warn.getFormattedMessage()).endsWith(": 알 수 없는/만료된 state");
    }

    @Test
    void unexpectedTicketResolutionFailureIsLoggedWithItsStack() {
        when(oauthService.resolveConsentTicket("t1", "acme")).thenThrow(new IllegalStateException("db down"));

        controller.authorize("acme", "t1");

        assertThat(onlyWarn().getThrowableProxy()).isNotNull();
    }

    @Test
    void unexpectedAuthorizationStartFailureIsLoggedWithItsStack() {
        when(oauthService.resolveConsentTicket("t1", "acme")).thenReturn("user1");
        when(oauthService.startAuthorization("acme", "user1")).thenThrow(new NullPointerException());

        controller.authorize("acme", "t1");

        ILoggingEvent warn = onlyWarn();
        assertThat(warn.getThrowableProxy()).isNotNull();
        assertThat(warn.getFormattedMessage()).contains("server=acme");
    }

    private ILoggingEvent onlyWarn() {
        assertThat(appender.list).filteredOn(e -> e.getLevel() == Level.WARN).hasSize(1);
        return appender.list.stream().filter(e -> e.getLevel() == Level.WARN).findFirst().orElseThrow();
    }
}
