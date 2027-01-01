package com.daquv.quvi.service.mcpevent;

import com.daquv.quvi.dto.mcpevent.McpEventSubscription;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.node.TextNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: property — 구독당 상한으로 가장 오래된 스트림을 닫으면 기본 수준(INFO)에 구독과 활성 수를 실은 한 줄이 남고, 저장소를
 * 못 읽어 따라잡기가 멎으면 멎을 때 WARN 한 줄, 되살아날 때 INFO 한 줄만 남는다 — 실패가 이어지는 heartbeat 마다 쌓이지 않는다.
 */
// 옆 클래스가 Spring 컨텍스트를 띄우면 logback 이 다시 초기화되며 붙여 둔 ListAppender 가 떨어진다.
@Isolated
class McpEventStreamsLifecycleLogTest {

    private static final long UNIVERSE = 7L;

    private Logger logger;
    private ListAppender<ILoggingEvent> appender;
    private McpEventStreams streams;

    @BeforeEach
    void setUp() {
        logger = (Logger) LoggerFactory.getLogger(McpEventStreams.class);
        appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(appender);
        streams.stop();
    }

    @Test
    void evictionByTheCapIsLoggedAtInfoWithTheActiveCount() {
        streams = newStreams(mock(McpEventStore.class));

        for (int i = 0; i <= McpEventStreams.MAX_PER_SUBSCRIPTION; i++) {
            streams.open(subscription(), TextNode.valueOf("r" + i), McpEventCursor.of(null, 0), false, List.of());
        }

        assertThat(streams.activeCount()).isEqualTo(McpEventStreams.MAX_PER_SUBSCRIPTION);
        assertThat(messages(Level.INFO)).singleElement().satisfies(m -> assertThat(m)
                .contains("구독당 상한", "subscription=sub", "활성 " + McpEventStreams.MAX_PER_SUBSCRIPTION + "개"));
    }

    @Test
    void aCatchUpFailureIsWarnedOnceAndItsRecoveryOnce() {
        McpEventStore store = mock(McpEventStore.class);
        when(store.subscriptions(eq(UNIVERSE), any()))
                .thenThrow(new IllegalStateException("store down"))
                .thenThrow(new IllegalStateException("store down"))
                .thenThrow(new IllegalStateException("store down"))
                .thenReturn(Map.of("sub", subscription()));
        streams = newStreams(store);
        streams.open(subscription(), TextNode.valueOf("r"), McpEventCursor.of(null, 0), false, List.of());

        for (int i = 0; i < 5; i++) {
            streams.beat();
        }

        assertThat(messages(Level.WARN)).singleElement().satisfies(m -> assertThat(m)
                .contains("따라잡기 실패", "universeId=" + UNIVERSE, "store down"));
        assertThat(messages(Level.INFO)).singleElement().satisfies(m -> assertThat(m)
                .contains("따라잡기 회복", "universeId=" + UNIVERSE));
    }

    private List<String> messages(Level level) {
        return appender.list.stream()
                .filter(e -> e.getLevel() == level)
                .map(ILoggingEvent::getFormattedMessage)
                .toList();
    }

    // scheduler 가 끼어들지 않게 heartbeat 를 길게 두고 시험이 beat() 를 직접 부른다.
    private static McpEventStreams newStreams(McpEventStore store) {
        return new McpEventStreams(store, 60_000, 60_000) {
            @Override
            SseEmitter newEmitter() {
                return new SseEmitter(60_000L) {
                    @Override
                    public synchronized void complete() {
                        // 응답이 없는 emitter 라 닫을 것이 없다.
                    }
                };
            }
        };
    }

    private static McpEventSubscription subscription() {
        McpEventSubscription s = new McpEventSubscription();
        s.setId("sub");
        s.setUniverseId(UNIVERSE);
        s.setEventName("evt");
        return s;
    }
}
