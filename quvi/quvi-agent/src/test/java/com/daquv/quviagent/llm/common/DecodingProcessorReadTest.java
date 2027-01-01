package com.daquv.quviagent.llm.common;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import com.daquv.quviagent.llm.common.DecodingProcessorSupport.Verdict;
import com.daquv.quviagent.llm.config.LlmConfig;

/**
 * Purpose: invariant — while no answer is recorded for a model server, rules are not sent and nothing waits but the
 * call that would carry them: that call waits for the probe once, bounded by a short timeout, a screen reads "not
 * confirmed" at once and starts the probe in the background, and one model server has one probe in flight at a time.
 * A failure that says nothing of the processor is not probed again for a minute; a connection test probes anyway.
 *
 * Rule: DR-I9
 */
class DecodingProcessorReadTest {

    // 쉼은 실패가 돌아온 때의 시계로 재므로 시험도 실제 시계에서 센다
    private final Instant t0 = Instant.now();

    private final LlmConfig config = LlmConfig.builder()
            .url("http://llm.example/decoding-read/v1").modelName("Qwen/Qwen3.8-27B").modelType("vllm").build();
    private final AtomicInteger asked = new AtomicInteger();

    @AfterEach
    void forgetTheModelServer() {
        DecodingProcessorSupport.forget(config);
    }

    @Test
    @Timeout(10)
    void aCallWaitsOnceBoundedAndLaterCallsJoinTheSameProbe() {
        CompletableFuture<Verdict> pending = new CompletableFuture<>();

        // 답이 끝내 오지 않는 확인이다 — 상한 없이 기다리면 여기서 돌아오지 않는다
        assertThat(DecodingProcessorSupport.read(config, () -> counted(pending), t0, Duration.ofMillis(200)))
                .as("no answer within the bound is no answer").isEqualTo(Verdict.UNKNOWN);
        assertThat(DecodingProcessorSupport.read(config, () -> counted(pending), t0, Duration.ofMillis(50)))
                .isEqualTo(Verdict.UNKNOWN);
        assertThat(DecodingProcessorSupport.readWithoutWaiting(config, () -> counted(pending), t0))
                .isEqualTo(Verdict.UNKNOWN);
        assertThat(asked).as("one probe in flight per model server").hasValue(1);

        pending.complete(Verdict.RUNS);
        assertThat(DecodingProcessorSupport.read(config, () -> counted(null), t0, Duration.ofMillis(50)))
                .isEqualTo(Verdict.RUNS);
        assertThat(asked).hasValue(1);
    }

    @Test
    void aScreenReadsNotConfirmedAtOnceAndProbesInTheBackground() {
        assertThat(DecodingProcessorSupport.readWithoutWaiting(config,
                () -> counted(CompletableFuture.completedFuture(Verdict.ABSENT)), t0)).isEqualTo(Verdict.UNKNOWN);
        assertThat(asked).hasValue(1);

        assertThat(DecodingProcessorSupport.readWithoutWaiting(config, () -> counted(null), t0))
                .isEqualTo(Verdict.ABSENT);
        assertThat(asked).hasValue(1);
    }

    @Test
    void aFailureThatSaysNothingRestsAMinuteForCallsAndScreens() {
        assertThat(DecodingProcessorSupport.read(config,
                () -> counted(CompletableFuture.completedFuture(Verdict.UNKNOWN)), t0, Duration.ofSeconds(1)))
                .isEqualTo(Verdict.UNKNOWN);

        Instant inside = t0.plusSeconds(10);
        assertThat(DecodingProcessorSupport.read(config,
                () -> counted(CompletableFuture.completedFuture(Verdict.RUNS)), inside, Duration.ofSeconds(1)))
                .isEqualTo(Verdict.UNKNOWN);
        assertThat(DecodingProcessorSupport.readWithoutWaiting(config,
                () -> counted(CompletableFuture.completedFuture(Verdict.RUNS)), inside)).isEqualTo(Verdict.UNKNOWN);
        assertThat(asked).as("inside the rest nothing is asked").hasValue(1);

        Instant after = t0.plus(CapabilityCache.RETRY_BACKOFF).plusSeconds(1);
        assertThat(DecodingProcessorSupport.read(config,
                () -> counted(CompletableFuture.completedFuture(Verdict.RUNS)), after, Duration.ofSeconds(1)))
                .isEqualTo(Verdict.RUNS);
        assertThat(asked).hasValue(2);
    }

    @Test
    void aProbeThatThrowsOrFailsIsNoAnswerAndRests() {
        assertThat(DecodingProcessorSupport.read(config, () -> {
            asked.incrementAndGet();
            throw new IllegalStateException("client could not be built");
        }, t0, Duration.ofSeconds(1))).isEqualTo(Verdict.UNKNOWN);
        assertThat(DecodingProcessorSupport.readWithoutWaiting(config,
                () -> counted(CompletableFuture.failedFuture(new RuntimeException())), t0.plusSeconds(5)))
                .isEqualTo(Verdict.UNKNOWN);

        assertThat(asked).hasValue(1);
    }

    @Test
    void aConnectionTestProbesDuringTheRestAndReplacesTheAnswer() {
        DecodingProcessorSupport.probeAndRecord(config, () -> Verdict.RUNS);
        DecodingProcessorSupport.probeAndRecord(config, () -> Verdict.UNKNOWN);
        assertThat(DecodingProcessorSupport.readWithoutWaiting(config, () -> counted(null), t0))
                .as("a failure that says nothing keeps the last answer").isEqualTo(Verdict.RUNS);

        assertThat(DecodingProcessorSupport.probeAndRecord(config, () -> Verdict.ABSENT)).isEqualTo(Verdict.ABSENT);
        assertThat(DecodingProcessorSupport.readWithoutWaiting(config, () -> counted(null), t0))
                .isEqualTo(Verdict.ABSENT);
        assertThat(asked).hasValue(0);
    }

    @Test
    void theMarkerDecidesTheText() {
        assertThat(DecodingProcessorSupport.verdictOfText("quvllm/1")).isEqualTo(Verdict.RUNS);
        assertThat(DecodingProcessorSupport.verdictOfText("quvllm/1 ping")).isEqualTo(Verdict.RUNS);
        assertThat(DecodingProcessorSupport.verdictOfText(" pong quvllm/1")).isEqualTo(Verdict.ABSENT);
        assertThat(DecodingProcessorSupport.verdictOfText("")).isEqualTo(Verdict.ABSENT);
        assertThat(DecodingProcessorSupport.verdictOfText(null)).isEqualTo(Verdict.UNKNOWN);
    }

    private CompletableFuture<Verdict> counted(CompletableFuture<Verdict> answer) {
        asked.incrementAndGet();
        return answer;
    }
}
