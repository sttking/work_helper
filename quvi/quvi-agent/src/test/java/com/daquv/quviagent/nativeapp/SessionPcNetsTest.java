package com.daquv.quviagent.nativeapp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;

/**
 * invariant — turning a conversation's network through the PC on twice is one row, and turning it off removes that row only.
 *
 * Rule: SHL-C10
 */
class SessionPcNetsTest {

    private final QuringSessionPcNetRepository rows = mock(QuringSessionPcNetRepository.class);
    private final NativeLinks links = mock(NativeLinks.class);
    private final SessionPcNets nets = new SessionPcNets(rows, links, org.mockito.Mockito.mock(jakarta.persistence.EntityManager.class));

    @Test
    void turningItOnTwiceIsOneRowAndOffRemovesIt() {
        when(rows.existsById("s1")).thenReturn(false, true);

        nets.set("s1", true);
        nets.set("s1", true);
        nets.set("s1", false);

        verify(rows).save(any(QuringSessionPcNet.class));
        verify(rows).deleteById("s1");
        verify(rows, never()).deleteById("s2");
    }
}
