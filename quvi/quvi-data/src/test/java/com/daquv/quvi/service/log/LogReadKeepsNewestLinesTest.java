package com.daquv.quvi.service.log;

import com.daquv.quvi.config.InstanceIdProvider;
import com.daquv.quvi.config.LogSourceProperties;
import com.daquv.quvi.config.LogSourceProperties.LogSourceEntry;
import com.daquv.quvi.config.LogSourceProperties.Transport;
import com.daquv.quvi.service.log.LogSourceService.LogReadRequest;
import com.daquv.quvi.service.log.LogSourceService.LogReadResult;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: property — GetLog 한 번의 output 은 받은 상한(모델 창의 몫)을 넘지 않고, 넘치면 가장 최근 줄을 남긴다. 빠진 것은 늘 앞쪽
 * 오래된 줄이며 그 수를 돌려줘 이어 읽을 수 있다 — 앞을 남겨 찾던 최근 줄을 조용히 버리던 것을 막는다.
 */
class LogReadKeepsNewestLinesTest {

    private static final String SOURCE = "keep-newest-test";

    @Test
    void anOutputOverTheBudgetKeepsTheNewestLinesAndCountsTheOmittedOnes() {
        LogSourceService service = new LogSourceService(new LogSourceProperties(1000, 2_000_000,
                List.of(new LogSourceEntry(SOURCE, Transport.PUSH, "test"))), new InstanceIdProvider("test"),
                new LogRingBuffer());
        service.ingest(SOURCE, IntStream.range(0, 100).mapToObj(i -> String.format("line-%03d", i)).toList());

        LogReadResult result = service.read(new LogReadRequest(SOURCE, "cat"), 89);

        assertThat(result.output().length()).isLessThanOrEqualTo(89);
        assertThat(result.truncated()).isTrue();
        assertThat(result.output()).endsWith("line-099").startsWith("line-090");
        assertThat(result.omittedLines()).isEqualTo(90);
        assertThat(result.lineCount()).isEqualTo(100);
    }

    @Test
    void anOutputWithinTheBudgetIsWhole() {
        LogSourceService.Tail tail = LogSourceService.newestWithin(List.of("a", "b", "c"), 5);
        assertThat(tail.text()).isEqualTo("a\nb\nc");
        assertThat(tail.omittedLines()).isZero();
    }

    @Test
    void aSingleLineOverTheBudgetKeepsItsHead() {
        LogSourceService.Tail tail = LogSourceService.newestWithin(List.of("old", "0123456789"), 4);
        assertThat(tail.text()).isEqualTo("0123");
        assertThat(tail.omittedLines()).isEqualTo(1);
        assertThat(tail.lineCut()).isTrue();
    }
}
