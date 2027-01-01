package com.daquv.quviagent.llm.common;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import com.daquv.quviagent.llm.common.ImageInputSupport.Verdict;
import com.daquv.quviagent.llm.config.LlmConfig;

/**
 * Purpose: property — reading whether a model takes images from a screen never waits on the model and never asks it
 * twice at once: an unknown model reads as "no", is asked once in the background, and after a failure unrelated to the
 * image it is not asked again for a minute, so a down model server costs at most one tiny call per minute and model.
 * A blocking probe or a connection test counts as a probe of the model too: while it runs, and for a minute after it
 * fails for a reason unrelated to the image, a screen read does not ask.
 *
 * Rule: LLM-I20
 */
class ImageInputReadWithoutWaitingTest {

    // 실패 뒤의 쉼은 실패가 돌아온 때의 시계로 재므로 시험도 실제 시계에서 센다
    private final Instant t0 = Instant.now();

    private final LlmConfig config = LlmConfig.builder().url("http://llm.example/v1").modelName("m-a").modelType("vllm").build();
    private final AtomicInteger asked = new AtomicInteger();

    @AfterEach
    void forgetTheModel() {
        ImageInputSupport.forget(config);
    }

    @Test
    void anUnknownModelReadsAsNoAndIsAskedOnceWhileTheAnswerIsPending() {
        CompletableFuture<Verdict> pending = new CompletableFuture<>();

        assertThat(ImageInputSupport.acceptsWithoutWaiting(config, () -> counted(pending), t0)).isFalse();
        assertThat(ImageInputSupport.acceptsWithoutWaiting(config, () -> counted(pending), t0)).isFalse();

        assertThat(asked).as("one probe in flight per model").hasValue(1);

        pending.complete(Verdict.ACCEPTS);
        assertThat(ImageInputSupport.acceptsWithoutWaiting(config, () -> counted(pending), t0)).isTrue();
        assertThat(asked).as("a known answer is never asked again").hasValue(1);
    }

    @Test
    void aModelThatRefusesImagesStaysNoWithoutAskingAgain() {
        ImageInputSupport.acceptsWithoutWaiting(config, () -> counted(CompletableFuture.completedFuture(Verdict.REFUSES)), t0);

        assertThat(ImageInputSupport.acceptsWithoutWaiting(config, () -> counted(null), t0)).isFalse();
        assertThat(asked).hasValue(1);
    }

    @Test
    void afterAFailureUnrelatedToTheImageItIsNotAskedAgainUntilTheBackoffPasses() {
        ImageInputSupport.acceptsWithoutWaiting(config, () -> counted(CompletableFuture.completedFuture(Verdict.UNKNOWN)), t0);
        assertThat(asked).hasValue(1);

        assertThat(ImageInputSupport.acceptsWithoutWaiting(config, () -> counted(CompletableFuture.completedFuture(Verdict.UNKNOWN)),
                t0.plusSeconds(10))).as("still unknown reads as no").isFalse();
        assertThat(asked).as("inside the backoff nothing is asked").hasValue(1);

        assertThat(ImageInputSupport.acceptsWithoutWaiting(config, () -> counted(CompletableFuture.completedFuture(Verdict.ACCEPTS)),
                t0.plus(CapabilityCache.RETRY_BACKOFF).plusSeconds(1))).isFalse();
        assertThat(asked).as("after the backoff the next read asks once more").hasValue(2);

        assertThat(ImageInputSupport.acceptsWithoutWaiting(config, () -> counted(null), t0.plusSeconds(3600))).isTrue();
        assertThat(asked).hasValue(2);
    }

    @Test
    void aProbeThatThrowsOrFailsReadsAsNoAndBacksOff() {
        assertThat(ImageInputSupport.acceptsWithoutWaiting(config, () -> {
            asked.incrementAndGet();
            throw new IllegalStateException("client could not be built");
        }, t0)).isFalse();
        assertThat(ImageInputSupport.acceptsWithoutWaiting(config, () -> counted(CompletableFuture.failedFuture(new RuntimeException())),
                t0.plusSeconds(5))).isFalse();

        assertThat(asked).hasValue(1);
    }

    @Test
    void aBlockingProbeOrConnectionTestThatIsRunningIsNotJoinedByABackgroundOne() {
        Verdict blocking = ImageInputSupport.probeAndRecord(config, () -> {
            assertThat(ImageInputSupport.acceptsWithoutWaiting(config, () -> counted(CompletableFuture.completedFuture(Verdict.ACCEPTS)),
                    t0)).isFalse();
            return Verdict.ACCEPTS;
        });

        assertThat(asked).as("no background probe while a blocking one runs").hasValue(0);
        assertThat(blocking).isEqualTo(Verdict.ACCEPTS);
        assertThat(ImageInputSupport.acceptsWithoutWaiting(config, () -> counted(null), t0)).isTrue();
    }

    @Test
    void aBlockingProbeThatFailsUnrelatedToTheImageStartsTheBackoffForScreenReads() {
        ImageInputSupport.probeAndRecord(config, () -> Verdict.UNKNOWN);

        assertThat(ImageInputSupport.acceptsWithoutWaiting(config, () -> counted(CompletableFuture.completedFuture(Verdict.ACCEPTS)),
                t0.plusSeconds(10))).isFalse();
        assertThat(asked).as("inside the backoff nothing is asked").hasValue(0);

        ImageInputSupport.acceptsWithoutWaiting(config, () -> counted(CompletableFuture.completedFuture(Verdict.ACCEPTS)),
                t0.plus(CapabilityCache.RETRY_BACKOFF).plusSeconds(1));
        assertThat(asked).as("after the backoff the next read asks once more").hasValue(1);
    }

    @Test
    void aBlockingProbeEndingBeforeABackgroundOneLeavesTheBackgroundOneMarkedRunning() {
        CompletableFuture<Verdict> pending = new CompletableFuture<>();
        ImageInputSupport.acceptsWithoutWaiting(config, () -> counted(pending), t0);
        ImageInputSupport.probeAndRecord(config, () -> Verdict.UNKNOWN);
        ImageInputSupport.forget(config);

        assertThat(ImageInputSupport.acceptsWithoutWaiting(config, () -> counted(pending), t0)).isFalse();
        assertThat(asked).as("the background probe is still running").hasValue(1);
        pending.complete(Verdict.ACCEPTS);
    }

    private CompletableFuture<Verdict> counted(CompletableFuture<Verdict> answer) {
        asked.incrementAndGet();
        return answer;
    }
}
