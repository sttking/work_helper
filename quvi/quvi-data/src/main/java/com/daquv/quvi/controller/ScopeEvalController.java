package com.daquv.quvi.controller;

import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.dto.eval.EvalCaseListResponse;
import com.daquv.quvi.dto.eval.EvalRunResultDto;
import com.daquv.quvi.dto.eval.EvalRunResultsPageDto;
import com.daquv.quvi.dto.eval.EvalRunSummaryDto;
import com.daquv.quvi.dto.eval.TurnOutcome;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.daquv.quvi.service.eval.EvalCrudService;
import com.daquv.quvi.service.eval.EvalRunService;
import com.daquv.quvi.util.PageBounds;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 자기 Universe 의 Eval Case·실행 이력·결과를 <b>읽는</b> 표면.
 *
 * <p>실행·중단·재개·피드백은 전부 POST 라 GET-only 인 이 prefix 에 안 들어온다 — 그것들은
 * {@link EvalExecutionController} 의 운영자 문턱 뒤에 남는다. "읽기 표면에서 실행만 되게 해달라" 는
 * 요구가 오면 그것은 이 표면의 확장이 아니라 새 결정이다.
 *
 * <p>invariant: 결과 행(gold·pred 결과와 그 미리보기)도, 그 행의 값을 인용하는 글(답·Result 축의 실패 사유·오류)도
 * 싣지 않는다 — 그 행은 운영자나 Eval Profile 로 돈 것이라 부른 사람의 Access Rule 을 거치지 않았다. 둘 다 운영자 문턱 뒤의
 * {@code /api/eval/**} 에만 있다.
 */
@RestController
@RequestMapping("/scope/evals")
@RequiredArgsConstructor
public class ScopeEvalController {

    private final EvalCrudService evalCrudService;
    private final EvalRunService evalRunService;
    private final UniverseScopeGuard scopeGuard;

    /** @param versionId 비우면 active main 의 Eval Case 다 */
    @GetMapping("/sql")
    public ResponseEntity<SuccessResponse<List<EvalCaseListResponse>>> getEvalCases(
            @RequestParam(required = false) Long versionId) {
        if (versionId != null) {
            scopeGuard.requireVersion(versionId);
        }
        return ResponseEntity.ok(SuccessResponse.success(
                evalCrudService.getEvalCases(scopeGuard.requireOwnUniverseId(), versionId)));
    }

    /** 케이스별 최신 결과. 결과 행은 읽지 않는다({@code ResultLoad.NONE}). */
    @GetMapping("/sql/latest-results")
    public ResponseEntity<SuccessResponse<List<EvalRunResultDto>>> getLatestResults(
            @RequestParam(required = false) Long versionId) {
        Long universeId = scopeGuard.requireOwnUniverseId();
        if (versionId != null) {
            scopeGuard.requireVersion(versionId);
        }
        return ResponseEntity.ok(SuccessResponse.success(
                withoutData(evalRunService.getLatestResultsPerTestWithBaseline(universeId, versionId,
                        EvalRunService.ResultLoad.NONE))));
    }

    @GetMapping("/sql/results/{resultId}")
    public ResponseEntity<SuccessResponse<EvalRunResultDto>> getResultDetail(@PathVariable Long resultId) {
        scopeGuard.requireTestResult(resultId);
        return ResponseEntity.ok(SuccessResponse.success(withoutData(evalRunService.getResultDetail(resultId))));
    }

    @GetMapping("/runs")
    public ResponseEntity<SuccessResponse<List<EvalRunSummaryDto>>> listRuns(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {
        Pageable pageable = PageBounds.of(Math.max(page, 0), Math.min(Math.max(size, 1), 200));
        return ResponseEntity.ok(SuccessResponse.success(
                evalRunService.listRunSummaries(scopeGuard.requireOwnUniverseId(), pageable)));
    }

    @GetMapping("/runs/{runId}/summary")
    public ResponseEntity<SuccessResponse<EvalRunSummaryDto>> getRunSummary(@PathVariable Long runId) {
        scopeGuard.requireEvalRun(runId);
        return ResponseEntity.ok(SuccessResponse.success(evalRunService.getRunSummary(runId)));
    }

    @GetMapping("/runs/{runId}/results")
    public ResponseEntity<SuccessResponse<EvalRunResultsPageDto>> getRunResults(
            @PathVariable Long runId,
            @RequestParam(defaultValue = "0") Long after,
            @RequestParam(defaultValue = "20") int size) {
        scopeGuard.requireEvalRun(runId);
        EvalRunResultsPageDto page = evalRunService.getResultsPage(runId, after, size);
        withoutData(page.getResults());
        return ResponseEntity.ok(SuccessResponse.success(page));
    }

    private static List<EvalRunResultDto> withoutData(List<EvalRunResultDto> results) {
        if (results != null) {
            results.forEach(ScopeEvalController::withoutData);
        }
        return results;
    }

    private static EvalRunResultDto withoutData(EvalRunResultDto result) {
        result.setGoldResult(null);
        result.setPredResult(null);
        result.setGoldResultPreview(null);
        result.setPredResultPreview(null);
        result.setFinalAnswer(null);
        result.setResultFailReason(null);
        result.setResultFailReasonText(null);
        // 답을 내지 못한 결과의 오류에는 답이 그대로 이어 붙는다.
        result.setErrorMessage(null);
        if (result.getTurnResults() != null) {
            for (TurnOutcome turn : result.getTurnResults()) {
                turn.setGoldResultPreview(null);
                turn.setPredResultPreview(null);
                turn.setFinalAnswer(null);
                turn.setResultFailReason(null);
                turn.setError(null);
            }
        }
        return result;
    }
}
