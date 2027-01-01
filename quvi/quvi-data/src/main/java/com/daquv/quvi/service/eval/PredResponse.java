package com.daquv.quvi.service.eval;

import com.daquv.quvi.dto.agent.UserQuestion;
import com.daquv.quvi.dto.nl2sql.Nl2sqlStatus;
import com.daquv.quvi.dto.query.ExecutionRewrite;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.dto.eval.ToolCallStepRecord;
import com.daquv.quvi.entity.MaskFormat;

import java.util.List;
import java.util.Map;

/**
 * 채점이 pred 의 응답에서 읽는 칸 전부 — 구동이 {@code Nl2sqlResponse} 에서 옮겨 심판({@link EvalComparisonJudge})에 넘긴다.
 * 이 밖의 칸은 심판이 읽지 않는다. 담긴 목록·맵은 읽기만 한다.
 *
 * @param workflowId       응답이 실은 pred workflowId. 결과가 가리킬 workflowId 는 구동이 정해 따로 넘긴다
 * @param toolCallSteps    응답의 호출 열 — 순번은 리스트 순서, 턴 번호는 0
 * @param producedDataSql  문서 함수 조회가 아닌 SQL 항목이 하나라도 있는가(실패한 시도 포함)
 * @param scored           채점 대상 — 마지막 성공 데이터 SQL 항목. 없으면 null
 * @param lastAttempt      {@code scored} 가 없을 때 무엇이 실패했는지 보이려고 싣는 마지막 데이터 SQL 시도. 없으면 null
 * @param nl2sqlTimeMs     구동이 pred 호출을 기다린 시간 — Time 축의 입력
 * @param sealed           pred 의 결과가 민감 컬럼에 닿아 봉인돼야 하는가 — 결과 암호화 판정의 입력
 * @param operatorPlan     채점 대상 항목을 운영자에게 보일 때의 컬럼별 표시 계획. 가릴 것이 없으면 빈 맵
 * @param userPlan         같은 항목을 일반 사용자에게 보일 때의 계획
 */
record PredResponse(Nl2sqlStatus status, String workflowId, String text, List<UserQuestion> questions,
                    boolean loopTimeReached, Long sqlExecTimeMs, Integer totalToolCalls,
                    Map<String, Integer> toolCallCounts, List<ToolCallStepRecord> toolCallSteps,
                    boolean producedDataSql, Sql scored, Sql lastAttempt, long nl2sqlTimeMs,
                    boolean sealed, Map<Integer, MaskFormat> operatorPlan, Map<Integer, MaskFormat> userPlan) {

    boolean waiting() {
        return status == Nl2sqlStatus.INPUT_REQUIRED;
    }

    boolean failed() {
        return status == Nl2sqlStatus.FAILED;
    }

    /** pred SQL 항목에서 채점이 읽는 칸. */
    record Sql(int index, String generatedSql, String executableSql, String unshapedSql,
               List<ExecutionRewrite> rewrites, boolean dependent, boolean more, SqlResult carrier) {
    }
}
