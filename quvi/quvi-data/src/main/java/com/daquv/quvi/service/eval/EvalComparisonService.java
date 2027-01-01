package com.daquv.quvi.service.eval;

import com.daquv.quvi.dto.nl2sql.Nl2sqlStatus;
import com.daquv.quvi.dto.eval.AltGoldSql;
import com.daquv.quvi.dto.eval.Verdict;
import com.daquv.quvi.dto.eval.EvalComparisonOptions;
import com.daquv.quvi.dto.eval.EvalComparisonResult;
import com.daquv.quvi.entity.EvalCase;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.DbRefusalText;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.exception.agent.AgentExceptions;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.eval.spill.SpillException;
import com.daquv.quvi.service.sql.GoldSqlTemplateResolver;
import com.daquv.quvi.service.sql.access.RequestAttributeContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;

import java.util.Map;
import java.util.UUID;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/** 밖의 agent 가 낸 SQL 하나를 Eval Case 의 Gold 와 채점한다 — 판정은 Result 축 하나다. */
@Slf4j
@Service
@RequiredArgsConstructor
public class EvalComparisonService {

    private final EvalComparisonJudge judge;
    private final TextStoreService textStoreService;
    private final EvalCaseRepository evalCaseRepository;

    static final String NO_GOLD_REASON = "Gold SQL 이 없습니다. SQL 을 기대하는 턴은 Gold SQL 이 있어야 채점됩니다. "
            + "Eval Case 를 열어 Gold SQL 을 넣거나 기대 종류를 고치세요";

    // 테스트가 nl2sql 소요를 기다리지 않고 시계를 앞당기는 자리 — final 로 묶으면 Time 축 판정을 보는 테스트가 임계만큼 잔다.
    LongSupplier millisClock = System::currentTimeMillis;

    /**
     * Eval Profile 이 있으면 이 비교 동안 이 스레드의 Request Attribute 를 그것으로 바꿔 세운다 — pred 의 Workflow 는
     * 진입에서 스레드의 속성을 복사해 가므로 이것이 pred 에 닿는 길이고, gold 는 {@code EvalComparisonJudge#goldRequest} 가 같은 값을 싣는다.
     */
    private static EvalComparisonResult withProfile(EvalComparisonOptions options,
                                                    Supplier<EvalComparisonResult> work) {
        return options.getRequestAttributes() == null
                ? work.get()
                : RequestAttributeContext.supplyWith(options.getRequestAttributes(), work);
    }

    /**
     * SQL 기대 턴에 gold 가 없으면 gold 실행에 들어가기 전에 그 사유로 끊는다 — 그대로 내려가면 빈 문장이
     * 검증기·실행기에서 엉뚱한 사유로 터진다. 저장 검증이 SQL 기대 턴에 gold 를 요구하므로 여기 닿는 것은 기대
     * 종류가 미선언으로 읽힌 옛 케이스다.
     */
    private static void requireGold(String goldSql) {
        if (goldSql == null || goldSql.isBlank()) {
            throw new BusinessException(ExceptionMessage.EMPTY_GOLD_SQL, NO_GOLD_REASON);
        }
    }

    /**
     * 밖의 agent 가 낸 SQL 하나를 이 케이스의 Gold 와 채점한다 — Gold 와 답이 같은 관문({@code EvalComparisonJudge#openSubmitted})으로
     * 돌고, Eval Profile 이 있으면 둘 다 그 값으로 셰이핑된다. 서버가 agent 의 호출을 보지 않았으므로 Time·Trajectory 축은 서지 않고
     * (null) 판정은 Result 축 하나다. 던지지 않는다 — 돌지 못한 쪽은 사유를 실은 Fail 이다.
     *
     * @param sql       null·빈 문장 = agent 가 답할 SQL 을 내지 않았다
     * @param elapsedMs agent 가 밝힌 걸린 시간 — 판정에 쓰지 않고 기록만 한다. 모르면 null
     */
    public EvalComparisonResult compareSubmittedSql(EvalCase test, String userId, EvalComparisonOptions options,
                                                    String sql, Long elapsedMs) {
        EvalComparisonResult r = withProfile(options, () -> compareSubmittedSqlAs(test, userId, options, sql, elapsedMs));
        // 판정기는 돌지 못한 답의 SQL 을 모른다 — 비워 두면 agent 가 SQL 을 내지 않은 결과로 읽힌다.
        if (sql != null && !sql.isBlank()) {
            r.setPredSql(sql);
        }
        r.setTimePassed(null);
        r.setTimeFailReason(null);
        r.setTrajectoryPassed(null);
        r.setTrajectoryFailReason(null);
        r.setOverallPassed(Boolean.TRUE.equals(r.getResultPassed()));
        // 걸린 시간은 agent 가 밝힌 값뿐이다 — 채점에 든 시간을 재어 넣으면 agent 의 시간으로 읽힌다.
        r.setNl2sqlTimeMs(elapsedMs);
        r.setExecutionTimeMs(elapsedMs != null ? elapsedMs : 0L);
        r.setExecutionTimeUnknown(elapsedMs == null);
        return r;
    }

