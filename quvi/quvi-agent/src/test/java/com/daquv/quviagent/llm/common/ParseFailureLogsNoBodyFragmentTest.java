package com.daquv.quviagent.llm.common;

import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;

import com.daquv.quviagent.llm.claude.ClaudeStreamAccumulator;
import com.daquv.quviagent.llm.dto.VllmResponseDto;
import com.daquv.quviagent.llm.gemini.GeminiStreamAccumulator;
import com.daquv.quviagent.llm.vllm.VllmResponseParser;
import com.fasterxml.jackson.databind.ObjectMapper;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 공급자가 도구 인자나 스트림 프레임을 읽지 못해도, 그 본문의 어느 조각도 텍스트 로그에
 * 남지 않는다. JSON 파서의 메시지는 본문 조각을 되풀이하므로(인자는 SQL 문과 조건 값을 싣는다) 실패 줄에는
 * 예외 종류와 길이만 남는다.
 *
 * Rule: DM-I6
 */
@Isolated
class ParseFailureLogsNoBodyFragmentTest {

    /** JSON 으로 읽을 수 없는 낱말 — Jackson 은 "Unrecognized token 'ZxqKim'" 으로 이 조각을 되풀이한다. */
    private static final String FRAGMENT = "ZxqKim";

    private final ObjectMapper objectMapper = new ObjectMapper();

    private Logger root;
    private ListAppender<ILoggingEvent> appender;

    @BeforeEach
    void setUp() {
        root = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
        appender = new ListAppender<>();
        appender.start();
        root.addAppender(appender);
    }

    @AfterEach
    void tearDown() {
        root.detachAppender(appender);
    }

    private List<String> lines() {
        return appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    private void assertFailureLoggedWithoutFragment() {
        assertThat(lines()).as("읽지 못한 본문의 실패 줄").anyMatch(line -> line.contains("length="));
        assertThat(lines()).noneMatch(line -> line.contains(FRAGMENT));
    }

    @Test
    void openAiStreamFrameAndToolArgumentsLeaveNoFragment() {
        OpenAiStreamAccumulator accumulator = new OpenAiStreamAccumulator(objectMapper, "vllm", null);

        accumulator.feed(FRAGMENT + " frame");
        accumulator.feed("""
                {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c1","function":
                {"name":"ExecuteSql","arguments":"{\\"sql\\": %s}"}}]}}]}
                """.formatted(FRAGMENT));
        accumulator.finish(true);

        assertFailureLoggedWithoutFragment();
        assertThat(lines()).filteredOn(line -> line.contains("tool arguments")).isNotEmpty();
    }

    @Test
    void claudeStreamFrameLeavesNoFragment() {
        new ClaudeStreamAccumulator(objectMapper, null).feed("content_block_delta", FRAGMENT + " frame");

        assertFailureLoggedWithoutFragment();
    }

    @Test
    void geminiStreamFrameLeavesNoFragment() {
        new GeminiStreamAccumulator(objectMapper, null).feedHttpFrame(FRAGMENT + " frame");

        assertFailureLoggedWithoutFragment();
    }

    @Test
    void vllmToolCallArgumentsLeaveNoFragment() throws Exception {
        String body = """
                {"choices":[{"finish_reason":"tool_calls","index":0,"message":{"role":"assistant",
                "tool_calls":[{"function":{"arguments":"{\\"sql\\": %s}","name":"ExecuteSql"},
                "id":"call-a","type":"function"}]}}]}
                """.formatted(FRAGMENT);

        new VllmResponseParser(objectMapper).parseStructured(objectMapper.readValue(body, VllmResponseDto.class), body);

        assertFailureLoggedWithoutFragment();
    }
}
