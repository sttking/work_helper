package com.daquv.quviagent.areas;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.relay.ConfirmCard;

/**
 * invariant — the changes on a card are the whole of what is written: a value stands to its last character, and two values that
 * differ only far in are a change. A secret stands as the mark its area gives, never as a value.
 *
 * Rule: QRG-I4
 */
class AreaSupportTest {

    private static final String SAME = "x".repeat(400);

    @Test
    void aValueThatDiffersOnlyAfterItsFirst300CharactersIsAChange_shownWhole() {
        List<ConfirmCard.Change> changes = AreaSupport.list();

        AreaSupport.changedNamed(changes, "body", "Body", SAME + " keep the rows", SAME + " delete the rows");
        AreaSupport.changedNamed(changes, "note", "Note", SAME, SAME);

        assertThat(changes).singleElement().satisfies(c -> {
            assertThat(c.target()).isEqualTo("body");
            assertThat(c.shown().from()).isEqualTo(SAME + " keep the rows");
            assertThat(c.shown().to()).isEqualTo(SAME + " delete the rows");
        });
    }
}
