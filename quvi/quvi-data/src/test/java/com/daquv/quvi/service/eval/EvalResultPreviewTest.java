package com.daquv.quvi.service.eval;

import com.daquv.quvi.BaseUniverseIntegrationTest;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.dto.eval.EvalComparisonResult;
import com.daquv.quvi.dto.eval.ResultPreview;
import com.daquv.quvi.dto.eval.EvalRunResultDto;
import com.daquv.quvi.dto.eval.TurnOutcome;
import com.daquv.quvi.entity.EvalRun;
import com.daquv.quvi.entity.EvalRunResult;
import com.daquv.quvi.entity.EvalRunStatus;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.config.InstanceIdProvider;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.EvalRunRepository;
import com.daquv.quvi.repository.EvalRunResultRepository;
import com.daquv.quvi.repository.EvalRunResultToolCallRepository;
import com.daquv.quvi.repository.EvalRunResultToolCallStepRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.atrest.StoredValueCipher;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: property — eval 결과 조회의 3-tier 로드 계약(payload 상한)을 잠근다.
 *          <ul>
 *            <li>NONE (페이지 진입 latest-results): 결과 행·preview 를 아예 싣지 않는다 — 진입 payload 를
 *                0 행으로, quvi 힙에서 gold/pred text_store 읽기까지 없앤다. 결과표는 펼침 시 on-demand.
 *            <li>PREVIEW (목록/run-detail getResultsPage·getTestStatus 도구): 잘린 preview(상위 5 + 하위 5 +
 *                totalRows)만, full 배열 생략. 개수는 preview.totalRows 단일 소스. run-detail 페이지 payload 를
 *                결과당 상수 상한으로 묶어 프록시 WebClient buffer 초과(케이스 개수 × 배열 곱셈)를 막는다.
 *            <li>FULL (단건 더보기 getResultDetail): full 배열 + preview, 단 full 배열은 detail-max-rows 로 cap.
 *                cap 초과 시 앞 N행만, 전체 개수는 preview.totalRows 로 판별.
 *          </ul>
 *          이 경계가 풀리면(진입/목록이 full 배열을 다시 싣거나 FULL cap 이 사라지면) 케이스가 많거나 gold 가
 *          큰 run 에서 응답이 폭증해 web_quvi 힙이 터진다(OOM/500/connection-reset 회귀 방지).
 *
 * <p>text_store 를 실제로 왕복시킨다(mock 아님) — preview/개수가 저장된 gold/pred JSON 에서 정확히
 * 유도되는지, NONE 이 그 읽기를 건너뛰는지 검증하기 위함.
 *
 * Rule: SE-A2, TI-I6, TI-I6b
 */
class EvalResultPreviewTest extends BaseUniverseIntegrationTest {

    @Override
    protected List<Integer> connectionIdsUnderTest() {
        return List.of((int) DB);
    }

    private static final Integer DB = 99301;

    @Autowired private EvalRunRepository evalRunRepository;
    @Autowired private EvalRunService evalRunService;
    @Autowired private EvalRunResultRepository evalRunResultRepository;
    @Autowired private EvalRunResultToolCallRepository toolCallRepository;
    @Autowired private EvalRunResultToolCallStepRepository toolCallStepRepository;
    @Autowired private TextStoreService textStoreService;
    @Autowired private LayerVersionRepository layerVersionRepository;
    @Autowired private EvalCaseVersionService evalCaseVersionService;
    @Autowired private StoredValueCipher storedValueCipher;
    @Autowired private InstanceIdProvider instanceIdProvider;

    @Test
    void previewLoad_shipsCappedPreview_omitsFullArrays_countIsTotalRows() {
        // given: gold 12행 / pred 3행 을 가진 결과 1건
        Long runId = newRun();
        EvalAnswers.answer(evalRunService, evalRunResultRepository, runId, 1, "q",
                EvalComparisonResult.builder()
                        .overallPassed(true)
                        .goldResult(rows(12))
                        .predResult(rows(3))
                        .build());

        // when: PREVIEW 경로 (getTestStatus 도구) — 2-arg 오버로드 default = PREVIEW
        EvalRunResultDto dto = evalRunService.getLatestResultsPerTestWithBaseline(universeIdFor(DB), null).stream()
                .filter(d -> Integer.valueOf(1).equals(d.getEvalCaseId()))
                .findFirst().orElseThrow();

        // then: full 배열은 생략, preview(상위 5 + 하위 5)만, 개수는 totalRows 단일 소스
        assertThat(dto.getGoldResult()).isNull();
        assertThat(dto.getPredResult()).isNull();
        assertThat(dto.getGoldResultPreview().getTotalRows()).isEqualTo(12);
        assertThat(dto.getGoldResultPreview().getHead()).hasSize(5);
        assertThat(dto.getGoldResultPreview().getTail()).hasSize(5);
        // 10행 이하는 head 에 전체, tail 은 빈다 (잘림 없음)
        assertThat(dto.getPredResultPreview().getTotalRows()).isEqualTo(3);
        assertThat(dto.getPredResultPreview().getHead()).hasSize(3);
        assertThat(dto.getPredResultPreview().getTail()).isEmpty();
    }

