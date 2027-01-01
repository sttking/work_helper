package com.daquv.quvi.service.eval;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Limit;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quvi.service.agent.NodeEffort;
import com.daquv.quvi.service.sql.mask.MaskingView;
import com.daquv.quvi.service.sql.mask.MaskingViewer;
import com.daquv.quvi.service.sql.mask.SensitiveMasker;
import com.daquv.quvi.dto.agent.UserQuestion;
import com.daquv.quvi.dto.eval.MaskDisplay;
import com.daquv.quvi.config.InstanceIdProvider;
import com.daquv.quvi.dto.eval.ResultPreview;
import com.daquv.quvi.dto.eval.EvalComparisonResult;
import com.daquv.quvi.dto.eval.EvalRunConditionDto;
import com.daquv.quvi.dto.eval.EvalRunResultDto;
import com.daquv.quvi.dto.eval.EvalRunResultsPageDto;
import com.daquv.quvi.dto.eval.EvalRunSummaryDto;
import com.daquv.quvi.dto.eval.ToolCallStepRecord;
import com.daquv.quvi.dto.eval.ComparedColumn;
import com.daquv.quvi.dto.eval.OutcomeType;
import com.daquv.quvi.dto.eval.TurnOutcome;
import com.daquv.quvi.dto.eval.SqlEvalResult;
import com.daquv.quvi.dto.query.ExecutionRewrite;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.MaskFormat;
import com.daquv.quvi.dto.setting.Setting;
import com.daquv.quvi.entity.EvalRun;
import com.daquv.quvi.entity.EvalRunStatus;
import com.daquv.quvi.entity.EvalRunResult;
import com.daquv.quvi.entity.EvalRunResultToolCall;
import com.daquv.quvi.entity.EvalRunResultToolCallStep;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.UniverseStatus;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.RunFailedTest;
import com.daquv.quvi.repository.RunResultCount;
import com.daquv.quvi.repository.EvalRunRepository;
import com.daquv.quvi.repository.EvalRunResultRepository;
import com.daquv.quvi.repository.EvalRunResultToolCallRepository;
import com.daquv.quvi.repository.EvalRunResultToolCallStepRepository;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.service.atrest.StoredValueCipher;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.workflow.WorkflowTraceReader;
import com.daquv.quvi.util.JsonMappers;
import com.daquv.quvi.util.Utf8Text;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.Lists;

import lombok.extern.slf4j.Slf4j;

/**
 * eval run 의 결과 저장 + 조회/삭제 + retention cleanup. run 상태 전이는 {@link EvalRunLifecycle} 이 소유하고 여기는 트랜잭션 경계만 연다.
 *
 * 결과 데이터 휘발 문제를 해결하기 위해 각 batch run을 DB에 영속화한다.
 * 긴 텍스트(SQL/결과/fail reason)는 quvi_text_store 사용.
 *
 * Retention: 기본 30일/100개, universe 별로 적용. RUNNING 상태는 정리 대상에서 제외.
 */
@Slf4j
@Service
public class EvalRunService {

    public static final String FIELD_EVAL_SETTINGS = "eval_settings";
    public static final String FIELD_GOLD_SQL = "gold_sql";
    public static final String FIELD_PRED_SQL = "pred_sql";
    public static final String FIELD_GOLD_RESULT = "gold_result";
    public static final String FIELD_PRED_RESULT = "pred_result";
    // 영속 행이 detail cap 에서 잘렸을 때만 — preview 의 꼬리와 전체 행 수는 전량에서 와야 한다.
    public static final String FIELD_GOLD_RESULT_TAIL = "gold_result_tail";
    public static final String FIELD_PRED_RESULT_TAIL = "pred_result_tail";
    public static final String FIELD_RESULT_FAIL_REASON = "result_fail_reason";
    public static final String FIELD_TIME_FAIL_REASON = "time_fail_reason";
    public static final String FIELD_TRAJECTORY_FAIL_REASON = "trajectory_fail_reason";
    // 판정 상세·오류 문구의 at-rest 암호화본 — 민감 컬럼에 닿은 결과만 쓴다({@link #SEALED_IN_TEXT_STORE}).
    public static final String FIELD_VERDICT_DETAIL = "verdict_detail";
    public static final String FIELD_ERROR_MESSAGE = "error_message";
    /** 비교 전 정규화 기록(JSON 문자열 배열) — 판정과 짝이라 판정 옆에 남는다. 없으면 미저장. */
    public static final String FIELD_NORMALIZATIONS = "normalizations";
    /** 비교한 열(List<ComparedColumn>) JSON — 열 이름뿐이라 봉하지 않는다. 열 대조까지 가지 않았으면 미저장. */
    public static final String FIELD_COMPARED_COLUMNS = "compared_columns";
    public static final String FIELD_FINAL_ANSWER = "final_answer";
    // input_question 은 길이 무제한 — 컬럼이 아니라 text_store(EVAL_RUN_RESULT) 에 저장.
    public static final String FIELD_INPUT_QUESTION = "input_question";
    // pred = agent 가 작성한 원문. 옛 run 의 FIELD_PRED_SQL 에는 <b>실행문</b>이 들어있어 키를 나눴다 —
    // 같은 키를 재사용하면 과거 결과가 원문인 척 보인다. 읽을 때 이 키가 없으면 옛 키로 폴백한다.
    public static final String FIELD_PRED_AUTHORED_SQL = "pred_authored_sql";
    // pred 변형 내역(List<ExecutionRewrite>) JSON. 날짜 토큰 + SL 전개 + RLS 주입.
    public static final String FIELD_PRED_REWRITES = "pred_rewrites";
    // gold 치환 내역(List<ExecutionRewrite>) JSON. 치환 0건이면 미저장.
    // gold_sql 은 치환 전이라 이게 없으면 재실행 없이는 무엇으로 풀렸는지 알 수 없다 — 날짜 토큰은 실행 날짜에 따라
    // 풀려 사후 재현이 보장되지 않으므로 실행 시점에 남긴다.
    public static final String FIELD_GOLD_REWRITES = "gold_rewrites";
    // 화면의 「실행문」 — 이름 해석을 마친 권한 셰이핑 전 본문. 셰이핑본은 남기지 않는다(DB 도구에 붙이면 술어가
    // 두 벌 겹친다). 원문 + 변형 목록으로는 되돌릴 수 없다 — SL 전개 결과는 위치가 정해지고 날짜 토큰은 사후 재현이
    // 보장되지 않는다. 이 키가 없는 옛 run 은 빈 채로 읽는다.
    public static final String FIELD_GOLD_UNSHAPED_SQL = "gold_unshaped_sql";
    public static final String FIELD_PRED_UNSHAPED_SQL = "pred_unshaped_sql";
    // 멀티턴 턴별 요약(List<TurnOutcome>) JSON. 단일 턴이면 null 로 미저장.
    public static final String FIELD_TURN_RESULTS = "turnResults";
    // 대체 gold 로 통과시킨 그 대체 gold 의 이유 — 번호는 행의 matched_gold_variant 다. 저작 글에 길이 상한이 없어 행의 칸에 두지
    // 않는다. 케이스에 평문으로 저장된 저작 글이라 봉하지 않는다.
    public static final String FIELD_MATCHED_GOLD_REASON = "matched_gold_reason";
    /** 채점 화면이 이 결과를 사람에게 낼 때의 Masking 재료(열람자별 두 벌). 원본 값을 담고 있어 늘 at-rest 암호화한다. */
    public static final String FIELD_MASK_DISPLAY = "maskDisplay";

    // 길이가 고정된 컬럼에서는 잘린 암호문을 못 연다 — 민감 컬럼에 닿은 결과의 판정 상세·오류 문구는 text_store 에
    // 두고 컬럼엔 이 표지만 남긴다. 비워 두지 않는 이유: 미판정 확정이 빈 오류 칸을 "되물음 미응답" 으로 덮는다.
    static final String SEALED_IN_TEXT_STORE = "[at-rest 암호화]";

    /** Trajectory 한 걸음의 인자 — entity 는 step 자신({@code "{resultId}:{turnIndex}:{seq}"})이다. */
    public static final String FIELD_STEP_ARGUMENTS = "arguments";

    private static final int DEFAULT_RETENTION_DAYS = 30;
    private static final int DEFAULT_RETENTION_MAX_RUNS = 100;
    private static final ObjectMapper OBJECT_MAPPER = JsonMappers.DEFAULT;

    private final EvalRunRepository evalRunRepository;
    private final EvalRunResultRepository evalRunResultRepository;
    private final EvalRunResultToolCallRepository toolCallRepository;
    private final EvalRunResultToolCallStepRepository toolCallStepRepository;
    private final TextStoreService textStoreService;
    private final LayerVersionRepository layerVersionRepository;
    private final EvalCaseVersionService evalCaseVersionService;
    // 민감 컬럼에 닿은 결과의 답변·결과 표·턴별 결과를 at-rest 암호화하고, 읽을 때 연다.
    private final StoredValueCipher storedValueCipher;
    private final EvalRunLifecycle lifecycle;
    // run 시작·마감 시각과 retention 기준 시각을 같은 시계로 잰다. JVM 기본 zone 을 따른다 — 배포는 TZ 로 정한다.
    private final Clock clock;
    // 채점 화면을 여는 사람의 Masking 판정 — 결과를 읽을 때마다 묻는다. 요청 스레드의 신원·묶음을 읽으므로 그 스레드에서만 부른다.
    private final Supplier<MaskingView> viewer;

    /**
     * FULL(더보기/getResultDetail) 응답의 gold/pred 배열 행수 상한. 초과 시 앞 N행만 싣고
     * 나머지는 자른다(전체 개수는 {@code *ResultPreview.totalRows} 로 판별). 행은 진단용 sample 이므로
     * lossy 허용 — 비교/eval·text_store 영속 행은 이 cap 과 무관하게 full.
     */
    // 생성자로 받는다 — 필드 주입이면 Spring 밖에서 조립한 인스턴스의 상한이 0 이 되어 결과 표가 빈 채로 저장된다.
    private final int detailMaxRows;

    @Autowired
    public EvalRunService(EvalRunRepository evalRunRepository,
                          EvalRunResultRepository evalRunResultRepository,
                          EvalRunResultToolCallRepository toolCallRepository,
                          EvalRunResultToolCallStepRepository toolCallStepRepository,
                          TextStoreService textStoreService,
                          LayerVersionRepository layerVersionRepository,
                          EvalCaseVersionService evalCaseVersionService,
                          StoredValueCipher storedValueCipher,
                          InstanceIdProvider instanceIdProvider,
                          @Value("${app.eval.detail-max-rows:200}") int detailMaxRows) {
        this(evalRunRepository, evalRunResultRepository, toolCallRepository, toolCallStepRepository,
                textStoreService, layerVersionRepository, evalCaseVersionService, storedValueCipher,
                instanceIdProvider, detailMaxRows, Clock.systemDefaultZone(), MaskingViewer::currentView);
    }

    EvalRunService(EvalRunRepository evalRunRepository,
                   EvalRunResultRepository evalRunResultRepository,
                   EvalRunResultToolCallRepository toolCallRepository,
                   EvalRunResultToolCallStepRepository toolCallStepRepository,
                   TextStoreService textStoreService,
                   LayerVersionRepository layerVersionRepository,
                   EvalCaseVersionService evalCaseVersionService,
                   StoredValueCipher storedValueCipher,
                   InstanceIdProvider instanceIdProvider,
                   int detailMaxRows, Clock clock) {
        this(evalRunRepository, evalRunResultRepository, toolCallRepository, toolCallStepRepository,
                textStoreService, layerVersionRepository, evalCaseVersionService, storedValueCipher,
                instanceIdProvider, detailMaxRows, clock, MaskingViewer::currentView);
    }

    EvalRunService(EvalRunRepository evalRunRepository,
                   EvalRunResultRepository evalRunResultRepository,
                   EvalRunResultToolCallRepository toolCallRepository,
                   EvalRunResultToolCallStepRepository toolCallStepRepository,
                   TextStoreService textStoreService,
                   LayerVersionRepository layerVersionRepository,
                   EvalCaseVersionService evalCaseVersionService,
                   StoredValueCipher storedValueCipher,
                   InstanceIdProvider instanceIdProvider,
                   int detailMaxRows, Clock clock, Supplier<MaskingView> viewer) {
        this.evalRunRepository = evalRunRepository;
        this.evalRunResultRepository = evalRunResultRepository;
        this.toolCallRepository = toolCallRepository;
        this.toolCallStepRepository = toolCallStepRepository;
        this.textStoreService = textStoreService;
        this.layerVersionRepository = layerVersionRepository;
        this.evalCaseVersionService = evalCaseVersionService;
        this.storedValueCipher = storedValueCipher;
        this.detailMaxRows = detailMaxRows;
        this.clock = clock;
        this.lifecycle = new EvalRunLifecycle(evalRunRepository, evalRunResultRepository, textStoreService,
                instanceIdProvider, clock);
        this.viewer = viewer;
    }

    /**
     * 결과 DTO 로드 깊이 — 결과 행(gold/pred) text_store 읽기·직렬화 범위를 결정한다.
     * <ul>
     *   <li>{@code NONE}: 결과 행을 아예 읽지 않는다(GOLD_RESULT/PRED_RESULT text_store skip).
     *       full 배열·preview 둘 다 null, 턴별 미리보기도 null. 페이지 진입(latest-results) 경로 — 결과표는 펼침 시
     *       {@code getResultDetail} 로 on-demand 로딩하므로 진입 payload·quvi 힙 읽기를 없앤다.
     *   <li>{@code PREVIEW}: 결과 행을 읽어 잘린 {@link ResultPreview}(5/5 + totalRows)만 싣는다.
     *       full 배열은 null. 목록/run-detail(getResultsPage)·ReadEval view status 내부 도구 — 개수(previewTotal)만
     *       필요하고, 페이지 payload 를 결과당 상수 상한으로 묶어 프록시 WebClient buffer 초과를 막는다.
     *   <li>{@code FULL}: full gold/pred 배열({@link #detailMaxRows} 로 cap) + preview 모두 싣는다.
     *       단건 상세(getResultDetail) 더보기 경로 — 한 케이스만 on-demand.
     * </ul>
     */
    public enum ResultLoad { NONE, PREVIEW, FULL }

