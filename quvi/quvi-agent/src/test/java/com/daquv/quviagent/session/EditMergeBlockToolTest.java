package com.daquv.quviagent.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.relay.CardSecrets;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.runtime.tool.ToolResponse;
import com.daquv.quviagent.store.SessionMergeBlocks;
import com.daquv.quviagent.store.SessionStore.SessionInfo;

/**
 * invariant — a conversation's merge block changes only through a confirmation card, and only for the person who made
 * the conversation.
 *
 * Rule: SBX-I20
 */
class EditMergeBlockToolTest {

    private final SessionMergeBlocks blocks = mock(SessionMergeBlocks.class);
    private final SessionService sessions = mock(SessionService.class);
    private final ToolGate gate = mock(ToolGate.class);

    private String call(String person, String op) {
        return new EditMergeBlockTool(blocks, sessions, gate, "s1", person)
                .execute(null, "c1", EditMergeBlockTool.NAME, Map.of("op", op));
    }

    private void madeBy(String owner, String participant) {
        SessionInfo info = mock(SessionInfo.class);
        when(info.ownerId()).thenReturn(owner);
        when(sessions.find("s1", participant)).thenReturn(Optional.of(info));
    }

    @Test
    void aRefusedCardLeavesTheBlockOn() {
        madeBy("user1", "user1");
        when(blocks.isOn("s1")).thenReturn(true);
        when(gate.confirmThenWrite(any(), anyString(), anyString(), any(ConfirmCard.class), any()))
                .thenReturn("rejected");

        assertThat(call("user1", "off")).isEqualTo("rejected");

        verify(blocks, never()).set("s1", false);
    }

    @Test
    @SuppressWarnings("unchecked")
    void theSwitchMovesOnlyInsideTheApprovedWrite() {
        madeBy("user1", "user1");
        when(blocks.isOn("s1")).thenReturn(true);
        when(gate.confirmThenWrite(any(), anyString(), eq(EditMergeBlockTool.NAME), any(ConfirmCard.class), any()))
                .thenAnswer(asked -> ((Function<CardSecrets, String>) asked.getArgument(4)).apply(CardSecrets.NONE));

        call("user1", "off");

        verify(blocks).set("s1", false);
    }

    @Test
    void anotherParticipantCannotSwitchIt_andReadingAsksNothing() {
        madeBy("user1", "user2");
        when(blocks.isOn("s1")).thenReturn(true);

        assertThat(ToolResponse.errorCode(call("user2", "off"))).isEqualTo(ToolResponse.PRECONDITION_NOT_MET);
        assertThat(call("user2", "read")).contains("true");

        verifyNoInteractions(gate);
    }
}