    @Test
    void noneLoad_omitsPreviewAndArrays_keepsLightweightFields() {
        // given: gold 12행 / pred 3행 + gold SQL 을 가진 결과 1건
        Long runId = newRun();
        EvalAnswers.answer(evalRunService, evalRunResultRepository, runId, 1, "q",
                EvalComparisonResult.builder()
                        .overallPassed(true)
                        .goldSql("SELECT 1")
                        .goldResult(rows(12))
                        .predResult(rows(3))
                        .build());

        // when: 페이지 진입 경로 (NONE) — 결과 행을 읽지도 싣지도 않는다
        EvalRunResultDto dto = evalRunService
                .getLatestResultsPerTestWithBaseline(universeIdFor(DB), null, EvalRunService.ResultLoad.NONE).stream()
                .filter(d -> Integer.valueOf(1).equals(d.getEvalCaseId()))
                .findFirst().orElseThrow();

        // then: full 배열·preview 둘 다 null (결과 미로딩), 그러나 경량 필드(gold SQL)는 present
        assertThat(dto.getGoldResult()).isNull();
        assertThat(dto.getPredResult()).isNull();
        assertThat(dto.getGoldResultPreview()).isNull();
        assertThat(dto.getPredResultPreview()).isNull();
        assertThat(dto.getGoldSql()).isEqualTo("SELECT 1");
        assertThat(dto.getOverallPassed()).isTrue();
    }

    @Test
    void noneLoad_omitsPerTurnPreviews_keepsTurnSummaries() {
        // given: 턴마다 gold/pred 미리보기 행을 가진 멀티턴 결과 1건
        Long runId = newRun();
        EvalRunResult saved = EvalAnswers.answer(evalRunService, evalRunResultRepository, runId, 1, "q",
                EvalComparisonResult.builder()
                        .overallPassed(true)
                        .turnResults(List.of(turn(0, "SELECT 0"), turn(1, "SELECT 1")))
                        .build());

        // when: 페이지 진입 경로 (NONE)
        EvalRunResultDto dto = evalRunService
                .getLatestResultsPerTestWithBaseline(universeIdFor(DB), null, EvalRunService.ResultLoad.NONE).stream()
                .filter(d -> Integer.valueOf(1).equals(d.getEvalCaseId()))
                .findFirst().orElseThrow();

        // then: 턴 카드 재료(SQL·판정·행 수)는 싣되, 턴별 미리보기 행은 없다
        assertThat(dto.getTurnResults()).hasSize(2);
        assertThat(dto.getTurnResults()).allSatisfy(t -> {
            assertThat(t.getGoldResultPreview()).isNull();
            assertThat(t.getPredResultPreview()).isNull();
            assertThat(t.getGoldRowCount()).isEqualTo(12);
        });
        assertThat(dto.getTurnResults().get(1).getGoldSql()).isEqualTo("SELECT 1");

        // and: 턴 표는 단건 상세에서 on-demand 로 온다
        EvalRunResultDto detail = evalRunService.getResultDetail(saved.getId());
        assertThat(detail.getTurnResults().get(1).getGoldResultPreview().getTotalRows()).isEqualTo(12);
    }

    @Test
    void detailPath_shipsFullArrays_withPreview() {
        // given
        Long runId = newRun();
        EvalRunResult saved = EvalAnswers.answer(evalRunService, evalRunResultRepository, runId, 1, "q",
                EvalComparisonResult.builder()
                        .overallPassed(true)
                        .goldResult(rows(12))
                        .predResult(rows(3))
                        .build());

        // when: 상세 경로
        EvalRunResultDto dto = evalRunService.getResultDetail(saved.getId());

        // then: full 배열 유지 (+ preview 도 함께). 12행 < detail-max-rows 라 cap 무영향
        assertThat(dto.getGoldResult().rowCount()).isEqualTo(12);
        assertThat(dto.getPredResult().rowCount()).isEqualTo(3);
        assertThat(dto.getGoldResultPreview().getTotalRows()).isEqualTo(12);
    }

