package com.daquv.quvi.service.mcp;

import com.daquv.quvi.entity.McpTransport;
import com.daquv.quvi.entity.RemoteMcpServer;
import com.daquv.quvi.repository.RemoteMcpServerRepository;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Map;
import java.util.OptionalInt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: property — 폴링 서버가 같은 도구를 몇 주기 되풀이해 발견해도 발견 INFO 는 도구 수가 바뀐 주기에만 남는다.
 */
// 옆 클래스가 Spring 컨텍스트를 띄우면 LoggingSystem 이 logback 을 다시 초기화하며 모든 logger 의 appender 를
// 떼어 낸다 — setUp 에서 붙인 ListAppender 가 로그 직전에 사라지면 줄이 0개로 잡힌다.
@Isolated
class McpPollingDiscoveryIsNoHeartbeatTest {

    private final RemoteMcpServer server = RemoteMcpServer.builder().id(1L).alias("github")
            .transport(McpTransport.HTTP).endpoint("http://localhost/1").enabled(true).build();
    private final McpToolClient client = mock(McpToolClient.class);
    private final McpToolRegistry registry = new McpToolRegistry(event -> { });
    private final McpToolDiscoveryService discovery =
            new McpToolDiscoveryService(mock(RemoteMcpServerRepository.class), client, registry);

    private Logger logger;
    private ListAppender<ILoggingEvent> appender;

    @BeforeEach
    void setUp() {
        logger = (Logger) LoggerFactory.getLogger(McpToolDiscoveryService.class);
        appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(appender);
    }

    @Test
    void repeatedPollsOfTheSameToolsLeaveOneInfoLine() {
        when(client.listTools(server)).thenReturn(List.of(spec("search"), spec("fetch")));

        for (int i = 0; i < 5; i++) {
            assertThat(discovery.refresh(server, () -> true)).isEqualTo(OptionalInt.of(2));
        }

        assertThat(infos()).hasSize(1);
    }

    @Test
    void aPollWhoseToolCountChangesLeavesAnInfoLine() {
        when(client.listTools(server))
                .thenReturn(List.of(spec("search"), spec("fetch")))
                .thenReturn(List.of(spec("search"), spec("fetch")))
                .thenReturn(List.of());

        for (int i = 0; i < 3; i++) {
            discovery.refresh(server, () -> true);
        }

        assertThat(infos()).hasSize(2);
        assertThat(infos().get(1).getFormattedMessage()).contains("tools=0");
    }

    private List<ILoggingEvent> infos() {
        return appender.list.stream().filter(e -> e.getLevel() == Level.INFO).toList();
    }

    private static McpToolSpec spec(String name) {
        return new McpToolSpec(name, name + " tool", Map.of("type", "object"));
    }
}