    /**
     * Run 생성 (status=RUNNING). main 트랜잭션과 분리해 batch 도중 예외에도 살아남게 한다.
     *
     * <p>{@code versionId} 가 null 이면 지금의 현재 main 에 묶는다 — 비워 두면 main 이 전진한 뒤 그 결과가 돈 적 없는
     * main 의 결과로 읽힌다. main 이 없는 Universe 에서만 비어 남는다.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public EvalRun startRun(String triggeredBy, Long universeId, Long versionId, String label,
                            Integer totalCount, Object evalSettingsSnapshot, String effortPreset) {
        return lifecycle.startRun(triggeredBy, universeId, viewVersionOf(universeId, versionId), label,
                totalCount, evalSettingsSnapshot, effortPreset);
    }

    /**
     * 판정·소요 컬럼을 채운다 — 최초 저장과 되물음 재개의 갱신이 같은 열을 같은 규칙으로 쓰게. totalToolCalls 는 두 경로의
     * 규칙이 달라(재개는 더한다) 여기 두지 않는다.
     */
    private void applyAxes(EvalRunResult entity, EvalComparisonResult r) {
        entity.setResultPassed(r.getResultPassed());
        entity.setResultVerdict(r.getResultVerdict());
        entity.setVerdictDetail(forColumn(r.getVerdictDetail(), 4000, r));
        entity.setTimePassed(r.getTimePassed());
        entity.setTrajectoryPassed(r.getTrajectoryPassed());
        entity.setOverallPassed(r.getOverallPassed());
        entity.setNl2sqlTimeMs(r.getNl2sqlTimeMs());
        entity.setSqlExecTimeMs(r.getSqlExecTimeMs());
        // 밖의 agent 가 걸린 시간을 밝히지 않았으면 모른다 — 0 으로 적으면 비용이 없던 것으로 읽힌다.
        entity.setTotalTimeMs(r.isExecutionTimeUnknown() ? null : r.getExecutionTimeMs());
        entity.setErrorMessage(forColumn(r.getErrorMessage(), 2000, r));
    }

    /**
     * 결과 행에 딸린 짧은 값을 채운다. 비어 오면 지우지 않는다 — 되물음 재개의 갱신은 Profile·재료를 다시 싣지 않을 수 있고, 그때
     * 처음 저장한 값과 남아 있는 재료가 그대로 읽혀야 한다.
     */
    private static void applyOwnedValues(EvalRunResult entity, EvalComparisonResult r) {
        if (r.getEvalProfile() != null && !r.getEvalProfile().isBlank()) {
            entity.setEvalProfile(r.getEvalProfile());
        }
        if (r.getMatchedGoldVariant() != null) {
            entity.setMatchedGoldVariant(r.getMatchedGoldVariant());
        }
        if (r.getInputTokens() != null) {
            entity.setInputTokens(r.getInputTokens());
        }
        if (r.getOutputTokens() != null) {
            entity.setOutputTokens(r.getOutputTokens());
        }
        // 재료는 행보다 늦게 따로 커밋된다 — 그 write 만 실패하면 표·답·사유가 재료 없이 남는다. 행에 표시를 세워 두면 다시 열 때
        // 재료를 못 찾은 결과가 전부 가려진다(대화 결과가 판정보다 먼저 봉인 표시를 세우는 것과 같다).
        if (r.getOperatorMask() != null || r.getUserMask() != null) {
            entity.setMaskingMaterialRequired(Boolean.TRUE);
        }
    }

    /**
     * 결과 하나의 긴-텍스트를 text_store 에 쓴다. write 가 (entity,field) 단위 replace 라 재개의 갱신도 이 메서드로 덮어쓴다
     * — 두 경로의 키 구성이 다르면 같은 행을 두 화면이 다르게 읽는다.
     */
    private void writeResultTexts(String resultId, String inputQuestion, EvalComparisonResult r) {
        writeIfNotBlank(resultId, FIELD_INPUT_QUESTION, inputQuestion);
        writeIfNotBlank(resultId, FIELD_GOLD_SQL, r.getGoldSql());
        writeIfNotBlank(resultId, FIELD_PRED_AUTHORED_SQL, r.getPredSql());
        writeIfNotBlank(resultId, FIELD_GOLD_UNSHAPED_SQL, r.getGoldUnshapedSql());
        writeIfNotBlank(resultId, FIELD_PRED_UNSHAPED_SQL, r.getPredUnshapedSql());
        writeIfNotBlank(resultId, FIELD_FINAL_ANSWER, answerForStorage(r));
        writeIfNotBlank(resultId, FIELD_RESULT_FAIL_REASON, forRecord(r.getResultFailReason(), r));
        writeIfNotBlank(resultId, FIELD_TIME_FAIL_REASON, forRecord(r.getTimeFailReason(), r));
        writeIfNotBlank(resultId, FIELD_TRAJECTORY_FAIL_REASON, forRecord(r.getTrajectoryFailReason(), r));
        if (r.isSensitiveTouched()) {
            writeIfNotBlank(resultId, FIELD_VERDICT_DETAIL, forRecord(r.getVerdictDetail(), r));
            writeIfNotBlank(resultId, FIELD_ERROR_MESSAGE, forRecord(r.getErrorMessage(), r));
        }
        writeNormalizations(resultId, r);
        writeResultJson(resultId, FIELD_COMPARED_COLUMNS, ComparedColumn.of(r.getEvalResult()), false);
        if (r.getGoldRewrites() != null && !r.getGoldRewrites().isEmpty()) {
            writeResultJson(resultId, FIELD_GOLD_REWRITES, r.getGoldRewrites(), false);
        }
        if (r.getPredRewrites() != null && !r.getPredRewrites().isEmpty()) {
            writeResultJson(resultId, FIELD_PRED_REWRITES, r.getPredRewrites(), false);
        }
        // 결과 표(gold·pred)와 턴별 결과는 이 결과가 민감 컬럼에 닿았는가 하나로 함께 at-rest 암호화한다 — 채점 화면은
        // gold 표와 pred 표를 나란히 띄우고 턴별 결과에도 두 표의 표본과 답변이 들어 있어, 한쪽만 암호화하면 나머지 자리로 같은 값이 샌다.
        writeResultRows(resultId, FIELD_GOLD_RESULT, FIELD_GOLD_RESULT_TAIL, r.getGoldResult(), r.isSensitiveTouched());
        writeResultRows(resultId, FIELD_PRED_RESULT, FIELD_PRED_RESULT_TAIL, r.getPredResult(), r.isSensitiveTouched());
        // 멀티턴이면 턴별 요약을 JSON 으로 저장 (단일 턴은 null → 미저장 = 기존 경로와 동일).
        writeResultJson(resultId, FIELD_TURN_RESULTS, r.getTurnResults(), r.isSensitiveTouched());
        if (r.getMatchedGoldVariant() != null) {
            writeMatchedGoldReason(resultId, r.getMatchedGoldReason());
        }
        writeMaskDisplay(resultId, r);
    }

    /**
     * 실행된 Trajectory을 행(순서·도구) + text_store(인자)로 다시 쓴다 — 재실행이 같은 result 행을 갱신하는
     * 경로와 최초 저장이 같은 자리를 쓰게 한다.
     *
     * <p>지우기를 <b>먼저</b> 한다: 재실행에서 호출 수가 줄면 옛 꼬리가 남아 Trajectory이 실제보다 길어진다.
     * counts 와 같은 best-effort 등급 — 실패해도 축 판정(컬럼)은 이미 확정돼 있다.
     */
    private void replaceToolCallSteps(Long resultId, List<ToolCallStepRecord> steps) {
        try {
            deleteToolCallSteps(resultId);
            if (steps == null || steps.isEmpty()) {
                return;
            }
            saveToolCallSteps(resultId, steps);
        } catch (RuntimeException ex) {
            log.warn("eval_run_result tool-call step 저장 실패 (resultId={}): {}", resultId, ex.getMessage(), ex);
        }
    }

    private void saveToolCallSteps(Long resultId, List<ToolCallStepRecord> steps) {
        List<EvalRunResultToolCallStep> rows = new ArrayList<>();
        for (ToolCallStepRecord step : steps) {
            rows.add(EvalRunResultToolCallStep.builder()
                    .resultId(resultId)
                    .turnIndex(step.getTurnIndex())
                    .seq(step.getSeq())
                    .toolName(truncate(step.getTool(), 200))
                    .refused(step.isRefused())
                    .build());
        }
        toolCallStepRepository.saveAll(rows);
        // 원본 인자가 아니라 가린 사본을 쓴다 — 인자는 ExecuteSql 문장을 실어 Masking 컬럼의 조건값과 결과에서 옮긴 값을 든다.
        // 이 사본은 quvi-data 가 다시 읽어 판정하지 않으므로 at-rest 암호화가 아니라 가려 적는다(대화 결과의 도구 이력과 같다).
        for (ToolCallStepRecord step : steps) {
            if (step.getMaskedArguments() == null || step.getMaskedArguments().isBlank()) continue;
            textStoreService.write(TextStoreEntityType.EVAL_RUN_RESULT_TOOL_CALL_STEP,
                    stepEntityId(resultId, step.getTurnIndex(), step.getSeq()),
                    FIELD_STEP_ARGUMENTS, step.getMaskedArguments());
        }
    }

    /**
     * Trajectory 행 + 그 인자 text_store 정리. <b>행을 읽어서</b> 인자를 지운다 — text_store 는 이 좌표를
     * 스스로 열거할 수 없으므로, 행을 먼저 지우면 인자가 고아로 남는다.
     */
    private void deleteToolCallSteps(Long resultId) {
        List<EvalRunResultToolCallStep> existing =
                toolCallStepRepository.findByResultIdOrderByTurnIndexAscSeqAsc(resultId);
        for (EvalRunResultToolCallStep step : existing) {
            textStoreService.deleteByEntity(TextStoreEntityType.EVAL_RUN_RESULT_TOOL_CALL_STEP,
                    stepEntityId(resultId, step.getTurnIndex(), step.getSeq()));
        }
        toolCallStepRepository.deleteByResultId(resultId);
    }

    /** 여러 result 의 Trajectory 정리 — 위와 같은 순서(인자 text_store 먼저, 행은 나중)를 묶음 문장으로 쓴다. */
    private void deleteToolCallSteps(List<Long> resultIds) {
        List<String> stepEntityIds = toolCallStepRepository.findByResultIdInOrderByTurnIndexAscSeqAsc(resultIds)
                .stream()
                .map(step -> stepEntityId(step.getResultId(), step.getTurnIndex(), step.getSeq()))
                .toList();
        textStoreService.deleteByEntityIds(TextStoreEntityType.EVAL_RUN_RESULT_TOOL_CALL_STEP, stepEntityIds);
        toolCallStepRepository.deleteByResultIdIn(resultIds);
    }

    /** Trajectory 한 걸음의 text_store 키 — 행 쪽 PK 가 복합이라 surrogate id 가 없다. */
    static String stepEntityId(Long resultId, Integer turnIndex, Integer seq) {
        return resultId + ":" + turnIndex + ":" + seq;
    }

    /** 밖의 agent 가 도는 run 에서 케이스 하나의 답을 맡은 결과. 맡았으면 {@code resultId} 가 판정을 기다리는(pending) 행이다. */
    public enum Claim { CLAIMED, ALREADY_ANSWERED, NOT_RUNNING }

    public record AnswerClaim(Claim outcome, Long resultId, long claimed) {
    }

    /**
     * 그 run 의 케이스 하나의 답을 맡는다 — run 행을 잠그고, 그 케이스에 행이 없을 때만 판정 없는(pending) 결과 행을 넣고 마지막 답
     * 시각을 고친 뒤 커밋한다. 잠금이 인스턴스를 넘어 맡기를 줄 세우므로 한 케이스에 행은 하나다. 채점은 이 트랜잭션 밖에서 하고
     * {@link #updateResultById} 로 그 행을 채운다 — 채점이 끝나지 못한 행은 pending 으로 남아 run 의 마감이 Fail 로 확정한다(TI-I60).
     *
     * @return {@code claimed} 는 맡은 뒤 그 run 의 결과 행 수(채점 중인 것 포함)
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public AnswerClaim claimAnswer(Long runId, Integer evalCaseId) {
        EvalRun run = evalRunRepository.lockForAnswer(runId).orElse(null);
        if (run == null || run.getStatus() != EvalRunStatus.RUNNING
                || evalRunRepository.countAcceptingResults(runId, UniverseStatus.DELETING) == 0) {
            return new AnswerClaim(Claim.NOT_RUNNING, null, 0);
        }
        if (evalRunResultRepository.existsByRunIdAndEvalCaseId(runId, evalCaseId)) {
            return new AnswerClaim(Claim.ALREADY_ANSWERED, null, evalRunResultRepository.countByRunId(runId));
        }
        EvalRunResult row = evalRunResultRepository.save(EvalRunResult.builder().runId(runId).evalCaseId(evalCaseId)
                .build());
        evalRunRepository.touchAnswer(runId, LocalDateTime.now(clock));
        return new AnswerClaim(Claim.CLAIMED, row.getId(), evalRunResultRepository.countByRunId(runId));
    }

    /** 밖의 agent 가 도는 run 을 열었다 — 마지막 답 시각을 연 때로 둔다(고아 판정의 마지막 활동). */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void markAnswerable(Long runId) {
        evalRunRepository.touchAnswer(runId, LocalDateTime.now(clock));
    }

