package com.daquv.quvi.service.approval;

import com.daquv.quvi.exception.ApprovalRefusal;
import com.daquv.quvi.service.nl2sql.Nl2sqlResultStorageService;
import com.daquv.quvi.service.nl2sql.Nl2sqlResultStorageService.ItemIndexEntry;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — Masking Release 의 신청은 질문한 사람 본인이 그 Universe 에서 답받은 turn 의 행이 남은 결과 항목만 가리킨다. 남의 turn 과
 * 없는 turn 은 같은 거절이라 workflowId 가 있는지가 드러나지 않고, 다른 Universe 에서 답한 turn 이나 행이 남지 않은 항목은 결과가 없는 것이다. 표가 Hide from everyone 말고는 가리는 컬럼이 없는 항목은 풀 것이 없다.
 */
class DefaultReleaseTargetsTest {

    private static final String ASKER = "asker";
    private static final String TURN = "turn-1";

    private final Nl2sqlResultStorageService results = mock(Nl2sqlResultStorageService.class);
    private final DefaultReleaseTargets targets = new DefaultReleaseTargets(results);

    private static ItemIndexEntry entry(int index, Integer rowCount) {
        return new ItemIndexEntry(index, true, false, "load", false, rowCount, 1L);
    }

    @Test
    void someoneElsesTurnAndAMissingTurnAreTheSameRefusal() {
        when(results.isOwnedBy(TURN, "other")).thenReturn(false);
        when(results.isOwnedBy("missing", ASKER)).thenReturn(false);

        assertThat(targets.refusal("other", TURN, 0)).contains(ApprovalRefusal.NOT_ASKER);
        assertThat(targets.refusal(ASKER, "missing", 0)).contains(ApprovalRefusal.NOT_ASKER);
        assertThat(targets.refusal(ASKER, null, 0)).contains(ApprovalRefusal.NOT_ASKER);
        assertThat(targets.refusal(ASKER, "  ", 0)).contains(ApprovalRefusal.NOT_ASKER);
    }

    @Test
    void aTurnAnsweredInAnotherUniverseHasNoResultHere() {
        when(results.isOwnedBy(TURN, ASKER)).thenReturn(true);
        when(results.answeredInUniverseOf(TURN, ASKER)).thenReturn(false);

        assertThat(targets.refusal(ASKER, TURN, 0)).contains(ApprovalRefusal.NO_SUCH_RESULT);
    }

    @Test
    void anItemWithoutRowsOrOutsideTheIndexHasNoResult() {
        when(results.isOwnedBy(TURN, ASKER)).thenReturn(true);
        when(results.answeredInUniverseOf(TURN, ASKER)).thenReturn(true);
        when(results.readItemIndexEntry(TURN, 0)).thenReturn(Optional.of(entry(0, null)));
        when(results.readItemIndexEntry(TURN, 5)).thenReturn(Optional.empty());

        assertThat(targets.refusal(ASKER, TURN, 0)).contains(ApprovalRefusal.NO_SUCH_RESULT);
        assertThat(targets.refusal(ASKER, TURN, 5)).contains(ApprovalRefusal.NO_SUCH_RESULT);
    }

    @Test
    void anItemWithRowsOfTheAskersOwnTurnCanBeRequested() {
        when(results.isOwnedBy(TURN, ASKER)).thenReturn(true);
        when(results.answeredInUniverseOf(TURN, ASKER)).thenReturn(true);
        when(results.readItemIndexEntry(TURN, 2)).thenReturn(Optional.of(entry(2, 40)));
        when(results.masksBeyondRecord(eq(TURN), eq(2), anyBoolean())).thenReturn(true);

        assertThat(targets.refusal(ASKER, TURN, 2)).isEmpty();
    }

    @Test
    void anItemWhoseTableHidesNothingTheRecordDoesNotHideHasNothingToRelease() {
        when(results.isOwnedBy(TURN, ASKER)).thenReturn(true);
        when(results.answeredInUniverseOf(TURN, ASKER)).thenReturn(true);
        when(results.readItemIndexEntry(TURN, 2)).thenReturn(Optional.of(entry(2, 40)));
        when(results.masksBeyondRecord(eq(TURN), eq(2), anyBoolean())).thenReturn(false);

        assertThat(targets.refusal(ASKER, TURN, 2)).contains(ApprovalRefusal.NOTHING_MASKED);
    }
}
