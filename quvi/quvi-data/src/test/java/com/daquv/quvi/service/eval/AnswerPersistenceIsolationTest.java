package com.daquv.quvi.service.eval;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.eval.EvalComparisonResult;
import com.daquv.quvi.entity.EvalRun;
import com.daquv.quvi.entity.EvalRunResult;
import com.daquv.quvi.entity.EvalRunStatus;
import com.daquv.quvi.repository.EvalRunRepository;
import com.daquv.quvi.repository.EvalRunResultRepository;
import com.daquv.quvi.service.TextStoreService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.mock.mockito.MockBean;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import com.daquv.quvi.fixture.TestDatabases;
import org.springframework.test.context.TestPropertySource;

/**
 * Purpose: incident — 2026-06-23 eval 고아 run (COMPLETED인데 결과 행 0건).
 *
 * <p>과거 결과 저장이 result 행 저장 + 여러 {@code text_store} write 를 한
 * {@code @Transactional(REQUIRES_NEW)} 트랜잭션에 묶어, 긴-텍스트 write 한 건만 throw해도
 * 이미 저장된 result 행까지 함께 롤백됐다. 그 예외는 batch 호출부에서 삼켜지고 run 은 메모리
 * 카운트로 COMPLETED 마감 → "COMPLETED인데 결과 0건" 고아 run 이 발생했다.
 *
 * <p>이 테스트는 영속 격리를 잠근다: text_store write 가 throw해도 ① result 행은 저장·반환되고
 * ② 예외가 호출부로 전파되지 않으며, 정상 경로에서 {@code countByRunId} 가 저장된 행 수를 그대로
 * 반영함을 검증한다. (TextStoreService 는 실패 주입을 위해 mock — 외부 의존성 모킹.)
 *
 * <p><b>한계</b>: {@code updateResultById} 의 행/text_store 독립 커밋 격리는 호출부가 ambient
 * 트랜잭션을 열지 않음을 전제로 한다. 이 테스트는 BaseIntegrationTest 의 {@code @Transactional} 아래에서 mock 으로 돌므로 그
 * 위상을 그대로 재현하지는 않는다 — "예외 미전파 + 행 보존" 행위 계약을 잠그는 용도다. ambient
 * 트랜잭션 부재 invariant 는 {@code EvalRunService.updateResultById} javadoc 으로 강제.
 */
@TestPropertySource(properties = TestDatabases.OWN + "save-result-isolation" + TestDatabases.OPTIONS)
class AnswerPersistenceIsolationTest extends BaseIntegrationTest {

    private static final Integer DB = 99202;

    @Autowired private EvalRunRepository evalRunRepository;
    @Autowired private EvalRunResultRepository evalRunResultRepository;
    @Autowired private EvalRunService evalRunService;

    @MockBean private TextStoreService textStoreService;

    @Test
    void textStoreWriteThrows_resultRowStillPersisted_andExceptionSwallowed() {
        // given: 모든 text_store write 가 실패하는 상황 (DB 장애 등)
        doThrow(new RuntimeException("text_store down"))
                .when(textStoreService).write(any(), anyString(), anyString(), anyString());
        Long runId = newRun();
        EvalComparisonResult r = EvalComparisonResult.builder()
                .overallPassed(false)
                .resultPassed(false)
                .goldSql("SELECT 1")        // text_store write 시도 → throw 유발
                .predSql("SELECT 2")
                .finalAnswer("answer text")
                .build();

        // when / then: 긴-텍스트 write 가 터져도 결과 저장은 정상 반환 (예외 미전파)
        EvalRunResult[] saved = new EvalRunResult[1];
        assertThatCode(() -> saved[0] =
                EvalAnswers.answer(evalRunService, evalRunResultRepository, runId, 1, "질문 텍스트", r))
                .doesNotThrowAnyException();

        // and: result 행은 보존된다 (롤백되지 않음) — 고아 run 의 근본 원인 제거
        assertThat(saved[0]).isNotNull();
        assertThat(saved[0].getId()).isNotNull();
        EvalRunResult reloaded = evalRunResultRepository.findById(saved[0].getId()).orElse(null);
        assertThat(reloaded).isNotNull();
        assertThat(reloaded.getRunId()).isEqualTo(runId);
        assertThat(reloaded.getEvalCaseId()).isEqualTo(1);
        assertThat(evalRunResultRepository.countByRunId(runId)).isEqualTo(1L);
    }

    @Test
    void normalPath_countPersistedResults_reflectsPersistedRows() {
        // given: text_store write 는 no-op(mock). 결과 2건 저장.
        Long runId = newRun();
        EvalAnswers.answer(evalRunService, evalRunResultRepository, runId, 1, "q1",
                EvalComparisonResult.builder().overallPassed(true).build());
        EvalAnswers.answer(evalRunService, evalRunResultRepository, runId, 2, "q2",
                EvalComparisonResult.builder().overallPassed(false).build());

        // then: 평가 건수 == 영속 행 수 (status 정합 판단의 근거)
        assertThat(evalRunService.countPersistedResults(runId)).isEqualTo(2L);
    }

    private Long newRun() {
        EvalRun run = evalRunRepository.save(EvalRun.builder()
                .startedAt(LocalDateTime.now())
                .label("isolation-test")
                // 평가 실행은 범위 단위다 — 이 테스트가 보는 것은 아니지만 축 없이는 태어나지 않는다.
                .universeId(1L)
                .totalCount(0).passCount(0).failCount(0)
                .status(EvalRunStatus.RUNNING)
                .build());
        return run.getId();
    }
}