    @Test
    void resultsPage_shipsPreview_omitsFullArrays() {
        // given: gold 12행 / pred 3행 + gold SQL 을 가진 결과 1건
        Long runId = newRun();
        EvalAnswers.answer(evalRunService, evalRunResultRepository, runId, 1, "q",
                EvalComparisonResult.builder()
                        .overallPassed(true)
                        .goldSql("SELECT 1")
                        .goldResult(rows(12))
                        .predResult(rows(3))
                        .build());

        // when: run-detail 페이지네이션 경로 (프록시 WebClient buffer 상한 대상)
        EvalRunResultDto dto = evalRunService.getResultsPage(runId, 0L, 20).getResults().stream()
                .filter(d -> Integer.valueOf(1).equals(d.getEvalCaseId()))
                .findFirst().orElseThrow();

        // then: full 배열은 생략(FULL 복귀 회귀 차단), preview·경량 필드는 present
        assertThat(dto.getGoldResult()).isNull();
        assertThat(dto.getPredResult()).isNull();
        assertThat(dto.getGoldResultPreview().getTotalRows()).isEqualTo(12);
        assertThat(dto.getPredResultPreview().getTotalRows()).isEqualTo(3);
        assertThat(dto.getGoldSql()).isEqualTo("SELECT 1");
    }

    @Test
    void detailPath_capsFullRowsAtMax_totalRowsPreserved() {
        // given: cap 5 인 인스턴스에 gold 8행 / pred 2행 저장 (전량 10001 행 생성 회피). 공유 bean 은 건드리지 않는다
        EvalRunService capped = new EvalRunService(evalRunRepository, evalRunResultRepository, toolCallRepository,
                toolCallStepRepository, textStoreService, layerVersionRepository, evalCaseVersionService,
                storedValueCipher, instanceIdProvider, 5);
        Long runId = newRun();
        EvalRunResult saved = EvalAnswers.answer(capped, evalRunResultRepository, runId, 1, "q",
                EvalComparisonResult.builder()
                        .overallPassed(true)
                        .goldResult(rows(8))
                        .predResult(rows(2))
                        .build());

        // when: 더보기(FULL) 경로
        EvalRunResultDto dto = capped.getResultDetail(saved.getId());

        // then: cap 초과(gold 8행)는 앞 5행(head-only)으로 잘리되, 전체 개수는 preview.totalRows 로 보존
        SqlResult gold = dto.getGoldResult();
        assertThat(gold.rowCount()).isEqualTo(5);
        assertThat(gold.value(gold.rows().get(0), "c")).isEqualTo(0);   // head-first (앞에서부터)
        assertThat(dto.getGoldResultPreview().getTotalRows()).isEqualTo(8);
        // cap 이하(pred 2행)는 그대로
        assertThat(dto.getPredResult().rowCount()).isEqualTo(2);
    }

    @Test
    void detail_missingResult_throwsNotFound() {
        assertThatThrownBy(() -> evalRunService.getResultDetail(999999L))
                .isInstanceOf(BusinessException.class);
    }

    private Long newRun() {
        EvalRun run = evalRunRepository.save(EvalRun.builder()
                .startedAt(LocalDateTime.now())
                .universeId(universeIdFor(DB))
                .label("preview-test")
                .totalCount(0).passCount(0).failCount(0)
                .status(EvalRunStatus.COMPLETED)
                .build());
        return run.getId();
    }

    private static TurnOutcome turn(int index, String goldSql) {
        return TurnOutcome.builder()
                .turnIndex(index).goldSql(goldSql).predSql(goldSql)
                .overallPassed(true).resultPassed(true)
                .goldResultPreview(ResultPreview.of(rows(12))).predResultPreview(ResultPreview.of(rows(3)))
                .goldRowCount(12).predRowCount(3)
                .build();
    }

    private static SqlResult rows(int n) {
        List<Object[]> out = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            out.add(new Object[]{i});
        }
        return new SqlResult(List.of(new ColumnHeader("c", ColumnType.INTEGER)), out);
    }
}
