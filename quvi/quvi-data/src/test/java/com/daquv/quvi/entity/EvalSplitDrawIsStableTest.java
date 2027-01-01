package com.daquv.quvi.entity;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import org.junit.jupiter.api.Test;

/**
 * Purpose: invariant — an Eval Case nobody placed is drawn to a side by its case_key alone, so it lands on the same side
 * every time it is asked, on every Version; about one case in five is heldOut; a side a person set wins over the draw.
 *
 * Rule: TI-I99
 */
class EvalSplitDrawIsStableTest {

    @Test
    void theSameKeyAlwaysDrawsTheSameSide() {
        for (int i = 0; i < 200; i++) {
            String key = UUID.randomUUID().toString();
            EvalSplit first = EvalSplit.of(null, key);
            assertThat(EvalSplit.of(null, key)).isEqualTo(first);
            assertThat(EvalSplit.of(null, key.toUpperCase())).as("case_key spelling does not move it").isEqualTo(first);
        }
    }

    @Test
    void aboutOneInFiveIsHeldOut() {
        int n = 5_000;
        int heldOut = 0;
        for (int i = 0; i < n; i++) {
            if (EvalSplit.of(null, UUID.randomUUID().toString()) == EvalSplit.HELD_OUT) heldOut++;
        }
        assertThat((double) heldOut / n).isBetween(0.17, 0.23);
    }

    @Test
    void aSideAPersonSetWinsOverTheDraw() {
        String key = keyDrawing(EvalSplit.HELD_OUT);

        assertThat(EvalSplit.of(null, key)).isEqualTo(EvalSplit.HELD_OUT);
        assertThat(EvalSplit.of(EvalSplit.TRAIN, key)).isEqualTo(EvalSplit.TRAIN);
        assertThat(EvalSplit.of(EvalSplit.HELD_OUT, keyDrawing(EvalSplit.TRAIN))).isEqualTo(EvalSplit.HELD_OUT);
    }

    @Test
    void aCaseWithoutAKeyIsTrain() {
        assertThat(EvalSplit.of(null, null)).isEqualTo(EvalSplit.TRAIN);
    }

    @Test
    void theWireSpellingsReadBack() {
        for (EvalSplit s : EvalSplit.values()) {
            assertThat(EvalSplit.parse(s.wire())).isEqualTo(s);
            assertThat(EvalSplit.parse(s.name())).isEqualTo(s);
        }
        assertThat(EvalSplit.parse("held-out")).isEqualTo(EvalSplit.HELD_OUT);
        assertThat(EvalSplit.parse("")).isNull();
        assertThat(EvalSplit.parse("test")).isNull();
    }

    private static String keyDrawing(EvalSplit side) {
        while (true) {
            String key = UUID.randomUUID().toString();
            if (EvalSplit.of(null, key) == side) return key;
        }
    }
}
