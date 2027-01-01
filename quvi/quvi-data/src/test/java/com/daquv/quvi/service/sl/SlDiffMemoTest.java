package com.daquv.quvi.service.sl;

import com.daquv.quvi.dto.sl.SlDiffResult;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — merge 한 요청 안에서만 같은 두 version 의 diff 를 다시 계산하지 않고, 그 밖이나 version 을 고친
 * 뒤에는 다시 계산한다.
 */
class SlDiffMemoTest {

    private final AtomicInteger computed = new AtomicInteger();

    private final Supplier<SlDiffResult> compute = () -> {
        computed.incrementAndGet();
        return SlDiffResult.builder().build();
    };

    @Test
    void computesOncePerPairInsideAScope() {
        try (SlDiffMemo.Scope scope = SlDiffMemo.open()) {
            SlDiffResult first = SlDiffMemo.diff(1L, 2L, compute);
            SlDiffResult again = SlDiffMemo.diff(1L, 2L, compute);
            SlDiffMemo.diff(3L, 2L, compute);

            assertThat(again).isSameAs(first);
            assertThat(computed).hasValue(2);
        }
    }

    @Test
    void neverRemembersOutsideAScope() {
        SlDiffMemo.diff(1L, 2L, compute);
        SlDiffMemo.diff(1L, 2L, compute);
        try (SlDiffMemo.Scope scope = SlDiffMemo.open()) {
            SlDiffMemo.diff(1L, 2L, compute);
        }
        SlDiffMemo.diff(1L, 2L, compute);

        assertThat(computed).hasValue(4);
    }

    @Test
    void recomputesAfterEitherVersionIsWritten() {
        try (SlDiffMemo.Scope scope = SlDiffMemo.open()) {
            SlDiffMemo.diff(1L, 2L, compute);
            SlDiffMemo.diff(5L, 6L, compute);
            SlDiffMemo.forget(2L);
            SlDiffMemo.diff(1L, 2L, compute);
            SlDiffMemo.diff(5L, 6L, compute);

            assertThat(computed).hasValue(3);
        }
    }

    @Test
    void aNestedScopeSharesTheOuterAndLeavesItOpen() {
        try (SlDiffMemo.Scope outer = SlDiffMemo.open()) {
            SlDiffMemo.diff(1L, 2L, compute);
            try (SlDiffMemo.Scope inner = SlDiffMemo.open()) {
                SlDiffMemo.diff(1L, 2L, compute);
            }
            SlDiffMemo.diff(1L, 2L, compute);

            assertThat(computed).hasValue(1);
        }
    }
}