    /**
     * {@link #claimAnswer} 가 맡은 행을 채점 결과로 채운다. 그 사이 run 이 마감됐으면(중지·고아 정리가 이 행을 Fail 로 확정했다)
     * 판정으로 덮고 건수를 다시 센다 — 늦게 온 답이 같은 케이스를 마치는 것이다(TI-I60).
     *
     * <p><b>영속 격리</b>: 메서드 레벨 트랜잭션을 두지 않는다. result 행 저장(Spring Data
     * {@code save} 자체 트랜잭션)과 각 {@code text_store} write({@link TextStoreService#write}
     * 자체 트랜잭션)·tool-call 저장이 각각 독립 커밋되게 해, 긴-텍스트 write 한 건이 throw해도
     * 이미 저장된 result 행이 롤백되지 않도록 한다. 긴-텍스트/tool-call write는 best-effort —
     * 실패해도 행은 보존하고 스택트레이스만 로깅한다.
     *
     * <p><b>함정</b>: result 행과 text_store write 를 한 트랜잭션(REQUIRES_NEW)으로 묶으면 text_store
     * write 실패가 result 행까지 롤백해 "COMPLETED 인데 결과 행 0건" 인 고아 run 이 남는다.
     * <b>전제</b>: 호출부가 ambient 트랜잭션을 열지 않아야 각 write 가 독립 커밋된다 — 호출부에
     * {@code @Transactional} 을 붙이지 말 것.
     */
    public void updateResultById(Long resultId, String inputQuestion, EvalComparisonResult r) {
        EvalRunResult entity = evalRunResultRepository.findById(resultId).orElseThrow(() ->
                new BusinessException(ExceptionMessage.NOT_FOUND, "EvalRunResult not found: " + resultId));
        entity.setWorkflowId(r.getWorkflowId());
        entity.setTotalToolCalls(r.getTotalToolCalls());
        applyAxes(entity, r);
        applyOwnedValues(entity, r);
        evalRunResultRepository.save(entity);
        writeResultTexts(String.valueOf(entity.getId()), inputQuestion, r);
        replaceToolCalls(entity.getId(), r.getToolCallCounts());
        replaceToolCallSteps(entity.getId(), r.getToolCallSteps());
        if (lifecycle.isFinished(entity.getRunId())) {
            lifecycle.recomputeRunCounts(entity.getRunId());
        }
    }

    /**
     * 대상 수만큼 답이 맡겨졌고 판정을 기다리는 행이 없으면 run 을 COMPLETED 로 마감한다 — run 행을 잠근 채 세고 마감하므로 두
     * 인스턴스가 함께 놓치거나 함께 마감하지 않는다. 마감했으면 true.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean finishWhenEveryAnswerIsJudged(Long runId, int targets) {
        EvalRun run = evalRunRepository.lockForAnswer(runId).orElse(null);
        if (run == null || run.getStatus() != EvalRunStatus.RUNNING
                || evalRunResultRepository.countByRunId(runId) < targets
                || evalRunResultRepository.countByRunIdAndOverallPassedIsNull(runId) > 0) {
            return false;
        }
        lifecycle.finishRun(runId, EvalRunStatus.COMPLETED);
        return true;
    }

    private void replaceToolCalls(Long resultId, Map<String, Integer> counts) {
        try {
            toolCallRepository.deleteByResultId(resultId);
            if (counts == null || counts.isEmpty()) {
                return;
            }
            List<EvalRunResultToolCall> rows = new ArrayList<>();
            for (Map.Entry<String, Integer> e : counts.entrySet()) {
                if (e.getKey() == null || e.getValue() == null) continue;
                rows.add(EvalRunResultToolCall.builder()
                        .resultId(resultId)
                        .toolName(truncate(e.getKey(), 200))
                        .callCount(e.getValue())
                        .build());
            }
            toolCallRepository.saveAll(rows);
        } catch (RuntimeException ex) {
            // best-effort — 집계는 축 컬럼이 소유하므로 결과가 흔들리지 않는다.
            log.warn("eval_run_result tool-call 저장 실패 (resultId={}): {}", resultId, ex.getMessage(), ex);
        }
    }

    /** Run 에 실제로 영속된 result 행 수 (status 정합 검증용 — 고아 run 판정). */
    @Transactional(readOnly = true)
    public long countPersistedResults(Long runId) {
        return evalRunResultRepository.countByRunId(runId);
    }

    /**
     * RUNNING 인 run 을 CANCELLED 로 마감한다. 이미 끝난 run 은 건드리지 않는다.
     *
     * @return 실제로 CANCELLED 로 바꿨으면 true
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean markCancelledIfRunning(Long runId) {
        return lifecycle.markCancelledIfRunning(runId);
    }

    /** Run 의 status 를 ERROR 로 표시한다. 아직 RUNNING 인 run 만 뒤집는다. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void markError(Long runId) {
        lifecycle.markError(runId);
    }

    /**
     * 마지막 활동이 {@code idleBefore} 보다 이른 RUNNING run 을 ERROR 로 마감한다 — 마감할지는 한 조건부 UPDATE 가 정한다.
     *
     * @return 이 호출이 마감했으면 true
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean markErrorIfIdle(Long runId, LocalDateTime idleBefore) {
        return lifecycle.markErrorIfIdle(runId, idleBefore);
    }

    @Transactional(readOnly = true)
    public Page<EvalRun> listRuns(Long universeId, Pageable pageable) {
        if (universeId != null) {
            return evalRunRepository.findByUniverseIdOrderByStartedAtDesc(
                    universeId, pageable);
        }
        return evalRunRepository.findAllByOrderByStartedAtDesc(pageable);
    }

    /**
     * Run history 리스트 행. pass/fail 카운트는 실제 persist 된 결과 행에서 재계산한다 —
     * 저장된 eval_run.pass_count/fail_count(실행 시점 in-memory 집계)를 그대로 쓰면 결과 행이
     * persist 안 된 run 에서 "카운트는 있는데 detail 결과는 0건" 모순이 노출된다(run 42).
     */
    @Transactional(readOnly = true)
    public List<EvalRunSummaryDto> listRunSummaries(Long universeId, Pageable pageable) {
        return summariesOf(listRuns(universeId, pageable).getContent());
    }

    // 최근 N 개 창에서 COMPLETED 를 고르면, 그 창이 돌거나 멈춘 run 으로 차 있을 때 끝난 run 이 있어도 놓친다.
    @Transactional(readOnly = true)
    public Optional<EvalRunSummaryDto> lastCompletedRunSummary(Long universeId) {
        return evalRunRepository.findFirstByUniverseIdAndStatusOrderByStartedAtDescIdDesc(
                        universeId, EvalRunStatus.COMPLETED)
                .map(run -> summariesOf(List.of(run)).get(0));
    }

    List<EvalRunSummaryDto> summariesOf(List<EvalRun> runs) {
        List<EvalRunSummaryDto> dtos = runs.stream()
                .map(EvalRunSummaryDto::from)
                .collect(Collectors.toList());
        overlayPersistedCounts(dtos);
        fillBranchInfo(dtos);
        return dtos;
    }

