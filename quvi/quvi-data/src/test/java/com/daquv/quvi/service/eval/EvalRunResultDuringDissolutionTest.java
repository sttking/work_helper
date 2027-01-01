package com.daquv.quvi.service.eval;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.EvalRun;
import com.daquv.quvi.entity.EvalRunStatus;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.fixture.TestDatabases;
import com.daquv.quvi.repository.EvalRunRepository;
import com.daquv.quvi.repository.EvalRunResultRepository;
import com.daquv.quvi.repository.UniverseRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 해체 표시가 선 Universe 의 run 에는, 표시 전에 시작해 아직 도는 run 이라도 답을 맡지 않아 결과 행이 하나도
 * 쓰이지 않는다. 해체가 run 을 이미 지운 뒤 도착한 답도 맡지 않는다. 결과 행은 run 을 거쳐서만 Universe 에 닿아, 그 사이 쓴 행은
 * 재실행이 끝나도 남는다.
 *
 * <p>맡기는 자기 트랜잭션에서 커밋된다 — 테스트-관리 트랜잭션을 끄고, 만든 행은 끝나면 지운다.
 *
 * Rule: UNI-I12
 */
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@TestPropertySource(properties = TestDatabases.OWN + TestDatabases.ROLLBACK_OFF + TestDatabases.OPTIONS)
class EvalRunResultDuringDissolutionTest extends BaseIntegrationTest {

    @Autowired private EvalRunService evalRunService;
    @Autowired private EvalRunRepository evalRunRepository;
    @Autowired private EvalRunResultRepository evalRunResultRepository;
    @Autowired private UniverseRepository universeRepository;

    private final List<Universe> created = new ArrayList<>();

    @AfterEach
    void clean() {
        created.forEach(u -> evalRunService.deleteRunsByUniverseId(u.getUniverseId()));
        universeRepository.deleteAll(created);
    }

    @Test
    void aRunStartedBeforeTheMark_writesNoResultAfterIt() {
        Universe universe = newUniverse("dissolving-run");
        EvalRun run = startRun(universe.getUniverseId());
        assertThat(evalRunService.claimAnswer(run.getId(), 1).outcome()).isEqualTo(EvalRunService.Claim.CLAIMED);

        universe.markDeleting();
        universeRepository.saveAndFlush(universe);

        assertThat(evalRunService.claimAnswer(run.getId(), 2).outcome()).isEqualTo(EvalRunService.Claim.NOT_RUNNING);
        assertThat(evalRunResultRepository.countByRunId(run.getId())).isEqualTo(1L);
    }

    @Test
    void aRunTheTeardownAlreadyRemoved_takesNoResult() {
        Universe universe = newUniverse("removed-run");
        EvalRun run = startRun(universe.getUniverseId());
        evalRunService.deleteRunsByUniverseId(universe.getUniverseId());

        assertThat(evalRunService.claimAnswer(run.getId(), 1).outcome()).isEqualTo(EvalRunService.Claim.NOT_RUNNING);
        assertThat(evalRunResultRepository.countByRunId(run.getId())).isZero();
    }

    @Test
    void aRunOfALiveUniverse_stillTakesResults() {
        Universe universe = newUniverse("live-run");
        EvalRun run = startRun(universe.getUniverseId());

        assertThat(evalRunService.claimAnswer(run.getId(), 1).outcome()).isEqualTo(EvalRunService.Claim.CLAIMED);

        assertThat(evalRunResultRepository.countByRunId(run.getId())).isEqualTo(1L);
    }

    private Universe newUniverse(String name) {
        Universe universe = universeRepository.save(Universe.builder().name(name).build());
        created.add(universe);
        return universe;
    }

    private EvalRun startRun(Long universeId) {
        return evalRunRepository.save(EvalRun.builder()
                .startedAt(LocalDateTime.now())
                .label("dissolution")
                .universeId(universeId)
                .totalCount(2).passCount(0).failCount(0)
                .status(EvalRunStatus.RUNNING)
                .build());
    }
}
