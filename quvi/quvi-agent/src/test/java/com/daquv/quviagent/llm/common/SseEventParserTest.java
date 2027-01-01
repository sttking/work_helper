package com.daquv.quviagent.llm.common;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Purpose: boundary — SSE wire(event/data 라인) 파싱 contract */
public class SseEventParserTest {

    @Test
    public void singleDataLine_flushesOnBlankLine() {
        List<SseEvent> events = new ArrayList<>();
        SseEventParser parser = new SseEventParser(events::add);

        parser.feedLine("data: hello");
        parser.feedLine("");

        assertThat(events).hasSize(1);
        assertThat(events.get(0).getEvent()).isNull();
        assertThat(events.get(0).getData()).isEqualTo("hello");
    }

    @Test
    public void multipleDataLines_joinedWithNewline() {
        List<SseEvent> events = new ArrayList<>();
        SseEventParser parser = new SseEventParser(events::add);

        parser.feedLine("data: line1");
        parser.feedLine("data: line2");
        parser.feedLine("");

        assertThat(events).hasSize(1);
        assertThat(events.get(0).getData()).isEqualTo("line1\nline2");
    }

    @Test
    public void eventAndDataBundled() {
        List<SseEvent> events = new ArrayList<>();
        SseEventParser parser = new SseEventParser(events::add);

        parser.feedLine("event: message_start");
        parser.feedLine("data: {\"type\":\"message_start\"}");
        parser.feedLine("");

        assertThat(events).hasSize(1);
        assertThat(events.get(0).getEvent()).isEqualTo("message_start");
        assertThat(events.get(0).getData()).isEqualTo("{\"type\":\"message_start\"}");
    }

    @Test
    public void commentsAreIgnored() {
        List<SseEvent> events = new ArrayList<>();
        SseEventParser parser = new SseEventParser(events::add);

        parser.feedLine(": keepalive comment");
        parser.feedLine("data: x");
        parser.feedLine("");

        assertThat(events).hasSize(1);
        assertThat(events.get(0).getData()).isEqualTo("x");
    }

    @Test
    public void doneSentinelRecognized() {
        List<SseEvent> events = new ArrayList<>();
        SseEventParser parser = new SseEventParser(events::add);

        parser.feedLine("data: [DONE]");
        parser.feedLine("");

        assertThat(events).hasSize(1);
        assertThat(events.get(0).isDone()).isTrue();
    }

    @Test
    public void trailingCrStrippedAndFinishFlushes() {
        List<SseEvent> events = new ArrayList<>();
        SseEventParser parser = new SseEventParser(events::add);

        parser.feedLine("data: hello\r");
        // 블랭크 라인 없이 finish 호출
        parser.finish();

        assertThat(events).hasSize(1);
        assertThat(events.get(0).getData()).isEqualTo("hello");
    }

    @Test
    public void firstSpaceAfterColonTrimmedOnce() {
        List<SseEvent> events = new ArrayList<>();
        SseEventParser parser = new SseEventParser(events::add);

        // "data:  leading" - 첫 space 1개만 제거되어 " leading" 이 된다
        parser.feedLine("data:  leading");
        parser.feedLine("");

        assertThat(events.get(0).getData()).isEqualTo(" leading");
    }
}