    static final String NO_SUBMITTED_SQL = "No SQL was submitted: the agent gave no SQL to answer the question with.";

    private EvalComparisonResult compareSubmittedSqlAs(EvalCase test, String userId, EvalComparisonOptions options,
                                                       String sql, Long elapsedMs) {
        long start = millisClock.getAsLong();
        String rawGoldSql = textStoreService.read(TextStoreEntityType.EVAL_CASE, String.valueOf(test.getId()), "goldSql");
        GoldSqlTemplateResolver.Resolved gold = GoldSqlTemplateResolver.resolveWithTrace(rawGoldSql);
        String goldSql = gold.sql();
        Long goldSourceId = turn0GoldSourceId(test);
        LongSupplier elapsed = () -> elapsedMs != null ? elapsedMs : 0L;
        String errorId = AgentExceptions.newReferenceId();
        EvalComparisonJudge.GoldRun opened;
        try {
            requireGold(goldSql);
            opened = judge.openGold(test, gold, goldSourceId, options, userId, UUID.randomUUID().toString());
        } catch (RuntimeException goldError) {
            logCaseFailure("gold for a submitted answer did not run ({})", "evalCaseId: " + test.getId(), errorId,
                    goldError);
            return failResult(null, goldSql, start,
                    EvalComparisonJudge.GOLD_FAILED_PREFIX + caseFailureReason(goldError, errorId));
        }
        try {
            try (EvalComparisonJudge.GoldRun goldRun = opened) {
                if (sql == null || sql.isBlank()) {
                    return refusedAnswer(judge.judge(test, options, userId, goldRun, goldSql, null, elapsed, null,
                            unanswered(NO_SUBMITTED_SQL, elapsedMs)), NO_SUBMITTED_SQL);
                }
                EvalComparisonJudge.GoldRun predRun;
                try {
                    predRun = judge.openSubmitted(test, sql, goldRun.startConnection(), goldSourceId != null, options,
                            userId, UUID.randomUUID().toString());
                } catch (SpillException e) {
                    throw e;
                } catch (RuntimeException predError) {
                    String reason = submittedFailureReason(predError, errorId);
                    return refusedAnswer(judge.judge(test, options, userId, goldRun, goldSql, null, elapsed, null,
                            unanswered(reason, elapsedMs)), reason);
                }
                try (EvalComparisonJudge.GoldRun answer = predRun) {
                    PredResponse response = submitted(sql, answer, elapsedMs);
                    EvalComparisonResult primary = judge.judge(test, options, userId, goldRun, goldSql, null, elapsed,
                            null, response);
                    return judge.applyAltGoldRetry(primary, test, options, userId, goldRun, goldSourceId != null,
                            response, readAltGoldSqls(test), null, elapsed, null);
                }
            }
        } catch (Exception e) {
            logCaseFailure("submitted answer grading failed ({})", "evalCaseId: " + test.getId(), errorId, e);
            return failResult(null, goldSql, start, caseFailureReason(e, errorId));
        }
    }

    // 판정기는 답이 없을 때 NL2SQL 의 실패 문구를 단다 — 밖의 agent 의 답에는 그 agent 가 고칠 사유를 그대로 둔다.
    private static EvalComparisonResult refusedAnswer(EvalComparisonResult r, String reason) {
        r.setResultFailReason(reason);
        r.setErrorMessage(reason);
        return r;
    }

    private static PredResponse unanswered(String reason, Long elapsedMs) {
        return new PredResponse(Nl2sqlStatus.FAILED, null, reason, null, false, null, null, Map.of(), List.of(),
                false, null, null, elapsedMs != null ? elapsedMs : 0L, false, Map.of(), Map.of());
    }

    /**
     * 낸 SQL 이 돈 결과를 판정기가 읽는 응답으로. 행은 그 답의 채점 범위에 든 것을 그대로 싣고(전량), Masking 판정은 그 실행이 내린
     * 보는 이별 판정이다 — 봉인·표시 계획을 비워 두면 답의 표가 가리지 않은 채 적힌다.
     */
    private static PredResponse submitted(String sql, EvalComparisonJudge.GoldRun answer, Long elapsedMs) {
        PredResponse.Sql scored = new PredResponse.Sql(0, sql, answer.unshapedSql(), answer.unshapedSql(),
                answer.rewrites(), answer.assembled(), false, answer.result());
        return new PredResponse(Nl2sqlStatus.COMPLETED, null, null, null, false, null, null, Map.of(), List.of(),
                true, scored, null, elapsedMs != null ? elapsedMs : 0L, answer.touchedSensitive(), answer.operatorPlan(),
                answer.userPlan());
    }

