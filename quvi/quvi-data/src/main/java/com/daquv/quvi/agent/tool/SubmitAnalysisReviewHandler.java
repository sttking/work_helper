package com.daquv.quvi.agent.tool;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import com.daquv.quvi.service.tool.AbstractToolHandler;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData;
import com.daquv.quvi.agent.tool.dto.SubmitAnalysisReviewArgs;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.analysisreview.AnalysisReview;
import com.daquv.quvi.service.analysisreview.AnalysisReviewService;

/**
 * SubmitAnalysisReview — 분석가가 말한 분석 답변 리뷰를 확인 카드로 세운다. 첫 호출은 아무것도 쓰지 않고, 카드를 누른 사람이 그 사람으로
 * 이 호출을 다시 실행할 때만 turn 에 남는다(MSF-C16). 항목 틀이 없어 인자는 분석가의 말을 옮긴 것이다 — 모델이 판정을 만들어 채우는 자리가
 * 아니다.
 */
public class SubmitAnalysisReviewHandler
        extends AbstractToolHandler<ToolState, SubmitAnalysisReviewArgs> {

    static final int MAX_POINTS = 20;
    static final int MAX_CANDIDATES = 10;
    static final int MAX_TEXT = 2_000;

    private final AnalysisReviewService reviewService;

    public SubmitAnalysisReviewHandler(AnalysisReviewService reviewService) {
        super(SubmitAnalysisReviewArgs.class);
        this.reviewService = reviewService;
    }

    @Override
    public boolean canHandle(String toolName) {
        return ToolName.SUBMIT_ANALYSIS_REVIEW.matches(toolName);
    }

    @Override
    protected String handle(ToolState state, String toolName, SubmitAnalysisReviewArgs args) {
        if (args == null || args.workflowId() == null || args.workflowId().isBlank()) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "workflowId is required — the turn being reviewed");
        }
        if (state.getUserId() == null) {
            return ToolResponse.error(ToolResponse.NOT_CONFIGURED, "userId is not set in AgentState");
        }
        // 기록하는 사람은 카드를 누르는 사람이라, 누를 사람이 없는 자리(사람 없이 연 turn)에서는 카드도 세우지 않는다. MCP 표면에서는
        // client 가 사람에게 묻고 그 답이 같은 [Apply] 로 기록한다.
        if (!state.hasScreenForCards()) {
            return ToolResponse.error(ToolResponse.TOOL_NOT_AVAILABLE,
                    "An analysis review is recorded by a person pressing a card in the console conversation screen, so it "
                            + "cannot be recorded here. Say in your result what the review would hold.");
        }
        String workflowId = args.workflowId().trim();
        AnalysisReview review;
        review = review(state, args);
        reviewService.requireReviewable(state.getUserId(), workflowId);
        if (!state.confirms(args.confirm())) {
            Optional<AnalysisReview> replaces = reviewService.read(workflowId);
            return ToolResponse.success(ConfirmRequiredData.forAnalysisReview(workflowId,
                    reviewService.question(workflowId), review, replaces.orElse(null), state, toolName, args));
        }
        reviewService.record(workflowId, review);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("message", "Analysis review recorded on the turn.");
        data.put("workflowId", workflowId);
        data.put("overall", review.overall());
        return ToolResponse.success(data);
    }

    // 카드를 누르는 사람이 기록한 사람이다 — 이 호출을 실행하는 신원이 곧 reviewer 다.
    private static AnalysisReview review(ToolState state, SubmitAnalysisReviewArgs args) {
        // 분석가가 전체 판단을 말하지 않았으면 비어 있는 것이 맞다 — 모델이 채우지 않는다
        AnalysisReview.Overall overall = args.overall() == null || args.overall().isBlank() ? null
                : enumOf(AnalysisReview.Overall.class, args.overall(), "overall");
        List<AnalysisReview.Point> points = new ArrayList<>();
        for (SubmitAnalysisReviewArgs.Point p : args.points() == null ? List.<SubmitAnalysisReviewArgs.Point>of()
                : args.points()) {
            AnalysisReview.Reaction reaction = enumOf(AnalysisReview.Reaction.class, p.reaction(), "points[].reaction");
            String spot = text(p.spot(), "points[].spot");
            if (spot == null) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                        "points[].spot is required — which place in the trace the reaction is about");
            }
            points.add(new AnalysisReview.Point(spot, text(p.agentSaw(), "points[].agentSaw"), reaction,
                    text(p.reason(), "points[].reason")));
        }
        if (points.size() > MAX_POINTS) {
            throw tooMany("points", MAX_POINTS);
        }
        AnalysisReview.WouldDo wouldDo = null;
        if (args.wouldDo() != null) {
            SubmitAnalysisReviewArgs.WouldDo w = args.wouldDo();
            wouldDo = new AnalysisReview.WouldDo(text(w.when(), "wouldDo.when"), text(w.action(), "wouldDo.action"),
                    text(w.checkQuery(), "wouldDo.checkQuery"), text(w.resultSummary(), "wouldDo.resultSummary"));
        }
        List<AnalysisReview.Candidate> candidates = new ArrayList<>();
        for (SubmitAnalysisReviewArgs.Candidate c : args.candidates() == null
                ? List.<SubmitAnalysisReviewArgs.Candidate>of() : args.candidates()) {
            String signal = text(c.signal(), "candidates[].signal");
            String action = text(c.action(), "candidates[].action");
            if (signal == null || action == null) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                        "A candidate is a pair — candidates[].signal (what is seen) and candidates[].action (what is "
                                + "then checked)");
            }
            candidates.add(new AnalysisReview.Candidate(signal, action));
        }
        if (candidates.size() > MAX_CANDIDATES) {
            throw tooMany("candidates", MAX_CANDIDATES);
        }
        String actor = state.getActingUserId() != null ? state.getActingUserId() : state.getUserId();
        return new AnalysisReview(actor, Instant.now().toString(), overall, points.isEmpty() ? null : points, wouldDo,
                candidates.isEmpty() ? null : candidates);
    }

    private static <E extends Enum<E>> E enumOf(Class<E> type, String value, String field) {
        if (value != null && !value.isBlank()) {
            try {
                return Enum.valueOf(type, value.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                // 아래에서 허용 값을 알린다
            }
        }
        throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                field + " must be one of " + List.of(type.getEnumConstants()));
    }

    private static String text(String value, String field) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String trimmed = value.strip();
        if (trimmed.length() > MAX_TEXT) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    field + " is longer than " + MAX_TEXT + " characters — keep the analyst's point, not the whole result");
        }
        return trimmed;
    }

    private static BusinessException tooMany(String field, int max) {
        return new BusinessException(ExceptionMessage.INVALID_INPUT,
                field + " holds at most " + max + " entries");
    }
}
