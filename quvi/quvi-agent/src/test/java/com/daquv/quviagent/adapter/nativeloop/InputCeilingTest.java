package com.daquv.quviagent.adapter.nativeloop;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/**
 * invariant — what a turn may feed the model is the window less what is kept for the answer; a model whose window the
 * output limit already fills (the default limit on a small window) gets half the window, never zero, so compaction
 * still has a threshold to act on.
 */
class InputCeilingTest {

    @Test
    void theCeilingIsTheWindowLessTheOutputReserve() {
        assertThat(NativeLoopSession.inputCeiling(131_072, 32_768)).isEqualTo(98_304);
    }

    @Test
    void anOutputLimitThatFillsTheWindowLeavesHalfTheWindow() {
        assertThat(NativeLoopSession.inputCeiling(32_768, 32_768)).isEqualTo(16_384);
        assertThat(NativeLoopSession.inputCeiling(16_000, 32_768)).isEqualTo(8_000);
    }
}