    // 거절 사유(읽기 전용·Access Rule·Query Guard·Semantic Layer 밖)는 agent 가 SQL 을 고칠 문장이라 그대로 준다. 그 밖의 예외 원문은
    // 내부 정보를 실으므로 정해진 문구와 오류 ID 로 바꾼다 — 케이스 실패 사유와 같은 규칙이다.
    private static String submittedFailureReason(RuntimeException e, String errorId) {
        if (e instanceof BusinessException business && business.getHttpStatus().is4xxClientError()) {
            return business.getMessage();
        }
        return "The submitted SQL did not run: " + caseFailureReason(e, errorId);
    }

    /** turn-0 gold 의 실행 좌표. 대체 gold 들도 같은 좌표를 쓴다 — 같은 질문의 다른 정답이다. */
    private Long turn0GoldSourceId(EvalCase test) {
        return evalCaseRepository.turn0GoldSourceIdOf(test.getId()).orElse(null);
    }

    /** text_store(EVAL_CASE, "altGoldSqls") JSON → 대체 gold 리스트. null/blank/파싱 실패 → 빈 리스트(대체 없음). */
    private List<AltGoldSql> readAltGoldSqls(EvalCase test) {
        String json = textStoreService.read(
                TextStoreEntityType.EVAL_CASE, String.valueOf(test.getId()), EvalCrudService.FIELD_ALT_GOLD_SQLS);
        return EvalCrudService.parseAltGoldSqls(test.getId(), json);
    }

    // 4xx 업무 예외는 케이스 작성자가 고칠 거절(빈 gold, 못 도는 gold, gold 소스 불일치)이라 결과 행의 FAIL 사유로 이미 남는다 —
    // ERROR 로 찍으면 ERROR 경보가 작성 실수를 줍는다. 그 밖의 예외는 원인을 찾도록 stack 째 ERROR 로 남긴다.
    private static boolean isCaseRejection(Exception e) {
        return e instanceof BusinessException business && business.getHttpStatus().is4xxClientError();
    }

    // DB 거부 원문은 stack(cause 의 메시지를 함께 찍는다)에도 싣지 않는다 — 원문은 케이스와 함께 암호화되는 결과의 실패 사유에만 간다.
    private static void logCaseFailure(String format, Object key, String errorId, Exception e) {
        String line = format + " [오류 ID: {}]";
        String refusal = DbRefusalText.loggableShape(e);
        if (refusal != null) {
            if (isCaseRejection(e)) {
                log.warn(line + ": {}", key, errorId, refusal);
            } else {
                log.error(line + ": {}", key, errorId, refusal);
            }
        } else if (isCaseRejection(e)) {
            log.warn(line + ": {}", key, errorId, e.getMessage());
        } else {
            log.error(line, key, errorId, e);
        }
    }

    // 결과의 오류·실패 사유는 Eval 결과 화면에 그대로 오른다. 케이스 작성자가 고칠 거절(4xx·DB 의 거부)은 그 문장대로,
    // 그 밖의 예외 원문(내부 주소·드라이버 문구)은 정해진 문구와 오류 ID 로 바꾸고 원문은 그 ID 가 찍힌 로그 줄에만 둔다.
    // 상한에 걸린 사건(NL2SQL 제한 시간·채점 임시 디스크)과 방언 거절(없음·이식 안 됨)은 원문이 없는 제품의 문장이고 운영자가
    // 고칠 설정을 가리킨다 — 일반 문구로 바꾸면 그 단서를 잃으므로 그 문장에 오류 ID 를 붙인다.
    private static String caseFailureReason(Throwable e, String errorId) {
        if (AgentExceptions.isWrittenForUser(e)) {
            return AgentExceptions.userMessage(e, errorId);
        }
        for (Throwable t = e; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if (t instanceof ComparisonDialectException
                    || (t instanceof SpillException spill && spill.isLimitReached())) {
                return t.getMessage() + " (오류 ID: " + errorId + ")";
            }
        }
        return AgentExceptions.userMessage(e, errorId);
    }

    private EvalComparisonResult failResult(String workflowId, String goldSql, long start, String error) {
        return EvalComparisonResult.builder()
                .errorMessage(error)
                .goldSql(goldSql)
                .workflowId(workflowId)
                .executionTimeMs(millisClock.getAsLong() - start)
                .resultPassed(false)
                .resultFailReason(error)
                .resultVerdict(Verdict.FAIL)
                .timePassed(true)
                .trajectoryPassed(true)
                .overallPassed(false)
                .build();
    }

}