    /**
     * run 이 돌던 version 의 Branch 이름·순번을 dto 에 제자리 기록한다 — version row 를 run 수와 무관하게
     * 한 번에 읽는다.
     *
     * <p>merge 된 Branch 의 run 도 그 Branch 이름으로 보인다 — run 은 Branch 에 남고 닫힌 Branch 행도 남는다.
     * version 행을 사람이 지우면 run 도 함께 지워지므로 미해결 null 은 드물다.
     */
    public void fillBranchInfo(Collection<EvalRunSummaryDto> dtos) {
        Set<Long> versionIds = dtos.stream()
                .map(EvalRunSummaryDto::getVersionId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        Map<Long, LayerVersion> versions = new HashMap<>();
        if (!versionIds.isEmpty()) {
            for (LayerVersion v : layerVersionRepository.findAllById(versionIds)) {
                versions.put(v.getVersionId(), v);
            }
        }
        for (EvalRunSummaryDto dto : dtos) {
            if (dto.getVersionId() == null) {
                // version 미지정 run — main 으로 매핑되지만 어느 commit 인지는 남은 적이 없다.
                dto.setBranchName(LayerVersion.MAIN_BRANCH_NAME);
                continue;
            }
            LayerVersion v = versions.get(dto.getVersionId());
            if (v == null) continue;
            dto.setBranchName(v.getBranchName());
            dto.setVersionNumber(v.getVersion());
        }
    }

    /**
     * run 들의 실행 조건. 스냅샷이 없거나 읽히지 않는 run 은 결과에 없다 — 호출부가 "모름" 으로 낸다.
     */
    @Transactional(readOnly = true)
    public Map<Long, EvalRunConditionDto> readRunConditions(Collection<Long> runIds) {
        if (runIds == null || runIds.isEmpty()) {
            return Map.of();
        }
        List<String> entityIds = runIds.stream().map(String::valueOf).collect(Collectors.toList());
        Map<String, String> raw = textStoreService.readBatch(
                TextStoreEntityType.EVAL_RUN, entityIds, FIELD_EVAL_SETTINGS);
        Map<Long, String> presetOf = new HashMap<>();
        for (EvalRun run : evalRunRepository.findAllById(runIds)) {
            presetOf.put(run.getId(), run.getEffortPreset());
        }
        Map<Long, EvalRunConditionDto> out = new HashMap<>();
        for (Map.Entry<String, String> e : raw.entrySet()) {
            if (e.getValue() == null || e.getValue().isBlank()) {
                continue;
            }
            try {
                JsonNode node = OBJECT_MAPPER.readTree(e.getValue());
                out.put(Long.valueOf(e.getKey()), EvalRunConditionDto.builder()
                        .llmModelName(text(node, "llmModelName"))
                        .llmModelType(text(node, "llmModelType"))
                        .evalSettingsDigest(evalSettingsDigest(node))
                        .compare(valueFields(node.path("globalEvalSettings"), null))
                        .limits(valueFields(node, "globalMax"))
                        .effortPreset(presetOf.get(Long.valueOf(e.getKey())))
                        .nodeEfforts(node.has("nodeEfforts")
                                ? NodeEffort.parse(node.get("nodeEfforts").toString()) : null)
                        .mode(text(node, "mode"))
                        .client(clientOf(node.path("client")))
                        .build());
            } catch (Exception ex) {
                log.debug("run 실행 조건 스냅샷 파싱 실패 (runId={}): {}", e.getKey(), ex.getMessage());
            }
        }
        return out;
    }

    private static EvalRunConditionDto.Client clientOf(JsonNode node) {
        if (!node.isObject()) return null;
        return new EvalRunConditionDto.Client(text(node, "name"), text(node, "version"), text(node, "model"),
                text(node, "effort"));
    }

    private static String text(JsonNode node, String field) {
        JsonNode v = node.path(field);
        return v.isMissingNode() || v.isNull() ? null : v.asText();
    }

    /** 객체의 값 필드(null 제외)를 순서대로 — {@code prefix} 가 있으면 그 접두의 키만. 객체가 아니면 null. */
    private static Map<String, Object> valueFields(JsonNode node, String prefix) {
        if (!node.isObject()) return null;
        Map<String, Object> out = new LinkedHashMap<>();
        node.fields().forEachRemaining(f -> {
            JsonNode v = f.getValue();
            if (!v.isValueNode() || v.isNull() || (prefix != null && !f.getKey().startsWith(prefix))) return;
            out.put(f.getKey(), v.isBoolean() ? v.booleanValue() : v.isNumber() ? v.numberValue() : v.asText());
        });
        return out;
    }

    /** 평가 임계·상한을 한 줄로. 키를 열거하지 않고 스냅샷에 있는 것을 그대로 옮긴다. */
    private static String evalSettingsDigest(JsonNode snapshot) {
        List<String> parts = new ArrayList<>();
        JsonNode eval = snapshot.path("globalEvalSettings");
        if (eval.isObject()) {
            eval.fields().forEachRemaining(f -> {
                if (f.getValue().isValueNode() && !f.getValue().isNull()) {
                    parts.add(f.getKey() + "=" + f.getValue().asText());
                }
            });
        }
        snapshot.fields().forEachRemaining(f -> {
            if (f.getKey().startsWith("globalMax") && f.getValue().isValueNode() && !f.getValue().isNull()) {
                parts.add(f.getKey() + "=" + f.getValue().asText());
            }
        });
        return parts.isEmpty() ? null : String.join(" ", parts);
    }

    /**
     * run 별 실패 케이스의 evalCaseId. 삭제된 케이스는 빠지므로, 목록의 fail 카운트보다 적을 수 있다.
     */
    @Transactional(readOnly = true)
    public Map<Long, List<RunFailedTest>> findNotPassedTestsByRunIds(Collection<Long> runIds) {
        if (runIds == null || runIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, List<RunFailedTest>> out = new HashMap<>();
        for (RunFailedTest row : evalRunResultRepository.findNotPassedTestsByRunIds(runIds)) {
            out.computeIfAbsent(row.getRunId(), k -> new ArrayList<>()).add(row);
        }
        return out;
    }

    /**
     * 이 run 직전에 완료된 run 의 좌표. 같은 version 에 없으면 그 version 이 갈라져 나온 version 들을 가까운 것부터
     * 거슬러 오른다 — 갓 fork 한 Branch 의 첫 run 이 견줄 것은 fork 한 main 의 마지막 run 이다. 없으면 null.
     */
    @Transactional(readOnly = true)
    public Long findPreviousCompletedRunId(Long universeId, Long versionId, Long beforeRunId) {
        if (universeId == null || beforeRunId == null) {
            return null;
        }
        Long view = viewVersionOf(universeId, versionId);
        return previousCompletedOn(universeId, view, view == null ? List.of() : ancestorsOf(universeId, view),
                beforeRunId);
    }

    /**
     * {@link #findPreviousCompletedRunId} 를 여러 run 에 한 번에 — run id → 직전 완료 run id, 없는 run 은 빠진다.
     */
    @Transactional(readOnly = true)
    public Map<Long, Long> findPreviousCompletedRunIds(Collection<EvalRun> runs) {
        // 목록 한 page 가 run 마다 version 사슬을 다시 읽지 않게 — 사슬은 Universe 마다, 조상은 version 마다 한 번만 짓는다.
        Map<Long, Optional<Long>> mainOf = new HashMap<>();
        Map<Long, Map<Long, Long>> sourceOfByUniverse = new HashMap<>();
        Map<Long, List<Long>> ancestorsByVersion = new HashMap<>();
        Map<Long, Long> out = new HashMap<>();
        for (EvalRun run : runs) {
            Long universeId = run.getUniverseId();
            if (universeId == null || run.getId() == null) continue;
            Long view = run.getVersionId() != null ? run.getVersionId()
                    : mainOf.computeIfAbsent(universeId, this::currentMainVersionId).orElse(null);
            List<Long> ancestors = view == null ? List.of() : ancestorsByVersion.computeIfAbsent(view, v ->
                    ancestorsOf(v, sourceOfByUniverse.computeIfAbsent(universeId, this::sourceVersionsOf)));
            Long base = previousCompletedOn(universeId, view, ancestors, run.getId());
            if (base != null) out.put(run.getId(), base);
        }
        return out;
    }

    private Long previousCompletedOn(Long universeId, Long view, List<Long> ancestors, Long beforeRunId) {
        // 단계가 다른 run 과 견주면 고친 것과 상관없이 단계 차이가 나빠짐·나아짐으로 보인다 — 같은 단계의 run 만 고른다.
        String preset = effortPresetOf(beforeRunId);
        if (view == null) {
            // main 이 없는 Universe — 그 run 들은 version 이 비어 있다.
            return firstId(preset == null
                    ? evalRunRepository.findPreviousOnNoPresetWithoutVersion(
                            universeId, EvalRunStatus.COMPLETED, beforeRunId, PageRequest.of(0, 1))
                    : evalRunRepository.findPreviousOnPresetWithoutVersion(
                            universeId, EvalRunStatus.COMPLETED, beforeRunId, preset, PageRequest.of(0, 1)));
        }
        List<Long> lineage = new ArrayList<>();
        lineage.add(view);
        lineage.addAll(ancestors);
        for (Long v : lineage) {
            Long hit = firstId(preset == null
                    ? evalRunRepository.findPreviousOnNoPreset(
                            universeId, v, EvalRunStatus.COMPLETED, beforeRunId, PageRequest.of(0, 1))
                    : evalRunRepository.findPreviousOnPreset(
                            universeId, v, EvalRunStatus.COMPLETED, beforeRunId, preset, PageRequest.of(0, 1)));
            if (hit != null) {
                return hit;
            }
        }
        return null;
    }

    private static Long firstId(List<EvalRun> runs) {
        return runs.stream().findFirst().map(EvalRun::getId).orElse(null);
    }

    /** 그 run 이 돈 Effort Preset — 단계 없이 돌았거나 스냅샷이 없는 run 은 null. */
    @Transactional(readOnly = true)
    public String effortPresetOf(Long runId) {
        return evalRunRepository.findById(runId).map(EvalRun::getEffortPreset).orElse(null);
    }

    /**
     * {@code versionId} 가 갈라져 나온 version 들, 가까운 것부터 — Branch 는 fork(rebase 면 그 뒤) 한 main 을, merge 로
     * 선 main 은 그 Branch 를, 그 밖의 main 은 데이터를 물려준 main 을 가리킨다. 지워진 version 에서 사슬이 끊긴다.
     */
    List<Long> ancestorsOf(Long universeId, Long versionId) {
        if (versionId == null) {
            return List.of();
        }
        return ancestorsOf(versionId, sourceVersionsOf(universeId));
    }

    private Map<Long, Long> sourceVersionsOf(Long universeId) {
        Map<Long, Long> sourceOf = new HashMap<>();
        for (LayerVersion v : layerVersionRepository.findByUniverseIdOrderByVersionDesc(universeId)) {
            sourceOf.put(v.getVersionId(), v.getSourceVersionId());
        }
        return sourceOf;
    }

    private static List<Long> ancestorsOf(Long versionId, Map<Long, Long> sourceOf) {
        List<Long> out = new ArrayList<>();
        Set<Long> seen = new HashSet<>(List.of(versionId));
        Long next = sourceOf.get(versionId);
        while (next != null && sourceOf.containsKey(next) && seen.add(next)) {
            out.add(next);
            next = sourceOf.get(next);
        }
        return out;
    }

    /**
     * 한 run 의 전체 결과. version 스코프도, Branch 에 없는 케이스를 base 결과로 채우는 표시 전용
     * fallback 도 걸리지 않는다 — 좌표가 지목한 그 실행이 곧 모집단이다.
     */
    @Transactional(readOnly = true)
    public List<EvalRunResultDto> getRunResults(Long runId, ResultLoad load) {
        return buildResultDtos(getResults(runId), load);
    }

    /**
     * 결과 id 로 지목한 결과들. 순서는 보장하지 않고, 없는 id 는 빠진다. 출처 표시(origin·runStartedAt)는 채우지 않는다 —
     * 모집단은 {@code ResultLoad.NONE} 으로 읽고 몇 건만 더 깊이 읽을 때 쓴다.
     */
    @Transactional(readOnly = true)
    public List<EvalRunResultDto> getResultsByIds(Collection<Long> resultIds, ResultLoad load) {
        List<EvalRunResult> rows = new ArrayList<>();
        Lists.partition(new ArrayList<>(resultIds), TextStoreService.IN_CHUNK)
                .forEach(chunk -> rows.addAll(evalRunResultRepository.findAllById(chunk)));
        return buildResultDtos(rows, load);
    }

    /** version 의 Branch 이름. version 을 지목하지 않았으면(현재 main) "main". */
    @Transactional(readOnly = true)
    public String branchNameOf(Long versionId) {
        if (versionId == null) return LayerVersion.MAIN_BRANCH_NAME;
        return layerVersionRepository.findById(versionId).map(LayerVersion::getBranchName).orElse(null);
    }

    /** Run 메타 (결과 없이). 클라이언트 상세 모달 첫 로드용. */
    @Transactional(readOnly = true)
    public EvalRunSummaryDto getRunSummary(Long runId) {
        EvalRunSummaryDto dto = EvalRunSummaryDto.from(getRun(runId));
        overlayPersistedCounts(List.of(dto));
        fillBranchInfo(List.of(dto));
        dto.setSettingsSnapshot(readSettingsSnapshot(runId));
        return dto;
    }

    /**
     * 시작 시점 설정 스냅샷. 못 읽으면(예전 run·깨진 JSON) null — 이력 조회가 그것 때문에 실패하지
     * 않는다. 목록 경로가 이걸 안 부르는 이유는 run 당 text_store 읽기가 붙어서다.
     */
    private Map<String, Object> readSettingsSnapshot(Long runId) {
        String json = textStoreService.read(TextStoreEntityType.EVAL_RUN, String.valueOf(runId),
                FIELD_EVAL_SETTINGS);
        if (json == null || json.isBlank()) return null;
        try {
            return OBJECT_MAPPER.readValue(json, new TypeReference<Map<String, Object>>() {});
        } catch (JsonProcessingException e) {
            log.warn("eval-settings snapshot 역직렬화 실패 (runId={}): {}", runId, e.getMessage());
            return null;
        }
    }

    /**
     * pass/fail 카운트를 실제 persist 된 결과 행 기준으로 덮어쓴다. detail(results 엔드포인트)이
     * 보는 행과 list/summary 카운트가 항상 일치하도록 하는 read-side 정합 보정.
     *
     * <p>{@code totalCount}(시작 시점 스코프)는 건드리지 않는다 — pass+fail 와의 차이가
     * "실행/기록되지 않은 건수"(부분 저장 실패·취소·진행중)를 드러내는 신호가 된다.
     */
    private void overlayPersistedCounts(List<EvalRunSummaryDto> dtos) {
        if (dtos.isEmpty()) {
            return;
        }
        List<Long> runIds = dtos.stream()
                .map(EvalRunSummaryDto::getId)
                .filter(id -> id != null)
                .collect(Collectors.toList());
        if (runIds.isEmpty()) {
            return;
        }
        Map<Long, RunResultCount> byRun = evalRunResultRepository.aggregateCountsByRunIds(runIds).stream()
                .collect(Collectors.toMap(RunResultCount::getRunId, c -> c));
        for (EvalRunSummaryDto dto : dtos) {
            RunResultCount c = byRun.get(dto.getId());
            long pass = c != null && c.getPassCount() != null ? c.getPassCount() : 0L;
            long fail = c != null && c.getFailCount() != null ? c.getFailCount() : 0L;
            long grain = c != null && c.getGrainMismatchCount() != null ? c.getGrainMismatchCount() : 0L;
            long range = c != null && c.getRangeWiderCount() != null ? c.getRangeWiderCount() : 0L;
            long undecidable = c != null && c.getUndecidableCount() != null ? c.getUndecidableCount() : 0L;
            dto.setPassCount((int) pass);
            // Grain·Range·Undecidable는 overall 로는 false 지만 실패가 아니다 — 실패 칸에서 빼고 제 칸에 센다.
            dto.setFailCount((int) Math.max(0, fail - grain - range - undecidable));
            dto.setGrainMismatchCount((int) grain);
            dto.setRangeWiderCount((int) range);
            dto.setUndecidableCount((int) undecidable);
        }
    }

    /**
     * Run 의 결과를 id 오름차순으로 page-by-page 반환. after = 직전 페이지의 lastResultId
     * (첫 페이지는 0).
     *
     * 한 페이지의 byte 수가 WebClient buffer (default 10MB) 보다 충분히 작도록 size 를 보수적으로 잡는다.
     * 결과당 ~100KB (finalAnswer 포함 시) 가정에 size=20 이면 페이지당 ~2MB.
     */
    @Transactional(readOnly = true)
    public EvalRunResultsPageDto getResultsPage(Long runId, Long afterId, int size) {
        getRun(runId);  // 404 검증
        long total = evalRunResultRepository.countByRunId(runId);

        long after = afterId == null ? 0L : afterId;
        int clamped = Math.max(1, Math.min(size, 100));
        // +1 fetch 로 hasMore 판정
        List<EvalRunResult> page = evalRunResultRepository
                .findByRunIdAndIdGreaterThanOrderByIdAsc(runId, after, PageRequest.of(0, clamped + 1));
        boolean hasMore = page.size() > clamped;
        List<EvalRunResult> trimmed = hasMore ? page.subList(0, clamped) : page;

        // 목록/run-detail 소비자는 full gold/pred 배열을 쓰지 않는다(상세는 getResultDetail on-demand).
        // FULL 은 페이지 payload 를 결과 개수 × 결과당 배열 로 곱해 프록시 WebClient buffer 를 넘긴다 → PREVIEW.
        List<EvalRunResultDto> dtos = buildResultDtos(trimmed, ResultLoad.PREVIEW);
        Long lastId = trimmed.isEmpty() ? after : trimmed.get(trimmed.size() - 1).getId();
        return EvalRunResultsPageDto.builder()
                .results(dtos)
                .lastResultId(lastId)
                .hasMore(hasMore)
                .total(total)
                .build();
    }

    /**
     * 케이스별 마지막으로 알려진 판정 — {@code versionId} 의 Eval Case 행 id 로 키가 잡힌다. null 이면 현재 main.
     * 그 version 에서 돌지 않은 케이스는 갈라져 나온 version 의 판정이다({@link #getLatestResultsPerTestWithBaseline}).
     */
    @Transactional(readOnly = true)
    public Map<Integer, Boolean> latestOverallPassedByCase(Long universeId, Long versionId) {
        Map<Integer, Boolean> out = new LinkedHashMap<>();
        lineageLatestRows(universeId, versionId)
                .forEach((caseId, picked) -> out.put(caseId, picked.row().getOverallPassed()));
        return out;
    }

    private record Picked(EvalRunResult row, boolean current) {}

    /** {@link #lineageLatestRows} 의 결과 행만 — 행이 가리키는 Eval Case 는 {@code versionId} 의 것이 아닐 수 있다. */
    List<EvalRunResult> lineageLatestResultRows(Long universeId, Long versionId) {
        return lineageLatestRows(universeId, versionId).values().stream().map(Picked::row).toList();
    }

    /**
     * 케이스별 최신 결과 — {@code versionId} 에서 돈 것이 먼저고, 없는 케이스는 갈라져 나온 version 들에서 가까운
     * version 의 것으로 채운다. 같은 version 안에서는 최신이 이긴다. 가까운 쪽이 이기는 이유: 먼 version 에서
     * 더 늦게 돈 결과는 이 version 이 들인 편집을 거치지 않았다.
     */
    private Map<Integer, Picked> lineageLatestRows(Long universeId, Long versionId) {
        Long view = viewVersionOf(universeId, versionId);
        Map<Integer, Picked> byCase = new LinkedHashMap<>();
        translatedLatestRows(universeId, versionId, view)
                .forEach((caseId, row) -> byCase.put(caseId, new Picked(row, true)));
        List<Long> ancestors = ancestorsOf(universeId, view);
        if (view == null || ancestors.isEmpty()) {
            return byCase;
        }
        Map<Long, Integer> rankOfVersion = new HashMap<>();
        for (int i = 0; i < ancestors.size(); i++) {
            rankOfVersion.put(ancestors.get(i), i);
        }
        List<EvalRunResult> rows = new ArrayList<>();
        for (List<Long> chunk : Lists.partition(ancestors, TextStoreService.IN_CHUNK)) {
            rows.addAll(evalRunResultRepository.findLatestPerVersionAndTestByUniverseIdAndVersionIdIn(
                    universeId, chunk));
        }
        if (rows.isEmpty()) {
            return byCase;
        }
        Map<Long, Long> versionOfRun = new HashMap<>();
        List<Long> runIds = rows.stream().map(EvalRunResult::getRunId).distinct().toList();
        Lists.partition(runIds, TextStoreService.IN_CHUNK).forEach(chunk -> evalRunRepository.findAllById(chunk)
                .forEach(run -> versionOfRun.put(run.getId(), run.getVersionId())));
        Map<Integer, Integer> caseOf = evalCaseVersionService.translateToVersion(
                rows.stream().map(EvalRunResult::getEvalCaseId).filter(Objects::nonNull).collect(Collectors.toSet()),
                view);
        Map<Integer, EvalRunResult> nearest = new HashMap<>();
        for (EvalRunResult r : rows) {
            Integer caseId = r.getEvalCaseId() == null ? null : caseOf.get(r.getEvalCaseId());
            if (caseId == null || byCase.containsKey(caseId)) continue;
            nearest.merge(caseId, r, (a, b) -> {
                int ra = rankOfVersion.get(versionOfRun.get(a.getRunId()));
                int rb = rankOfVersion.get(versionOfRun.get(b.getRunId()));
                if (ra != rb) return ra < rb ? a : b;
                return a.getId() >= b.getId() ? a : b;
            });
        }
        nearest.forEach((caseId, row) -> byCase.put(caseId, new Picked(row, false)));
        return byCase;
    }

    /**
     * {@code scopeVersionId} 스코프의 케이스별 최신 결과 행을 {@code viewVersionId} 의 Eval Case 에 얹는다. 결과는
     * 그 run 의 version 행을 가리키지 않을 수 있으므로(version 미지정 run, merge 로 닫힌 Branch 의 run) case_key 로
     * 옮겨야 화면의 케이스와 맞는다.
     * 짝이 없는(그 version 에 없는) 케이스의 결과는 빠진다.
     */
    private Map<Integer, EvalRunResult> translatedLatestRows(Long universeId, Long scopeVersionId,
                                                             Long viewVersionId) {
        List<EvalRunResult> rows = latestResultRowsPerTest(universeId, scopeVersionId);
        Set<Integer> rowIds = rows.stream().map(EvalRunResult::getEvalCaseId)
                .filter(Objects::nonNull).collect(Collectors.toSet());
        Map<Integer, Integer> caseOf = viewVersionId == null
                ? rowIds.stream().collect(Collectors.toMap(id -> id, id -> id))
                : evalCaseVersionService.translateToVersion(rowIds, viewVersionId);
        // 둘이 같은 케이스로 모이면(옛 사본의 결과와 지금 사본의 결과) 나중 것이 최신이다.
        Map<Integer, EvalRunResult> byCase = new LinkedHashMap<>();
        for (EvalRunResult r : rows) {
            Integer caseId = r.getEvalCaseId() == null ? null : caseOf.get(r.getEvalCaseId());
            if (caseId == null) continue;
            byCase.merge(caseId, r, (a, b) -> a.getId() >= b.getId() ? a : b);
        }
        return byCase;
    }

    private Long viewVersionOf(Long universeId, Long versionId) {
        return versionId != null ? versionId : currentMainVersionId(universeId).orElse(null);
    }

    /**
     * 실행이 돌 version — 비었으면 그 Universe 의 지금 main. main 이 없으면 null. 준 version 이 그 Universe 의 것이
     * 아니면 거부한다 — run 은 {@code universeId} 로 열람이 갈리므로, 남의 version 으로 돈 결과가 이 Universe 의 run 으로 읽힌다.
     */
    @Transactional(readOnly = true)
    public Long runVersionOf(Long universeId, Long versionId) {
        if (versionId == null) {
            return currentMainVersionId(universeId).orElse(null);
        }
        requireVersionOf(universeId, versionId);
        return versionId;
    }

    /** 준 version 이 그 Universe 의 것이 아니면 거부한다 — 없으면 NOT_FOUND, 남의 것이면 INVALID_INPUT. */
    @Transactional(readOnly = true)
    public void requireVersionOf(Long universeId, Long versionId) {
        LayerVersion version = layerVersionRepository.findById(versionId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND,
                        "LayerVersion 을 찾을 수 없습니다: " + versionId));
        if (!Objects.equals(universeId, version.getUniverseId())) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "그 version 은 이 Universe 의 것이 아닙니다: versionId=" + versionId);
        }
    }

    /**
     * 케이스별 최신 결과 <b>행</b> — version 스코프 판정이 사는 단 하나의 자리다. DTO 가 필요 없는
     * 호출자(판정만 읽는 화면)가 text_store 로딩 없이 같은 스코프를 쓰게 하려고 갈라 둔다.
     *
     * <p>계약: {@code versionId} 가 null 이면 "version 미지정 = 현재 main" 이다. version 무관 전역 최신은
     * 어느 인자로도 나오지 않는다 — 그렇게 읽으면 다른 Branch·다른 사용자의 run 이 현재 version 의
     * 상태로 표시된다.
     */
    @Transactional(readOnly = true)
    public List<EvalRunResult> latestResultRowsPerTest(Long universeId, Long versionId) {
        Long view = viewVersionOf(universeId, versionId);
        if (view != null) {
            // version 이 빈 옛 run 은 현재 main 에도 넣지 않는다 — 어느 main 에서 돌았는지 모르니 current 로 보이면 돈 적
            // 없는 결과가 된다. 기동 이관이 그 run 을 시작 시점의 main 에 붙이면 사슬로 baseline 이 된다.
            return evalRunResultRepository.findLatestPerTestByUniverseIdAndVersionId(universeId, view);
        }
        // main 이 없는 Universe(SL 미생성)에 versionId 미지정 조회 — 그 run 들은 version 이 비어 있다.
        return evalRunResultRepository.findLatestPerTestByUniverseIdAndVersionIdIsNull(universeId);
    }

    /**
     * 단건 결과 상세 — full gold/pred 결과 행 포함. accordion 펼침 시 그 케이스만 on-demand 로 받는
     * best-effort 경로. 목록(latest-results)은 preview 만 싣고, 전체 표는 이 엔드포인트로 분리한다.
     */
    @Transactional(readOnly = true)
    public EvalRunResultDto getResultDetail(Long resultId) {
        EvalRunResult r = evalRunResultRepository.findById(resultId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND,
                        "EvalRunResult not found: " + resultId));
        return buildResultDtos(List.of(r), ResultLoad.FULL).get(0);
    }

    /** 이 Universe 의 현재 main(ACTIVE, branchName="main") versionId. */
    private Optional<Long> currentMainVersionId(Long universeId) {
        return layerVersionRepository
                .findByUniverseIdAndBranchNameAndStatus(
                        universeId,
                        LayerVersion.MAIN_BRANCH_NAME, LayerVersionStatus.ACTIVE)
                .map(LayerVersion::getVersionId);
    }

    /**
     * 케이스별 최신 결과 — {@code versionId}(null 이면 현재 main) 에서 돈 결과가 {@code "current"}, 그 version 에서
     * 돌지 않은 케이스는 갈라져 나온 version 들의 결과로 채워 {@code "baseline"} 이다. <b>display 전용</b> — 어떤
     * 행도 다른 version 으로 옮기거나 복사하지 않는다. baseline 은 이 version 의 편집을 검증한 결과가 아니다.
     */
    @Transactional(readOnly = true)
    public List<EvalRunResultDto> getLatestResultsPerTestWithBaseline(Long universeId, Long versionId) {
        return getLatestResultsPerTestWithBaseline(universeId, versionId, ResultLoad.PREVIEW);
    }

    @Transactional(readOnly = true)
    public List<EvalRunResultDto> getLatestResultsPerTestWithBaseline(
            Long universeId, Long versionId, ResultLoad load) {
        Map<Integer, Picked> byCase = lineageLatestRows(universeId, versionId);
        if (byCase.isEmpty()) return new ArrayList<>();
        Map<Long, Integer> caseByResult = new HashMap<>();
        Set<Long> currentResults = new HashSet<>();
        byCase.forEach((caseId, picked) -> {
            caseByResult.put(picked.row().getId(), caseId);
            if (picked.current()) currentResults.add(picked.row().getId());
        });
        List<EvalRunResultDto> dtos = new ArrayList<>(buildResultDtos(
                byCase.values().stream().map(Picked::row).collect(Collectors.toList()), load));
        dtos.forEach(d -> {
            d.setEvalCaseId(caseByResult.get(d.getId()));
            d.setOrigin(currentResults.contains(d.getId())
                    ? EvalRunResultDto.ORIGIN_CURRENT : EvalRunResultDto.ORIGIN_BASELINE);
        });
        labelRunSources(dtos);
        return dtos;
    }

    // 결과마다 그 run 의 시작 시각을, baseline 결과에는 그 run 의 Branch 이름을 단다 — 화면이 행의 출처를 말할 재료.
    private void labelRunSources(List<EvalRunResultDto> dtos) {
        List<Long> runIds = dtos.stream().map(EvalRunResultDto::getRunId).filter(Objects::nonNull).distinct().toList();
        Map<Long, EvalRun> runs = new HashMap<>();
        Lists.partition(runIds, TextStoreService.IN_CHUNK).forEach(chunk -> evalRunRepository.findAllById(chunk)
                .forEach(run -> runs.put(run.getId(), run)));
        List<Long> versionIds = dtos.stream()
                .filter(d -> EvalRunResultDto.ORIGIN_BASELINE.equals(d.getOrigin()))
                .map(d -> runs.get(d.getRunId()))
                .filter(Objects::nonNull)
                .map(EvalRun::getVersionId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        Map<Long, String> branchOf = new HashMap<>();
        Lists.partition(versionIds, TextStoreService.IN_CHUNK).forEach(chunk ->
                layerVersionRepository.findAllById(chunk).forEach(v -> branchOf.put(v.getVersionId(), v.getBranchName())));
        dtos.forEach(d -> {
            EvalRun run = runs.get(d.getRunId());
            if (run == null) return;
            d.setRunStartedAt(run.getStartedAt());
            if (EvalRunResultDto.ORIGIN_BASELINE.equals(d.getOrigin())) d.setOriginBranch(branchOf.get(run.getVersionId()));
        });
    }

    /**
     * @param load {@link ResultLoad} — <b>결과 행에만</b> 걸린다. SQL/reason/finalAnswer/question
     *        등 경량 필드는 어느 깊이에서도 읽는다.
     */
    private List<EvalRunResultDto> buildResultDtos(List<EvalRunResult> results, ResultLoad load) {
        if (results.isEmpty()) return List.of();

        List<Long> resultIds = results.stream().map(EvalRunResult::getId).collect(Collectors.toList());
        Map<Long, List<EvalRunResultToolCall>> toolCallsByResult = getToolCallsByResultIds(resultIds);
        // Trajectory: NONE 은 읽지 않는다(진입 payload). PREVIEW 는 행만, FULL 만 인자까지.
        Map<Long, List<ToolCallStepRecord>> stepsByResult = load == ResultLoad.NONE
                ? Map.of() : readToolCallSteps(resultIds, load);

        List<String> textIds = resultIds.stream().map(String::valueOf).collect(Collectors.toList());
        // NONE 이면 결과 행(gold/pred) text_store 는 읽지 않는다 — 진입 경로의 heavy read 제거.
        boolean readRows = load != ResultLoad.NONE;
        List<String> fields = new ArrayList<>(List.of(
                FIELD_INPUT_QUESTION,
                FIELD_GOLD_SQL, FIELD_PRED_SQL, FIELD_PRED_AUTHORED_SQL,
                FIELD_RESULT_FAIL_REASON, FIELD_TIME_FAIL_REASON, FIELD_TRAJECTORY_FAIL_REASON,
                FIELD_VERDICT_DETAIL, FIELD_ERROR_MESSAGE,
                FIELD_NORMALIZATIONS, FIELD_COMPARED_COLUMNS, FIELD_FINAL_ANSWER,
                // 치환 내역은 gold_sql 과 짝이라 항상 읽는다(치환 자리 수로 bound).
                FIELD_GOLD_REWRITES, FIELD_PRED_REWRITES,
                FIELD_GOLD_UNSHAPED_SQL, FIELD_PRED_UNSHAPED_SQL,
                // 턴별 요약은 gold_sql/final_answer 처럼 항상 읽는다(턴 수로 bound) — 진입 시 턴 카드를 그릴 재료.
                // 턴별 미리보기 행은 같은 JSON 에 함께 영속돼 있어, NONE 이면 읽은 뒤 덜어낸다(withoutTurnRows).
                FIELD_TURN_RESULTS,
                FIELD_MATCHED_GOLD_REASON,
                FIELD_MASK_DISPLAY));
        if (readRows) {
            fields.add(FIELD_GOLD_RESULT);
            fields.add(FIELD_PRED_RESULT);
            fields.add(FIELD_GOLD_RESULT_TAIL);
            fields.add(FIELD_PRED_RESULT_TAIL);
        }
        Map<String, Map<String, String>> textMap =
                textStoreService.readBatchMultiField(TextStoreEntityType.EVAL_RUN_RESULT, textIds, fields);

        boolean includeFullRows = load == ResultLoad.FULL;
        MaskingView view = viewer.get();
        List<EvalRunResultDto> dtos = new ArrayList<>();
        for (EvalRunResult r : results) {
            Map<String, String> texts = textMap.getOrDefault(String.valueOf(r.getId()), Map.of());
            List<EvalRunResultToolCall> calls = toolCallsByResult.getOrDefault(r.getId(), List.of());
            Map<String, Integer> countsMap = new HashMap<>();
            for (EvalRunResultToolCall c : calls) {
                countsMap.put(c.getToolName(), c.getCallCount());
            }
            // 이 입구는 사람에게 나간다 — 복호화한 원본이 아니라 그 열람자용으로 가린 사본을 낸다.
            Long id = r.getId();
            DisplayMask mask = displayMaskFor(r, texts, view);
            SqlResult goldRows = readRows ? openRows(id, FIELD_GOLD_RESULT, texts.get(FIELD_GOLD_RESULT), mask::gold) : null;
            SqlResult predRows = readRows ? openRows(id, FIELD_PRED_RESULT, texts.get(FIELD_PRED_RESULT), mask::pred) : null;
            dtos.add(EvalRunResultDto.builder()
                    .id(r.getId())
                    .runId(r.getRunId())
                    .evalCaseId(r.getEvalCaseId())
                    .workflowId(r.getWorkflowId())
                    .inputQuestion(texts.get(FIELD_INPUT_QUESTION))
                    .evalProfile(r.getEvalProfile())
                    .inputTokens(r.getInputTokens())
                    .outputTokens(r.getOutputTokens())
                    .resultPassed(r.getResultPassed())
                    .resultVerdict(r.getResultVerdict())
                    .verdictDetail(mask.text(columnText(r.getVerdictDetail(), texts.get(FIELD_VERDICT_DETAIL))))
                    .matchedGoldVariant(r.getMatchedGoldVariant())
                    .matchedGoldReason(matchedGoldReason(r, texts, mask))
                    .normalizations(parseNormalizations(id, texts.get(FIELD_NORMALIZATIONS), mask))
                    .comparedColumns(parseComparedColumns(id, texts.get(FIELD_COMPARED_COLUMNS)))
                    .timePassed(r.getTimePassed())
                    .trajectoryPassed(r.getTrajectoryPassed())
                    .overallPassed(r.getOverallPassed())
                    .nl2sqlTimeMs(r.getNl2sqlTimeMs())
                    .sqlExecTimeMs(r.getSqlExecTimeMs())
                    .totalTimeMs(r.getTotalTimeMs())
                    .totalToolCalls(r.getTotalToolCalls())
                    .errorMessage(mask.text(columnText(r.getErrorMessage(), texts.get(FIELD_ERROR_MESSAGE))))
                    .goldSql(SqlRewriteAnnotator.annotate(texts.get(FIELD_GOLD_SQL),
                            parseRewrites(id, FIELD_GOLD_REWRITES, texts.get(FIELD_GOLD_REWRITES))))
                    .goldRewrites(parseRewrites(id, FIELD_GOLD_REWRITES, texts.get(FIELD_GOLD_REWRITES)))
                    // 새 키(원문) 우선, 없으면 옛 run 의 실행문으로 폴백 — 과거 결과가 빈칸이 되지 않게.
                    .predSql(SqlRewriteAnnotator.annotate(
                            texts.getOrDefault(FIELD_PRED_AUTHORED_SQL, texts.get(FIELD_PRED_SQL)),
                            parseRewrites(id, FIELD_PRED_REWRITES, texts.get(FIELD_PRED_REWRITES))))
                    .predRewrites(parseRewrites(id, FIELD_PRED_REWRITES, texts.get(FIELD_PRED_REWRITES)))
                    .goldUnshapedSql(texts.get(FIELD_GOLD_UNSHAPED_SQL))
                    .predUnshapedSql(texts.get(FIELD_PRED_UNSHAPED_SQL))
                    .resultFailReasonText(mask.text(openAnswer(texts.get(FIELD_RESULT_FAIL_REASON))))
                    .timeFailReasonText(mask.text(openAnswer(texts.get(FIELD_TIME_FAIL_REASON))))
                    .trajectoryFailReasonText(mask.text(openAnswer(texts.get(FIELD_TRAJECTORY_FAIL_REASON))))
                    .finalAnswer(mask.text(openAnswer(texts.get(FIELD_FINAL_ANSWER))))
                    .goldResult(includeFullRows ? capForDetail(goldRows) : null)
                    .predResult(includeFullRows ? capForDetail(predRows) : null)
                    .goldResultPreview(readRows
                            ? previewOf(id, FIELD_GOLD_RESULT_TAIL, goldRows, texts.get(FIELD_GOLD_RESULT_TAIL), mask::gold) : null)
                    .predResultPreview(readRows
                            ? previewOf(id, FIELD_PRED_RESULT_TAIL, predRows, texts.get(FIELD_PRED_RESULT_TAIL), mask::pred) : null)
                    .toolCallCounts(countsMap)
                    .toolCallSteps(maskSteps(stepsByResult.getOrDefault(r.getId(), List.of()), mask))
                    .turnResults(openTurns(id, texts.get(FIELD_TURN_RESULTS), mask, readRows))
                    .build());
        }
        return dtos;
    }

    // at-rest 암호화됐을 수 있다 — 연 다음 파싱한다. 못 열면(키 불일치) 표를 비우지 않는다: 빈칸은 "결과가 없었다" 로
    // 읽힌다. 컬럼도 모르니 한 칸짜리 표로 그 사실을 보인다.
    private SqlResult openRows(Long resultId, String field, String stored, UnaryOperator<SqlResult> mask) {
        String json = storedValueCipher.open(stored);
        return json == null && stored != null ? unreadableRows() : mask.apply(parseSqlResult(resultId, field, json));
    }

    // 못 열면 턴 수도 모른다 — turn-0 자리 하나에 그 사실을 싣는다. null 로 두면 단일 턴으로 읽혀 마지막 턴의 표가
    // turn-0 자리에 선다.
    private List<TurnOutcome> openTurns(Long resultId, String stored, DisplayMask mask, boolean readRows) {
        String json = storedValueCipher.open(stored);
        if (json == null && stored != null) {
            return List.of(TurnOutcome.builder()
                    .turnIndex(0)
                    .error(WorkflowTraceReader.UNREADABLE)
                    .goldResultPreview(readRows ? ResultPreview.of(unreadableRows()) : null)
                    .predResultPreview(readRows ? ResultPreview.of(unreadableRows()) : null)
                    .build());
        }
        return SqlRewriteAnnotator.annotateTurns(mask.turns(withoutTurnRows(parseTurnResults(resultId, json), readRows)));
    }

    private static SqlResult unreadableRows() {
        return new SqlResult(List.of(new ColumnHeader(WorkflowTraceReader.UNREADABLE, ColumnType.OTHER)),
                new ArrayList<>(List.<Object[]>of(new Object[]{WorkflowTraceReader.UNREADABLE})));
    }

    /** 남긴 행이 잘렸으면 꼬리·전체 행 수는 따로 남긴 것에서 — 앞부분은 남긴 행의 앞이다. 꼬리도 같은 판정으로 가린다. */
    private ResultPreview previewOf(Long resultId, String field, SqlResult rows, String sealedTail,
                                    UnaryOperator<SqlResult> mask) {
        if (rows == null || sealedTail == null || sealedTail.isBlank()) {
            return ResultPreview.of(rows);
        }
        try {
            JsonNode tail = OBJECT_MAPPER.readTree(storedValueCipher.open(sealedTail));
            SqlResult tailRows = mask.apply(parseSqlResult(resultId, field, tail.path("tail").toString()));
            ResultPreview head = ResultPreview.of(rows.head(5));
            return new ResultPreview(tail.path("totalRows").asInt(rows.rowCount()), rows.columnNames(),
                    head.getHead(), tailRows == null ? new ArrayList<>() : new ArrayList<>(tailRows.rows()));
        } catch (Exception e) {
            log.warn("결과 꼬리 복원 실패 — 남긴 행으로 미리보기를 만든다 (resultId={}, field={}): {}",
                    resultId, field, e.getClass().getSimpleName());
            return ResultPreview.of(rows);
        }
    }

    /**
     * text_store JSON → {@link SqlResult}. 저장 포맷 tolerant read (durable-ish store):
     *  - 신규: {@code {"columns":[{name,type,precision,scale}],"rows":[[...]]}} (캐리어)
     *  - 배포 전 legacy: {@code [{col:val},...]} (행-객체 배열) → 첫 행 keySet 으로 헤더(type=OTHER) 복원.
     * 이는 저장-포맷 version 문제이지 {@code /nl2sql} wire legacy 가 아니다(tolerant read).
     */
    private SqlResult parseSqlResult(Long resultId, String field, String json) {
        if (json == null || json.isBlank()) return null;
        try {
            JsonNode root = OBJECT_MAPPER.readTree(json);
            if (root.isArray()) {
                return legacyRowsToCarrier(root);   // 배포 전 행-객체 배열
            }
            List<ColumnHeader> columns = new ArrayList<>();
            JsonNode cols = root.get("columns");
            if (cols != null && cols.isArray()) {
                for (JsonNode c : cols) {
                    columns.add(new ColumnHeader(
                            c.path("name").asText(null),
                            parseColumnType(c.path("type").asText(null)),
                            c.hasNonNull("precision") ? c.get("precision").asInt() : null,
                            c.hasNonNull("scale") ? c.get("scale").asInt() : null));
                }
            }
            List<Object[]> rows = new ArrayList<>();
            JsonNode rowsNode = root.get("rows");
            if (rowsNode != null && rowsNode.isArray()) {
                for (JsonNode r : rowsNode) {
                    Object[] row = new Object[r.size()];
                    for (int i = 0; i < r.size(); i++) {
                        row[i] = jsonCell(r.get(i));
                    }
                    rows.add(row);
                }
            }
            return new SqlResult(columns, rows);
        } catch (Exception e) {
            warnUnparsed(resultId, field, e);
            return null;
        }
    }

    private static SqlResult legacyRowsToCarrier(JsonNode arr) {
        List<ColumnHeader> columns = new ArrayList<>();
        List<Object[]> rows = new ArrayList<>();
        List<String> names = new ArrayList<>();
        if (!arr.isEmpty() && arr.get(0).isObject()) {
            arr.get(0).fieldNames().forEachRemaining(names::add);
            for (String n : names) {
                columns.add(new ColumnHeader(n, ColumnType.OTHER));
            }
        }
        for (JsonNode r : arr) {
            Object[] row = new Object[names.size()];
            for (int i = 0; i < names.size(); i++) {
                row[i] = jsonCell(r.get(names.get(i)));
            }
            rows.add(row);
        }
        return new SqlResult(columns, rows);
    }

    private static ColumnType parseColumnType(String token) {
        if (token == null) return ColumnType.OTHER;
        try {
            return ColumnType.valueOf(token);
        } catch (IllegalArgumentException e) {
            return ColumnType.OTHER;
        }
    }

    private static Object jsonCell(JsonNode v) {
        if (v == null || v.isNull()) return null;
        // untyped 역직렬화(readValue(List.class))와 같은 규칙으로 int/long 을 구분 보존한다
        // (Integer vs Long — 표시·비교에서 타입 동일성을 기대하는 소비자 호환).
        if (v.isInt()) return v.asInt();
        if (v.isLong() || v.isBigInteger()) return v.asLong();
        if (v.isFloatingPointNumber()) return v.asDouble();
        if (v.isBoolean()) return v.asBoolean();
        if (v.isTextual()) return v.asText();
        return v.toString();   // nested/array — 문자열로 보존(표시 전용)
    }

    // 결과가 크면 응답 하나가 결과 크기만큼 커져 프록시 buffer 를 넘긴다 — 화면이 그리는 행까지만 싣는다.
    private SqlResult capForDetail(SqlResult result) {
        if (result == null) return null;
        return result.head(detailMaxRows);
    }

    /** text_store JSON → 변형 내역. null/blank/파싱 실패 → null(표시 없음, 나머지는 정상 표시). */
    private List<ExecutionRewrite> parseRewrites(Long resultId, String field, String json) {
        if (json == null || json.isBlank()) return null;
        try {
            return OBJECT_MAPPER.readValue(json,
                    new TypeReference<List<ExecutionRewrite>>() {});
        } catch (JsonProcessingException e) {
            warnUnparsed(resultId, field, e);
            return null;
        }
    }

    // 진입(NONE) payload 는 행을 싣지 않는다 — 턴 표는 turn-0 처럼 단건 상세로 on-demand. 행 수(goldRowCount 등)는 남긴다.
    private static List<TurnOutcome> withoutTurnRows(List<TurnOutcome> turns, boolean readRows) {
        if (readRows || turns == null) return turns;
        turns.stream().filter(Objects::nonNull).forEach(t -> {
            t.setGoldResultPreview(null);
            t.setPredResultPreview(null);
        });
        return turns;
    }

    /** text_store JSON → List<TurnOutcome>. null/blank/파싱 실패 → null(단일 턴 취급). */
    private List<TurnOutcome> parseTurnResults(Long resultId, String json) {
        if (json == null || json.isBlank()) return null;
        try {
            List<TurnOutcome> turns = OBJECT_MAPPER.readValue(json, new TypeReference<List<TurnOutcome>>() {});
            if (turns != null) {
                turns.stream().filter(Objects::nonNull)
                        .forEach(t -> t.setOutcomeExpected(OutcomeType.storedDeclaration(t.getOutcomeExpected())));
            }
            return turns;
        } catch (JsonProcessingException e) {
            warnUnparsed(resultId, FIELD_TURN_RESULTS, e);
            return null;
        }
    }

    @Transactional(readOnly = true)
    public EvalRun getRun(Long runId) {
        return evalRunRepository.findById(runId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND,
                        "EvalRun not found: " + runId));
    }

    @Transactional(readOnly = true)
    public List<EvalRunResult> getResults(Long runId) {
        return evalRunResultRepository.findByRunIdOrderByIdAsc(runId);
    }

    /** 그 Version 에서 끝난(COMPLETED) run, 새것부터 많아야 {@code limit} 개. */
    @Transactional(readOnly = true)
    public List<EvalRun> recentCompletedOn(Long universeId, Long versionId, int limit) {
        if (universeId == null || versionId == null) {
            return List.of();
        }
        return evalRunRepository.findByUniverseIdAndVersionIdAndStatusOrderByIdDesc(universeId, versionId,
                EvalRunStatus.COMPLETED, Limit.of(limit));
    }

    /**
     * Trajectory 행 → result 별 순서 있는 열. {@link ResultLoad#FULL} 일 때만 인자 text_store 를 읽는다 —
     * 목록 경로가 이걸 켜면 결과 개수만큼 곱해진다.
     */
    private Map<Long, List<ToolCallStepRecord>> readToolCallSteps(List<Long> resultIds, ResultLoad load) {
        if (resultIds == null || resultIds.isEmpty()) return Map.of();
        boolean withArguments = load == ResultLoad.FULL;
        List<EvalRunResultToolCallStep> rows =
                toolCallStepRepository.findByResultIdInOrderByTurnIndexAscSeqAsc(resultIds);
        if (rows.isEmpty()) return Map.of();

        Map<String, String> argsByEntityId = Map.of();
        if (withArguments) {
            List<String> entityIds = rows.stream()
                    .map(row -> stepEntityId(row.getResultId(), row.getTurnIndex(), row.getSeq()))
                    .collect(Collectors.toList());
            argsByEntityId = new HashMap<>();
            Map<String, Map<String, String>> read = textStoreService.readBatchMultiField(
                    TextStoreEntityType.EVAL_RUN_RESULT_TOOL_CALL_STEP, entityIds,
                    List.of(FIELD_STEP_ARGUMENTS));
            for (Map.Entry<String, Map<String, String>> e : read.entrySet()) {
                String v = e.getValue().get(FIELD_STEP_ARGUMENTS);
                if (v != null) argsByEntityId.put(e.getKey(), v);
            }
        }

        Map<Long, List<ToolCallStepRecord>> out = new HashMap<>();
        for (EvalRunResultToolCallStep row : rows) {
            String args = withArguments
                    ? argsByEntityId.get(stepEntityId(row.getResultId(), row.getTurnIndex(), row.getSeq()))
                    : null;
            out.computeIfAbsent(row.getResultId(), k -> new ArrayList<>())
                    .add(ToolCallStepRecord.builder()
                            .turnIndex(row.getTurnIndex())
                            .seq(row.getSeq())
                            .tool(row.getToolName())
                            .arguments(args)
                            .refused(Boolean.TRUE.equals(row.getRefused()))
                            .build());
        }
        return out;
    }

    // 저장분은 Hide from everyone 값만 가려져 있다 — Hide from users·Hide on screens 값은 표·답변과 같은 재료로 여기서 가린다.
    private static List<ToolCallStepRecord> maskSteps(List<ToolCallStepRecord> steps, DisplayMask mask) {
        return steps.stream()
                .map(s -> s.getArguments() == null ? s : ToolCallStepRecord.builder()
                        .turnIndex(s.getTurnIndex())
                        .seq(s.getSeq())
                        .tool(s.getTool())
                        .arguments(mask.text(s.getArguments()))
                        .refused(s.isRefused())
                        .build())
                .toList();
    }

    @Transactional(readOnly = true)
    public Map<Long, List<EvalRunResultToolCall>> getToolCallsByResultIds(List<Long> resultIds) {
        if (resultIds == null || resultIds.isEmpty()) return Map.of();
        List<EvalRunResultToolCall> rows = toolCallRepository.findByResultIdIn(resultIds);
        return rows.stream().collect(Collectors.groupingBy(EvalRunResultToolCall::getResultId));
    }

    /**
     * merge 로 닫히는 Branch 의 run 결과가 새 main 의 같은 Eval Case 를 가리키게 한다 — run 자신은 Branch 에 남는다
     * (그 version 에서 돌았다). Branch 의 Eval Case 행은 닫힐 때 지워지므로 그 전에 불러야 결과가 케이스를 잃지 않는다.
     *
     * @return 다시 가리킨 결과 수
     */
    @Transactional
    public int relinkResultsToVersion(Long fromVersionId, Long toVersionId) {
        if (fromVersionId == null || toVersionId == null) return 0;
        return evalCaseVersionService.repointResults(
                evalRunRepository.findByVersionId(fromVersionId).stream().map(EvalRun::getId).toList(), toVersionId);
    }

    /**
     * 한 semantic layer version 에 속한 모든 run 을 결과·text_store 까지 정리한다 (version 삭제 cascade 용).
     * version row 와의 enforced FK 는 없으므로 SlVersionDeletionService 가 이 경로로 명시 정리한다.
     */
    @Transactional
    public void deleteRunsByVersionId(Long versionId) {
        if (versionId == null) return;
        for (EvalRun run : evalRunRepository.findByVersionId(versionId)) {
            deleteRun(run.getId());
        }
    }

    /**
     * 범위 해체용 — version 을 타지 않고 남은 run 까지 훑는다. version 사슬만으로는 부족한 이유: run 의
     * anchor 는 universe 이고 {@code versionId} 는 <b>비어 있을 수 있다</b>(version 을 안 지목한 실행,
     * merge 로 base 가 사라진 실행). 그 행들은 version 을 다 지운 뒤에도 남는다.
     */
    @Transactional
    public void deleteRunsByUniverseId(Long universeId) {
        if (universeId == null) return;
        for (EvalRun run : evalRunRepository.findByUniverseId(universeId)) {
            deleteRun(run.getId());
        }
    }

    @Transactional
    public void deleteRun(Long runId) {
        // 참조무결성은 app 이 단일 소유 — DB FK ON DELETE CASCADE 의존 금지.
        // 손자(tool_call) → 자식(result) → 부모(run) 순으로 명시 정리. text_store 도 함께.
        // result 를 묶음으로 지운다 — 케이스 수 × 걸음 수만큼 문장을 쏘면 retention 정리가 run 응답을 붙잡는다.
        List<Long> resultIds = evalRunResultRepository.findByRunIdOrderByIdAsc(runId).stream()
                .map(EvalRunResult::getId).toList();
        for (List<Long> chunk : Lists.partition(resultIds, TextStoreService.IN_CHUNK)) {
            deleteToolCallSteps(chunk);
            toolCallRepository.deleteByResultIdIn(chunk);
            textStoreService.deleteByEntityIds(TextStoreEntityType.EVAL_RUN_RESULT,
                    chunk.stream().map(String::valueOf).toList());
        }
        evalRunResultRepository.deleteByRunId(runId);
        textStoreService.deleteByEntity(TextStoreEntityType.EVAL_RUN, String.valueOf(runId));
        evalRunRepository.deleteById(runId);
    }

    /**
     * Retention cleanup — 보존일수/보존개수 값은 전역이되, <b>적용 단위는 universe</b> 다.
     * 넘겨받은 universe 의 run 만 세고 그 universe 의 run 만 지운다.
     *
     * <p>이유: 이력 화면이 universeId 로 걸러 보여준다({@link #listRuns}). 전 universe 합계로 상한을
     * 세면, 남의 universe run 이 상한을 채우는 것만으로 내 화면의 완료 이력이 사라져 원인을 설명할 수 없다.
     * 세는 축을 화면이 보는 축과 같게 맞춘다.
     *
     * <p>함정: 상한을 universe 별로 두면 총 보관량은 (상한 × universe 수) 다. 상한 값을 정할 때 이 곱을 본다.
     *
     * @param universeId null 이면 아무것도 지우지 않는다 — 지울 범위를 모르는 호출에서 전역 삭제로
     *        되돌아가면 위 결함이 그대로 재발한다. run 은 universe 없이 만들어지지 않는다(NOT NULL).
     */
    @Transactional
    public void retentionCleanup(Setting setting, Long universeId) {
        if (universeId == null) {
            return;
        }
        // 1 미만은 이 Universe 의 완료 run 을 모두 지운다. 저장 시 검사가 생기기 전에 저장된 값이 남아 있을 수 있어 기본값으로 읽는다.
        int days = setting != null && setting.getEvalRetentionDays() != null
                && setting.getEvalRetentionDays() >= 1
                ? setting.getEvalRetentionDays() : DEFAULT_RETENTION_DAYS;
        int maxRuns = setting != null && setting.getEvalRetentionMaxRuns() != null
                && setting.getEvalRetentionMaxRuns() >= 1
                ? setting.getEvalRetentionMaxRuns() : DEFAULT_RETENTION_MAX_RUNS;

        LocalDateTime cutoff = LocalDateTime.now(clock).minusDays(days);
        List<EvalRun> oldRuns = evalRunRepository
                .findByUniverseIdAndStatusNotAndStartedAtBeforeOrderByStartedAtAsc(
                        universeId, EvalRunStatus.RUNNING, cutoff);
        for (EvalRun r : oldRuns) {
            deleteRun(r.getId());
        }

        List<EvalRun> remaining = evalRunRepository
                .findByUniverseIdAndStatusNotOrderByStartedAtDesc(universeId, EvalRunStatus.RUNNING);
        int overflow = 0;
        if (remaining.size() > maxRuns) {
            for (int i = maxRuns; i < remaining.size(); i++) {
                deleteRun(remaining.get(i).getId());
                overflow++;
            }
        }

        // 삭제는 복구 불가인데 지금껏 성공 로그가 없어, 사라진 이력의 원인을 사후에 가릴 수 없었다.
        if (!oldRuns.isEmpty() || overflow > 0) {
            log.info("eval run retention 정리 (universeId={}, 기간초과={}건, 상한초과={}건, 정책={}일/{}개)",
                    universeId, oldRuns.size(), overflow, days, maxRuns);
        }
    }

    /**
     * pred 답변을 eval 결과에 옮겨 적을 형태 — 이 결과가 민감 컬럼에 닿았으면 at-rest 암호화한다
     * ({@link EvalComparisonResult#isSensitiveTouched}). chat 결과와 같은 기준이다: 같은 답이 결과
     * 화면에서는 암호문, 채점 화면에서는 평문으로 갈리면 at-rest 암호화가 닫은 자리를 채점 화면이 도로 연다.
     */
    private String answerForStorage(EvalComparisonResult r) {
        String answer = r.getFinalAnswer();
        if (answer == null || answer.isBlank()) {
            return answer;
        }
        return r.isSensitiveTouched() ? storedValueCipher.seal(answer) : answer;
    }

    // 사유·판정 상세·오류 문구는 행의 원본 값을 싣는다({@code gold[…] ≠ pred[…]}) — 표·답변과 같은 기준으로 at-rest
    // 암호화한다. 가린 채로 적으면 문장 안 Masking 의 길이 하한 밑의 짧은 값이 원본으로 남고, 재료가 없으면 평문이 된다.
    private String forRecord(String text, EvalComparisonResult r) {
        return r.isSensitiveTouched() ? storedValueCipher.seal(text) : text;
    }

    private String forColumn(String text, int max, EvalComparisonResult r) {
        if (r.isSensitiveTouched() && text != null && !text.isBlank()) {
            return SEALED_IN_TEXT_STORE;
        }
        // 폭은 바이트로 잰다 — Oracle 은 VARCHAR 를 바이트로 재서 한글 문구는 글자 수로 자르면 폭을 넘는다. 넘으면 결과 행 저장이
        // 통째로 실패해 결과 없는 run 이 남는다.
        return Utf8Text.truncateToBytes(text, max);
    }

    /** 컬럼이 표지면 text_store 에 둔 at-rest 암호화본을 연다. 그 write 가 실패해 없으면 표지를 그대로 낸다. */
    private String columnText(String column, String stored) {
        if (!SEALED_IN_TEXT_STORE.equals(column) || stored == null || stored.isBlank()) {
            return column;
        }
        return openAnswer(stored);
    }

    /**
     * 결과 표는 화면 cap({@link #detailMaxRows})까지만 남긴다 — 채점은 전량으로 이미 끝났고, 그 너머를 읽는 표면이
     * 없다. 잘렸으면 preview 의 꼬리와 전체 행 수를 따로 남긴다(앞부분은 남긴 행에 있다).
     */
    private void writeResultRows(String resultId, String field, String tailField, SqlResult rows, boolean seal) {
        if (rows == null) return;
        writeResultJson(resultId, field, capForDetail(rows), seal);
        if (rows.rowCount() > detailMaxRows) {
            ResultPreview preview = ResultPreview.of(rows);
            Map<String, Object> tail = new LinkedHashMap<>();
            tail.put("totalRows", preview.getTotalRows());
            tail.put("tail", new SqlResult(rows.columns(), preview.getTail()));
            writeResultJson(resultId, tailField, tail, seal);
        }
    }

    private void writeResultJson(String resultId, String field, Object value, boolean seal) {
        if (value == null) return;
        String json;
        try {
            json = OBJECT_MAPPER.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            log.warn("text_store JSON 직렬화 실패 (resultId={}, field={}): {}",
                    resultId, field, e.getMessage());
            return;
        }
        try {
            textStoreService.write(TextStoreEntityType.EVAL_RUN_RESULT, resultId, field,
                    seal ? storedValueCipher.seal(json) : json);
        } catch (RuntimeException e) {
            log.warn("text_store write 실패 (resultId={}, field={}): {}", resultId, field, e.getMessage(), e);
        }
    }

    private record StoredMaskDisplay(MaskDisplay operators, MaskDisplay users) {
    }

    // 이유는 옛 대체 gold(이유 없이 등록된 것)면 없다. 번호 없는 이유는 읽지 않는다 — 주 gold 로 판정한 결과다.
    private static String matchedGoldReason(EvalRunResult r, Map<String, String> texts, DisplayMask mask) {
        return r.getMatchedGoldVariant() == null ? null : mask.text(texts.get(FIELD_MATCHED_GOLD_REASON));
    }

    // 되물음 재개의 갱신이 다른 대체 gold 로 통과하면 앞 이유가 남지 않게 지운다.
    private void writeMatchedGoldReason(String resultId, String reason) {
        try {
            if (reason == null || reason.isBlank()) {
                textStoreService.deleteByField(TextStoreEntityType.EVAL_RUN_RESULT, resultId, FIELD_MATCHED_GOLD_REASON);
            } else {
                textStoreService.write(TextStoreEntityType.EVAL_RUN_RESULT, resultId, FIELD_MATCHED_GOLD_REASON, reason);
            }
        } catch (RuntimeException e) {
            log.warn("text_store write 실패 (resultId={}, field={}): {}", resultId, FIELD_MATCHED_GOLD_REASON,
                    e.getMessage(), e);
        }
    }

    private void writeMaskDisplay(String resultId, EvalComparisonResult r) {
        if (r.getOperatorMask() == null && r.getUserMask() == null) return;
        // 결과 표·답과 같은 기준으로 암호화한다 — 닿지 않은 결과의 재료는 Hide on screens·Hide from users 값뿐이라 평문이
        // 허용되고, 키를 잃었을 때 재료 하나가 못 열려 표·문장 전부가 버려지는 일을 막는다.
        writeResultJson(resultId, FIELD_MASK_DISPLAY,
                new StoredMaskDisplay(r.getOperatorMask(), r.getUserMask()), r.isSensitiveTouched());
    }

    /**
     * 한 결과를 한 열람자에게 낼 때의 Masking. 재료가 없으면 아무것도 바꾸지 않고, 재료가 있는데 못 읽으면
     * (키 불일치) <b>표와 문장을 통째로 버린다</b> — 무엇을 가려야 하는지 모르는 채로 내보내지 않는다.
     */
    record DisplayMask(MaskDisplay material, String withheld) {

        static final DisplayMask NONE = new DisplayMask(null, null);

        // 키가 바뀌어 못 연 것과 재료를 모르는 것은 다른 사실이다 — 각 문장 대신 낼 문구로 갈라 보인다.
        static DisplayMask unreadable(String withheld) {
            return new DisplayMask(null, withheld);
        }

        boolean unreadable() {
            return withheld != null;
        }

        /** 방금 채점한 결과를 저장분을 거치지 않고 내보낼 때 — 저장분 읽기({@code displayMaskFor})와 같은 선택이다. */
        static DisplayMask of(EvalComparisonResult r, boolean operator) {
            MaskDisplay chosen = operator || r.getUserMask() == null ? r.getOperatorMask() : r.getUserMask();
            return chosen == null ? NONE : new DisplayMask(chosen, null);
        }

        SqlResult gold(SqlResult rows) {
            return unreadable() ? null : material == null ? rows : SensitiveMasker.applyPlan(rows, material.goldPlan());
        }

        SqlResult pred(SqlResult rows) {
            return unreadable() ? null : material == null ? rows : SensitiveMasker.applyPlan(rows, material.predPlan());
        }

        String text(String text) {
            if (text == null || text.isBlank()) return text;
            if (unreadable()) return withheld;
            return material == null ? text : SensitiveMasker.redact(text, material.values());
        }

        // 되묻는 글의 구조 쪽(질문·선택지)도 답변 글과 같은 값으로 가린다 — 글만 가리면 화면의 답변 폼이 원값을 그린다.
        List<UserQuestion> questions(List<UserQuestion> questions) {
            if (questions == null || (material == null && !unreadable())) return questions;
            return questions.stream().map(q -> new UserQuestion(text(q.header()), text(q.question()),
                    q.options() == null ? null : q.options().stream()
                            .map(o -> new UserQuestion.Option(text(o.label()), text(o.description()))).toList(),
                    q.multiSelect())).toList();
        }

        // 다른 값 표본은 컬럼 위치를 잃은 원본이라 가릴 자리를 알 수 없다 — 재료가 있으면 버리고, 문장만 가린다.
        SqlEvalResult eval(SqlEvalResult e) {
            if (e == null || (material == null && !unreadable())) return e;
            List<SqlEvalResult.ColumnMatch> columns = e.getColumnMatches() == null ? null
                    : e.getColumnMatches().stream()
                            .map(c -> new SqlEvalResult.ColumnMatch(c.getGoldColumn(), c.getPredColumn(),
                                    c.isMatched(), null, text(c.getDetail())))
                            .toList();
            List<String> notes = e.getNormalizations() == null ? null
                    : e.getNormalizations().stream().map(this::text).toList();
            return new SqlEvalResult(e.getVerdict(), text(e.getVerdictDetail()), text(e.getReason()),
                    e.getCategory(), e.getGoldRowCount(), e.getPredRowCount(), columns, notes);
        }

        // 턴의 판정이 없으면(이 재료가 생기기 전에 저장된 결과) 그 턴의 표를 버린다 — 가릴 자리를 모른다.
        List<TurnOutcome> turns(List<TurnOutcome> turns) {
            if (turns == null || (material == null && !unreadable())) return turns;
            return turns.stream().map(t -> {
                MaskDisplay.TurnPlan plan = unreadable() ? null : material.turn(t.getTurnIndex());
                return t.toBuilder()
                        .finalAnswer(text(t.getFinalAnswer()))
                        .resultFailReason(text(t.getResultFailReason()))
                        .timeFailReason(text(t.getTimeFailReason()))
                        .trajectoryFailReason(text(t.getTrajectoryFailReason()))
                        .verdictDetail(text(t.getVerdictDetail()))
                        .matchedGoldReason(text(t.getMatchedGoldReason()))
                        .error(text(t.getError()))
                        .goldResultPreview(plan == null ? null : preview(t.getGoldResultPreview(), plan.goldPlan()))
                        .predResultPreview(plan == null ? null : preview(t.getPredResultPreview(), plan.predPlan()))
                        .build();
            }).toList();
        }

        private static ResultPreview preview(ResultPreview p, Map<Integer, MaskFormat> plan) {
            if (p == null || plan.isEmpty()) return p;
            List<ColumnHeader> header = p.getColumns() == null ? List.of()
                    : p.getColumns().stream().map(c -> new ColumnHeader(c, ColumnType.OTHER)).toList();
            return new ResultPreview(p.getTotalRows(), p.getColumns(),
                    rows(header, p.getHead(), plan), rows(header, p.getTail(), plan));
        }

        private static List<Object[]> rows(List<ColumnHeader> header, List<Object[]> rows,
                                           Map<Integer, MaskFormat> plan) {
            return rows == null ? null
                    : new ArrayList<>(SensitiveMasker.applyPlan(new SqlResult(header, rows), plan).rows());
        }
    }

    /** 비교 표가 결과 하나에 싣는 글 — 결과 화면과 같은 Masking 을 거친 것. 사유·턴 수는 상세를 청한 결과에만 있다. */
    record ComparisonText(String question, String verdictDetail, String errorMessage,
                          String resultFailReason, String timeFailReason, String trajectoryFailReason,
                          Integer turnCount, Integer matchedGoldVariant, String matchedGoldReason) {}

    /** 계약: {@code reasonMax} 는 사유 하나의 글자 상한이다. */
    @Transactional(readOnly = true)
    Map<Long, ComparisonText> readComparisonTexts(Collection<EvalRunResult> rows, Set<Long> withDetail,
                                                  int reasonMax) {
        List<String> all = rows.stream().map(r -> String.valueOf(r.getId())).distinct().toList();
        List<String> detailed = all.stream().filter(id -> withDetail.contains(Long.valueOf(id))).toList();
        Map<String, Map<String, String>> base = textStoreService.readBatchMultiField(
                TextStoreEntityType.EVAL_RUN_RESULT, all,
                List.of(FIELD_INPUT_QUESTION, FIELD_MASK_DISPLAY, FIELD_VERDICT_DETAIL, FIELD_ERROR_MESSAGE,
                        FIELD_MATCHED_GOLD_REASON));
        Map<String, Map<String, String>> detail = textStoreService.readBatchMultiField(
                TextStoreEntityType.EVAL_RUN_RESULT, detailed, List.of(
                FIELD_RESULT_FAIL_REASON, FIELD_TIME_FAIL_REASON, FIELD_TRAJECTORY_FAIL_REASON, FIELD_TURN_RESULTS));
        MaskingView view = viewer.get();
        Map<Long, ComparisonText> out = new HashMap<>();
        for (EvalRunResult r : rows) {
            String id = String.valueOf(r.getId());
            Map<String, String> texts = base.getOrDefault(id, Map.of());
            Map<String, String> more = detail.getOrDefault(id, Map.of());
            DisplayMask mask = displayMaskFor(r, texts, view);
            out.put(r.getId(), new ComparisonText(
                    texts.get(FIELD_INPUT_QUESTION),
                    mask.text(columnText(r.getVerdictDetail(), texts.get(FIELD_VERDICT_DETAIL))),
                    mask.text(columnText(r.getErrorMessage(), texts.get(FIELD_ERROR_MESSAGE))),
                    truncate(mask.text(openAnswer(more.get(FIELD_RESULT_FAIL_REASON))), reasonMax),
                    truncate(mask.text(openAnswer(more.get(FIELD_TIME_FAIL_REASON))), reasonMax),
                    truncate(mask.text(openAnswer(more.get(FIELD_TRAJECTORY_FAIL_REASON))), reasonMax),
                    turnCountOf(more.get(FIELD_TURN_RESULTS)),
                    r.getMatchedGoldVariant(),
                    matchedGoldReason(r, texts, mask)));
        }
        return out;
    }

    // 단일 턴은 턴별 요약을 남기지 않는다 — 없으면 null.
    private Integer turnCountOf(String stored) {
        if (stored == null || stored.isBlank()) return null;
        String json = storedValueCipher.open(stored);
        if (json == null) return null;
        try {
            JsonNode node = OBJECT_MAPPER.readTree(json);
            return node.isArray() && !node.isEmpty() ? node.size() : null;
        } catch (JsonProcessingException e) {
            return null;
        }
    }

    // 원본 예외는 재료를 읽지 않는다 — 표·답은 at-rest 암호화로 원본이 남아 있어, 재료를 못 읽어도 버릴 까닭이 없다.
    private DisplayMask displayMaskFor(EvalRunResult row, Map<String, String> texts, MaskingView view) {
        if (view == MaskingView.ORIGINAL) return DisplayMask.NONE;
        String stored = texts.get(FIELD_MASK_DISPLAY);
        if (stored == null || stored.isBlank()) {
            // 표시가 있는데 재료가 없으면 재료 write 가 실패한 것이다 — 가릴 것이 없던 결과가 아니라 못 읽는 결과다.
            // at-rest 암호화 여부로는 가르지 않는다: 조건절에서만 민감 컬럼에 닿은 결과는 암호화되지만 가릴 재료가 없다.
            return row.requiresMaskingMaterial()
                    ? DisplayMask.unreadable(SensitiveMasker.RESTORE_FAILED_MARKER) : DisplayMask.NONE;
        }
        boolean operator = view.operatorVerdict();
        String json = storedValueCipher.open(stored);
        try {
            if (json == null) return DisplayMask.unreadable(WorkflowTraceReader.UNREADABLE);
            StoredMaskDisplay both = OBJECT_MAPPER.readValue(json, StoredMaskDisplay.class);
            if (both == null) return DisplayMask.unreadable(SensitiveMasker.RESTORE_FAILED_MARKER);
            // 일반 사용자용이 운영자용을 포함한다 — 없으면 운영자용으로 내려간다.
            MaskDisplay chosen = operator || both.users() == null ? both.operators() : both.users();
            return new DisplayMask(chosen, null);
        } catch (JsonProcessingException e) {
            log.warn("maskDisplay 역직렬화 실패 — 표·문장을 버린다 (resultId={}): {}", row.getId(), e.getClass().getSimpleName());
            return DisplayMask.unreadable(SensitiveMasker.RESTORE_FAILED_MARKER);
        }
    }

    /** at-rest 암호화된 답·사유를 연다. 못 열면(키 불일치) 빈칸이 아니라 그 사실을 보여 준다 — 빈칸은 "답이 없었다" 로 읽힌다. */
    private String openAnswer(String stored) {
        if (stored == null || stored.isBlank()) {
            return stored;
        }
        String opened = storedValueCipher.open(stored);
        return opened != null ? opened : WorkflowTraceReader.UNREADABLE;
    }

    // 긴-텍스트 write 는 best-effort: 한 필드 실패가 result 행을 잃게 하지 않는다 (고아 run 방지).
    private void writeIfNotBlank(String resultId, String field, String text) {
        if (text == null || text.isBlank()) return;
        try {
            textStoreService.write(TextStoreEntityType.EVAL_RUN_RESULT, resultId, field, text);
        } catch (RuntimeException e) {
            log.warn("text_store write 실패 (resultId={}, field={}): {}", resultId, field, e.getMessage(), e);
        }
    }

    private void writeNormalizations(String resultId, EvalComparisonResult r) {
        if (r.getEvalResult() == null) return;
        List<String> notes = r.getEvalResult().getNormalizations();
        if (notes == null || notes.isEmpty()) return;
        writeResultJson(resultId, FIELD_NORMALIZATIONS, notes, false);
    }

    private List<String> parseNormalizations(Long resultId, String json, DisplayMask mask) {
        if (json == null || json.isBlank()) return null;
        try {
            List<String> notes = OBJECT_MAPPER.readValue(json, new TypeReference<List<String>>() {});
            List<String> out = new ArrayList<>(notes.size());
            for (String n : notes) out.add(mask.text(n));
            return out;
        } catch (JsonProcessingException e) {
            warnUnparsed(resultId, FIELD_NORMALIZATIONS, e);
            return null;
        }
    }

    private List<ComparedColumn> parseComparedColumns(Long resultId, String json) {
        if (json == null || json.isBlank()) return null;
        try {
            return OBJECT_MAPPER.readValue(json, new TypeReference<List<ComparedColumn>>() {});
        } catch (JsonProcessingException e) {
            warnUnparsed(resultId, FIELD_COMPARED_COLUMNS, e);
            return null;
        }
    }

    // 예외 문구는 남기지 않는다 — Jackson 은 문제 토큰을 인용해, 복호화한 결과 행의 값이 로그로 샌다.
    // 목록·상세를 열 때마다 다시 읽으므로 같은 행이 매번 찍힌다 — 어느 행인지는 resultId·field 로 찾는다.
    private static void warnUnparsed(Long resultId, String field, Exception e) {
        log.warn("eval_run_result 파싱 실패 (resultId={}, field={}): {}", resultId, field, e.getClass().getSimpleName());
    }

    private String truncate(String s, int max) {
        if (s == null) return null;
        return s.length() <= max ? s : s.substring(0, max);
    }
}
