package com.daquv.quviagent.runtime;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.runtime.loop.LoopBudget;

/** invariant — 자식의 몫은 부모의 남은 한도에서 떼어 가고, 못 쓴 몫만 돌아온다. */
class LoopBudgetTest {

    private static final Instant FAR = Instant.now().plusSeconds(3600);

    @Test
    void aLoanComesOutOfTheParentAndIsCappedByWhatRemains() {
        LoopBudget parent = LoopBudget.root(10, null);

        LoopBudget child = parent.lend(100, FAR);

        assertThat(child.remainingToolCalls()).isEqualTo(10);
        assertThat(parent.remainingToolCalls()).isZero();
        assertThat(parent.lend(1, FAR)).isNull();
        assertThat(parent.tryToolCall()).isFalse();
    }

    @Test
    void onlyTheUnusedPartIsGivenBackAndOnlyOnce() {
        LoopBudget parent = LoopBudget.root(10, null);
        LoopBudget child = parent.lend(6, FAR);
        child.tryToolCall();
        child.tryToolCall();

        child.giveBack();
        child.giveBack();

        assertThat(parent.remainingToolCalls()).isEqualTo(8);
        assertThat(child.tryToolCall()).isFalse();
    }

    @Test
    void aChildNeverOutlivesTheParentsDeadline() {
        Instant parentDeadline = Instant.now().plusSeconds(5);
        LoopBudget parent = LoopBudget.root(10, parentDeadline);

        LoopBudget child = parent.lend(3, FAR);

        assertThat(child.deadline()).isEqualTo(parentDeadline);
        assertThat(LoopBudget.root(10, Instant.now().minusSeconds(1)).lend(3, FAR)).isNull();
    }
}
