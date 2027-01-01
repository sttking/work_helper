package com.daquv.quviagent.store;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.adapter.event.WorkflowStatus;

/**
 * incident — 2026-12-25: with the process limit reached, writing a turn's start fails with an Error, not an exception. The turn
 * has to count as unwritten, or the words that opened it are answered as sent though the conversation does not have them.
 */
class TurnStartLostToAnErrorTest {

    @Test
    void aStartLostToAnErrorCountsAsAFailedWriteAndTheTurnEndsAsFailed() {
        OutOfMemoryError noThread = new OutOfMemoryError("unable to create native thread");
        DbSessionStore store = mock(DbSessionStore.class);
        doThrow(noThread).when(store).startWorkflow(anyString(), anyString(), anyString(), anyLong(), any());
        doThrow(noThread).when(store).markWorkflow(anyString(), anyString());
        List<OrchestratorEvent> shown = new ArrayList<>();
        DbWorkflowLog log = new DbWorkflowLog(store, new SessionFeed(), "c-1", "w-1", "ada", shown::add, true);

        log.emit(new OrchestratorEvent.WorkflowStarted("w-1"));
        assertThat(log.failed()).isTrue();

        log.emit(new OrchestratorEvent.WorkflowCompleted("w-1", WorkflowStatus.COMPLETED, null));
        assertThat(shown).last().isInstanceOfSatisfying(OrchestratorEvent.WorkflowCompleted.class,
                end -> assertThat(end.status()).isEqualTo(WorkflowStatus.FAILED));
    }
}
