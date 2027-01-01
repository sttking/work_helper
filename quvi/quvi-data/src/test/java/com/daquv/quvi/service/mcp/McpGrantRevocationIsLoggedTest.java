package com.daquv.quvi.service.mcp;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.daquv.quvi.entity.McpAuthMode;
import com.daquv.quvi.entity.RemoteMcpServer;
import com.daquv.quvi.repository.McpAuthStateRepository;
import com.daquv.quvi.repository.McpUserGrantRepository;
import com.daquv.quvi.repository.RemoteMcpServerRepository;
import com.daquv.quvi.service.mcp.oauth.OAuthDiscoveryService;
import com.daquv.quvi.service.atrest.SecretCipher;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: refactor-safety — 인증 칸이 바뀐 MCP Server Version 을 옮기거나 OAuth client secret 을 새로 넣어 모든 사용자의
 * grant 가 지워지면, 그 MCP Server 와 이유와 지운 grant 수가 INFO 한 줄로 남는다. 인증 칸이 그대로인 옮김은 아무것도 지우지
 * 않고 그 줄도 남기지 않는다.
 */
// 옆 클래스가 Spring 컨텍스트를 띄우면 logback 이 다시 초기화되며 붙인 appender 가 떨어진다.
@Isolated
class McpGrantRevocationIsLoggedTest {

    private Logger logger;
    private ListAppender<ILoggingEvent> appender;
    private final McpUserGrantRepository grants = mock(McpUserGrantRepository.class);

    @BeforeEach
    void setUp() {
        logger = (Logger) LoggerFactory.getLogger(RemoteMcpServerService.class);
        appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        when(grants.deleteByMcpServerId(1L)).thenReturn(3L);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(appender);
    }

    @Test
    void applyingAChangedEndpointLogsTheRevokedGrants() {
        service().apply(1L, connection("https://mcp.example/v2"), false);

        assertThat(revocationLines()).singleElement().satisfies(e -> {
            assertThat(e.getLevel()).isEqualTo(Level.INFO);
            assertThat(e.getFormattedMessage()).contains("alias=mcp1", "reason=apply", "count=3");
        });
    }

    @Test
    void applyingTheSameAuthFieldsRevokesNothingAndLogsNothing() {
        service().apply(1L, connection("https://mcp.example/mcp"), false);

        assertThat(revocationLines()).isEmpty();
    }

    @Test
    void settingAClientSecretLogsTheRevokedGrants() {
        service().setOauthClientSecret(1L, "new-secret");

        assertThat(revocationLines()).singleElement().satisfies(e -> {
            assertThat(e.getLevel()).isEqualTo(Level.INFO);
            assertThat(e.getFormattedMessage()).contains("alias=mcp1", "reason=secret", "count=3");
        });
    }

    private List<ILoggingEvent> revocationLines() {
        return appender.list.stream().filter(e -> e.getFormattedMessage().contains("grant 일괄 폐기")).toList();
    }

    private static RemoteMcpServerService.Connection connection(String endpoint) {
        return new RemoteMcpServerService.Connection("mcp1", null, endpoint, "desc", McpAuthMode.OAUTH, null,
                "client1", null);
    }

    private RemoteMcpServerService service() {
        RemoteMcpServer row = RemoteMcpServer.builder()
                .id(1L).alias("mcp1").endpoint("https://mcp.example/mcp")
                .authMode(McpAuthMode.OAUTH).oauthClientId("client1")
                .build();
        RemoteMcpServerRepository repository = mock(RemoteMcpServerRepository.class);
        when(repository.findById(1L)).thenReturn(Optional.of(row));
        when(repository.save(any(RemoteMcpServer.class))).thenAnswer(inv -> inv.getArgument(0));
        return new RemoteMcpServerService(repository, grants, mock(McpAuthStateRepository.class),
                mock(OAuthDiscoveryService.class), SecretCipher.disabled(), mock(ApplicationEventPublisher.class));
    }
}
