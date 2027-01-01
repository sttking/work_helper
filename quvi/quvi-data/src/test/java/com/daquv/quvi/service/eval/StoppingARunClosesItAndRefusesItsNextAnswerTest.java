package com.daquv.quvi.service.eval;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.EvalRun;
import com.daquv.quvi.entity.EvalRunStatus;
import com.daquv.quvi.fixture.TestDatabases;
import com.daquv.quvi.repository.EvalRunRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — stopping an agent-driven run closes its RUNNING row as CANCELLED, whoever opened it, and the
 * agent's next answer to it is refused. A run that already ended is left as it is.
 *
 * Rule: TI-I57
 */
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@TestPropertySource(properties = TestDatabases.OWN + TestDatabases.ROLLBACK_OFF + TestDatabases.OPTIONS)
class StoppingARunClosesItAndRefusesItsNextAnswerTest extends BaseIntegrationTest {

    private static final Long UNIVERSE = 970201L;

    @Autowired private EvalRunService evalRunService;
    @Autowired private EvalRunRepository evalRunRepository;

    // startRun commits in its own transaction — remove what this class made so other classes on the DB do not see it.
    private final List<Long> started = new ArrayList<>();

    @AfterEach
    void clean() {
        started.forEach(evalRunService::deleteRun);
    }

    @Test
    void aRunningRunIsClosedAsCancelledAndTakesNoMoreAnswers() {
        Long runId = open();
        assertThat(evalRunService.claimAnswer(runId, 1).outcome()).isEqualTo(EvalRunService.Claim.CLAIMED);

        boolean closed = evalRunService.markCancelledIfRunning(runId);

        assertThat(closed).isTrue();
        assertThat(evalRunRepository.findById(runId).orElseThrow().getStatus()).isEqualTo(EvalRunStatus.CANCELLED);
        assertThat(evalRunService.claimAnswer(runId, 2).outcome()).isEqualTo(EvalRunService.Claim.NOT_RUNNING);
    }

    @Test
    void aRunThatAlreadyEndedIsNotTouched() {
        Long runId = open();
        evalRunService.markError(runId);

        boolean closed = evalRunService.markCancelledIfRunning(runId);

        assertThat(closed).isFalse();
        assertThat(evalRunRepository.findById(runId).orElseThrow().getStatus()).isEqualTo(EvalRunStatus.ERROR);
    }

    private Long open() {
        EvalRun run = evalRunService.startRun("tester", UNIVERSE, null, "stop-test", 2, null, null);
        started.add(run.getId());
        return run.getId();
    }
}
