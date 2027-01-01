package com.daquv.quvi.service.analysisreview;

import java.util.Optional;

import org.springframework.stereotype.Service;

import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.trace.TraceReadService;
import com.daquv.quvi.service.workflow.WorkflowService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.core.JsonProcessingException;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 분석 답변 리뷰를 turn 에 남기고 읽는다. turn 하나에 기록 하나다 — 다시 기록하면 앞의 것을 갈아 끼우고, 기록한 사람이 그 안에 있다.
 *
 * <p>기록은 사람이 확인 카드를 눌러야 쓰인다(MSF-C16). 이 서비스는 누른 사람의 신원으로 부르는 것이 계약이다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AnalysisReviewService {

    /** turn 이 받은 리뷰 — WORKFLOW text_store 칸. */
    public static final String FIELD = "analysisReview";
    private static final int QUESTION_PREVIEW = 200;

    private final TextStoreService textStoreService;
    private final TraceReadService traceReadService;

    /**
     * 리뷰할 수 있는 turn 인가 — 요청자가 그 turn 을 열 수 있어야 하고(trace 와 같은 범위), 사람이 맨 위에서 물은 turn 이어야 한다.
     * Orchestrator 가 데이터 쪽에 넘긴 하위 turn 은 사람의 말이 아니라 다시 쓴 질문이라 그 부모를 리뷰한다.
     *
     * @throws BusinessException 열 수 없거나 사람이 물은 turn 이 아닐 때
     */
    public Workflow requireReviewable(String requesterId, String workflowId) {
        Workflow turn = traceReadService.authorizeWorkflowForAgent(requesterId, workflowId);
        if (!WorkflowType.isUserQuestion(turn.getWorkflowType()) || turn.getParentWorkflowId() != null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "Only a question a person asked at the top of a turn is reviewed — for a sub-run, review its parent "
                            + "turn (ListWorkflows, or the parentWorkflowId GetWorkflowTrace returns).");
        }
        return turn;
    }

    /** 카드가 어느 turn 인지 보이는 질문 — 앞부분만. 읽지 못하면 null */
    public String question(String workflowId) {
        String question = textStoreService.read(TextStoreEntityType.WORKFLOW, workflowId,
                WorkflowService.INPUT_QUESTION_FIELD);
        if (question == null || question.isBlank()) {
            return null;
        }
        String flat = question.strip().replaceAll("\\s+", " ");
        return flat.length() > QUESTION_PREVIEW ? flat.substring(0, QUESTION_PREVIEW) + "…" : flat;
    }

    /** @return 이 turn 의 기록. 없거나 읽지 못하면 빈 값 — 읽지 못한 기록은 없는 것으로 본다 */
    public Optional<AnalysisReview> read(String workflowId) {
        String stored = textStoreService.read(TextStoreEntityType.WORKFLOW, workflowId, FIELD);
        if (stored == null || stored.isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of(JsonMappers.DEFAULT.readValue(stored, AnalysisReview.class));
        } catch (Exception e) {
            log.warn("분석 답변 리뷰를 읽지 못했다 (없는 것으로 본다): workflowId={} - {}", workflowId, e.toString());
            return Optional.empty();
        }
    }

    public void record(String workflowId, AnalysisReview review) {
        try {
            textStoreService.write(TextStoreEntityType.WORKFLOW, workflowId, FIELD,
                    JsonMappers.DEFAULT.writeValueAsString(review));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("analysis review is not serializable", e);
        }
    }
}
