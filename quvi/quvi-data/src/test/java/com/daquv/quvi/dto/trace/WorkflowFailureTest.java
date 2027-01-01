package com.daquv.quvi.dto.trace;

import com.daquv.quvi.dto.nl2sql.Nl2sqlResponse;
import com.daquv.quvi.dto.nl2sql.Nl2sqlStatus;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.exception.agent.FatalAgentException;
import com.daquv.quvi.exception.agent.OutputLimitException;
import com.daquv.quvi.exception.agent.UserActionRequiredException;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CompletionException;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — error 로 끝난 turn 의 사유 기록은 분류와 사용자에게 나간 문구만 담는다. 예외 원문(DB driver·provider
 *          문구)과 스택은 들어가지 않는다. 분류는 예외가 남은 실패와, node 가 예외를 답 문장으로 접어 끝낸 실패에서 같다.
 *          옛 기록(JSON)은 다시 읽히고, 깨진 기록은 없는 것으로 읽힌다.
 *
 * Rule: TR-I19
 */
class WorkflowFailureTest {

    @Test
    void anUnexpectedExceptionIsRecordedAsTheGenericSentenceNeverTheRawText() {
        Throwable raw = new CompletionException(new FatalAgentException(
                "ORA-00942: table or view \"HR\".\"SALARY_SECRET\" does not exist"));

        WorkflowFailure failure = WorkflowFailure.of(raw, "wf-1", null);

        assertThat(failure.category()).isEqualTo(WorkflowFailure.UNEXPECTED);
        assertThat(failure.errorId()).isEqualTo("wf-1");
        assertThat(failure.message()).contains("wf-1").doesNotContain("ORA-00942", "SALARY_SECRET");
        assertThat(failure.toString()).doesNotContain("ORA-00942", "SALARY_SECRET", "FatalAgentException");
    }

    @Test
    void theExecutorsCaughtExceptionWinsOverTheAnswerSentence() {
        Nl2sqlResponse userAction = failed("wf-9", "DB Source 를 먼저 고르세요.", null);
        userAction.setFailureCategory(WorkflowFailure.categoryOf(
                new UserActionRequiredException("DB Source 를 먼저 고르세요.", null)));
        Nl2sqlResponse sqlRefused = failed("wf-10", "SQL 실행에 실패했습니다.", null);
        sqlRefused.setFailureCategory(WorkflowFailure.categoryOf(
                new BusinessException(ExceptionMessage.SQL_EXECUTION_FAILED, "ORA-00904")));

        assertThat(WorkflowFailure.of(userAction).category()).isEqualTo(WorkflowFailure.USER_ACTION);
        assertThat(WorkflowFailure.of(sqlRefused).category()).isEqualTo(WorkflowFailure.SQL_EXECUTION);
    }

    @Test
    void aDbConnectionFailureCodeIsTheCategory() {
        Throwable down = new BusinessException(ExceptionMessage.DB_CONNECTION_FAILED, "Connection refused: db-host:1521");

        WorkflowFailure failure = WorkflowFailure.of(down, "wf-11", null);

        assertThat(failure.category()).isEqualTo("DB_CONNECTION_FAILED");
        assertThat(failure.toString()).doesNotContain("db-host");
    }

    @Test
    void anOutputLimitCutIsItsOwnCategoryWhetherThrownOrFoldedIntoTheAnswer() {
        WorkflowFailure thrown =
                WorkflowFailure.of(new CompletionException(new OutputLimitException(true)), "wf-14", null);
        Nl2sqlResponse folded = Nl2sqlResponse.builder().workflowId("wf-15").status(Nl2sqlStatus.FAILED)
                .text(OutputLimitException.notice(null)).errorCode(OutputLimitException.CODE).build();

        assertThat(thrown.category()).isEqualTo(WorkflowFailure.LLM_OUTPUT_LIMIT);
        assertThat(thrown.message()).isEqualTo(OutputLimitException.notice(null));
        assertThat(WorkflowFailure.of(folded).category()).isEqualTo(WorkflowFailure.LLM_OUTPUT_LIMIT);
    }

    @Test
    void aFailedAnswerWithoutAnExceptionKeepsItsOwnSentenceAndCode() {
        Nl2sqlResponse capped = failed("wf-12", "SQL 실행 연속 실패 3회 - 재시도 상한(3) 도달.", null);
        Nl2sqlResponse unexpected = failed("wf-13", "처리 중 오류가 발생했습니다. (오류 ID: wf-13)", "wf-13");

        assertThat(WorkflowFailure.of(capped).category()).isEqualTo(WorkflowFailure.AGENT_ERROR);
        assertThat(WorkflowFailure.of(unexpected).category()).isEqualTo(WorkflowFailure.UNEXPECTED);
        assertThat(WorkflowFailure.of(unexpected).errorId()).isEqualTo("wf-13");
    }

    @Test
    void readsTheOldJsonRecordAndTreatsBrokenRecordsAsAbsent() {
        WorkflowFailure failure = new WorkflowFailure(WorkflowFailure.LLM_TIMEOUT, "응답이 늦어 중단했습니다.", "wf-14");

        assertThat(WorkflowFailure.parse("{\"_schema\":1,\"category\":\"LLM_TIMEOUT\","
                + "\"message\":\"응답이 늦어 중단했습니다.\",\"errorId\":\"wf-14\"}")).isEqualTo(failure);
        assertThat(WorkflowFailure.parse("{not json")).isNull();
        assertThat(WorkflowFailure.parse("{\"message\":\"no category\"}")).isNull();
        assertThat(WorkflowFailure.parse("")).isNull();
        assertThat(WorkflowFailure.parse(null)).isNull();
    }

    private static Nl2sqlResponse failed(String workflowId, String text, String errorId) {
        return Nl2sqlResponse.builder().workflowId(workflowId).status(Nl2sqlStatus.FAILED)
                .text(text).errorId(errorId).build();
    }
}
