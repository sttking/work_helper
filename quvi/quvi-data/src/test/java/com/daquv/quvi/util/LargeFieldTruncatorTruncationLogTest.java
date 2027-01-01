package com.daquv.quvi.util;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.databind.ObjectMapper;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/**
 * Purpose: invariant — 발신 choke point 의 절단은 서버에 한 줄을 남긴다(message type, 원래 크기, 목표 크기). client 로 가는
 * typed flag 만 있으면 운영자는 절단이 일어났는지도, 잦아지는지도 볼 수 없어 절단이 위반 탐지기 노릇을 못 한다.
 * 절단하지 않은 메시지는 아무것도 남기지 않는다.
 *
 * <p>{@code @Isolated}: 로그를 붙잡는다.
 *
 * Rule: WT-I4
 */
@Isolated
class LargeFieldTruncatorTruncationLogTest {

    private final ObjectMapper om = new ObjectMapper();
    private Logger logger;
    private ListAppender<ILoggingEvent> appender;

    @BeforeEach
    void setUp() {
        logger = (Logger) LoggerFactory.getLogger(LargeFieldTruncator.class);
        appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(appender);
    }

    @Test
    void perFieldTruncationWritesOneWarningWithTypeAndSizes() {
        int frame = 200_000;
        String json = "{\"type\":\"tool_end\",\"result\":\"" + "x".repeat(2_000_000) + "\"}";

        LargeFieldTruncator.capJsonToFrame(json, om, frame);

        assertThat(appender.list).filteredOn(e -> e.getLevel() == Level.WARN).singleElement()
                .extracting(ILoggingEvent::getFormattedMessage).asString()
                .contains("type=tool_end")
                .contains("originalChars=" + json.length())
                .contains("targetChars=" + LargeFieldTruncator.frameLimit(frame))
                .contains("minimalEnvelope=false");
    }

    @Test
    void minimalEnvelopeFallbackWritesOneWarning() throws Exception {
        int frame = 70_000;
        Map<String, Object> msg = new HashMap<>();
        msg.put("type", "node_summary");
        for (int i = 0; i < 5_000; i++) {
            msg.put("field_number_" + i, i);
        }

        LargeFieldTruncator.capJsonToFrame(om.writeValueAsString(msg), om, frame);

        assertThat(appender.list).filteredOn(e -> e.getLevel() == Level.WARN).singleElement()
                .extracting(ILoggingEvent::getFormattedMessage).asString()
                .contains("type=node_summary")
                .contains("minimalEnvelope=true");
    }

    @Test
    void messageUnderTheTargetWritesNothing() {
        LargeFieldTruncator.capJsonToFrame("{\"type\":\"node_summary\",\"message\":\"ok\"}", om, 1_048_576);

        assertThat(appender.list).isEmpty();
    }
}
