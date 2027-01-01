package com.daquv.quviagent.adapter.nativeloop;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.daquv.quviagent.runtime.loop.LoopGuard;
import com.daquv.quviagent.runtime.loop.LoopTuning;

/**
 * Purpose: invariant — 운영자가 고치는 루프의 값은 턴이 시작할 때 읽은 한 벌로 그 턴을 끝까지 돌고, 다음 턴은 고친 값을 쓴다. 읽는 곳이
 * 없으면 고정값 그대로다.
 * (CLAUDE.md `Testing > Test purpose` — invariant)
 *
 * Rule: AGH-I36
 */
class NativeLoopSettingsTuningTest {

    @Test
    @DisplayName("읽는 곳이 없으면 고정값 그대로고, 기본 설정의 값은 제품 기본값이다")
    void withoutASourceTheFixedValuesStand() {
        NativeLoopSettings fixed = new NativeLoopSettings(40, 0.5);

        assertThat(fixed.forTurn()).isSameAs(fixed);
        assertThat(NativeLoopSettings.DEFAULT.maxIterations()).isEqualTo(LoopTuning.DEFAULT.maxIterations());
        assertThat(NativeLoopSettings.DEFAULT.compactRatio()).isEqualTo(LoopTuning.DEFAULT.compactRatio());
        assertThat(NativeLoopSettings.DEFAULT.maxRepeatedFailures()).isEqualTo(LoopTuning.DEFAULT.maxRepeatedFailures());
        assertThat(NativeLoopSettings.DEFAULT.maxOverflowRecoveries())
                .isEqualTo(LoopTuning.DEFAULT.maxOverflowRecoveries());
        assertThat(NativeLoopSettings.DEFAULT.loopGuard()).isEqualTo(LoopTuning.DEFAULT.guard());
    }

    @Test
    @DisplayName("턴마다 지금 값을 읽어 회차 상한·압축 임계·반복 상한·복구 횟수·경고를 덮고, 도구·서브에이전트 값은 그대로 둔다")
    void eachTurnReadsTheCurrentTuning() {
        AtomicReference<LoopTuning> now = new AtomicReference<>(LoopTuning.DEFAULT);
        NativeLoopSettings settings = new NativeLoopSettings(24, 0.8, 100, 2, 1, 300).withTuning(now::get);

        NativeLoopSettings first = settings.forTurn();
        assertThat(first.maxIterations()).isZero();

        now.set(new LoopTuning(60, 5, 2, 0.6, new LoopGuard(3, 4, false), null, null, null));
        NativeLoopSettings second = settings.forTurn();

        assertThat(first.maxIterations()).isZero();
        assertThat(second.maxIterations()).isEqualTo(60);
        assertThat(second.maxRepeatedFailures()).isEqualTo(5);
        assertThat(second.maxOverflowRecoveries()).isEqualTo(2);
        assertThat(second.compactRatio()).isEqualTo(0.6);
        assertThat(second.loopGuard()).isEqualTo(new LoopGuard(3, 4, false));
        assertThat(second.maxToolCalls()).isEqualTo(100);
        assertThat(second.maxSubagents()).isEqualTo(2);
        assertThat(second.subagentSeconds()).isEqualTo(300);
    }

    @Test
    @DisplayName("운영자가 채운 도구 호출 상한·서브에이전트 수·시간은 그 턴부터 서고, 0 은 서브에이전트를 끈다")
    void aFilledToolAndSubagentLimitOverridesTheDeploymentValue() {
        AtomicReference<LoopTuning> now = new AtomicReference<>(
                new LoopTuning(0, 3, 5, 0.8, LoopGuard.DEFAULT, 500, 0, 90));
        NativeLoopSettings settings = new NativeLoopSettings(24, 0.8, 100, 2, 1, 300).withTuning(now::get);

        NativeLoopSettings turn = settings.forTurn();

        assertThat(turn.maxToolCalls()).isEqualTo(500);
        assertThat(turn.maxSubagents()).isZero();
        assertThat(turn.subagentSeconds()).isEqualTo(90);
        assertThat(turn.subagentsEnabled()).isFalse();
        assertThat(turn.maxDepth()).isEqualTo(1);
    }

    @Test
    @DisplayName("도구 호출 시간 상한은 채운 값이 그 턴부터 서고, 0 은 제한 없음, 비운 칸은 배포 값이다")
    void theToolCallTimeLimitFollowsTheTuningOfTheTurn() {
        AtomicReference<LoopTuning> now = new AtomicReference<>(tuned(null));
        NativeLoopSettings settings = new NativeLoopSettings(24, 0.8).withTuning(now::get);

        assertThat(settings.forTurn().toolLimits()).isEqualTo(settings.toolLimits());
        now.set(tuned(3_600));
        assertThat(settings.forTurn().toolLimits().timeout()).isEqualTo(Duration.ofHours(1));
        now.set(tuned(0));
        assertThat(settings.forTurn().toolLimits().timeout()).isZero();
    }

    private static LoopTuning tuned(Integer toolTimeoutSeconds) {
        return new LoopTuning(0, 3, 5, 0.8, LoopGuard.DEFAULT, null, null, null, null, null, toolTimeoutSeconds);
    }
}
