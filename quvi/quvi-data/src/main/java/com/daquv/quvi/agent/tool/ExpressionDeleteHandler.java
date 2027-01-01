package com.daquv.quvi.agent.tool;

import com.daquv.quvi.service.tool.AbstractToolHandler;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.AffectedTests;
import com.daquv.quvi.agent.tool.dto.DeleteExpressionArgs;
import com.daquv.quvi.agent.tool.dto.CardSpeech;
import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData;
import com.daquv.quvi.agent.tool.dto.DeleteExpressionData;
import com.daquv.quvi.dto.sl.CascadeDeletePreviewDto;
import com.daquv.quvi.entity.SemanticExpression;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.service.sl.SemanticIdentityHelper;
import com.daquv.quvi.service.sl.SemanticLayerService;
import com.daquv.quvi.service.sl.EvalCaseImpactService;

import java.util.ArrayList;
import java.util.List;

public class ExpressionDeleteHandler extends AbstractToolHandler<ToolState, DeleteExpressionArgs> {

    private final SemanticLayerService semanticLayerService;
    private final SemanticExpressionRepository expressionRepository;
    private final EvalCaseImpactService evalCaseImpactService;

    /** @param evalCaseImpactService null 이면 Eval Case 를 가리지 못한 것으로 답한다 */
    public ExpressionDeleteHandler(SemanticLayerService semanticLayerService,
            SemanticExpressionRepository expressionRepository, EvalCaseImpactService evalCaseImpactService) {
        super(DeleteExpressionArgs.class);
        this.semanticLayerService = semanticLayerService;
        this.expressionRepository = expressionRepository;
        this.evalCaseImpactService = evalCaseImpactService;
    }

    @Override
    public boolean canHandle(String toolName) {
        return ToolName.DELETE_EXPRESSION.matches(toolName);
    }

    @Override
    protected String handle(ToolState state, String toolName, DeleteExpressionArgs args) {
        Long versionId = state.getVersionId();
        if (versionId == null) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, "versionId is not set");
        }

        if (args.name() == null || args.name().isBlank()) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "'name' is required to identify the expression");
        }
        String name = args.name().trim();
        SemanticExpression entity = SemanticIdentityHelper
                .resolveExpression(expressionRepository, versionId, name).orElse(null);
        if (entity == null) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT,
                    "Expression not found with name: " + name);
        }
        boolean confirmed = state.confirms(args.confirm());
        // 함께 지워질 부르는 식의 본문까지 본다 — 그것이 딛는 Semantic Column 을 Gold SQL 이 딛는 케이스에도 이 삭제가 닿는다.
        List<String> bodies = new ArrayList<>();
        bodies.add(entity.getExpr());
        semanticLayerService.expressionsDeletedWith(entity.getVersionId(), entity.getName())
                .forEach(caller -> bodies.add(caller.getExpr()));
        AffectedTests tests = AffectedEvalCases.of(evalCaseImpactService,
                impact -> impact.ofExpression(entity.getVersionId(), bodies, state.getUserId()));
        // 부르는 expression 이나 이름을 인용한 설명이 있으면 service 는 지우지 않고 preview 를 돌려준다 —
        // 그것을 버리고 성공으로 답하면 agent 는 지워지지 않은 것을 지웠다고 보고한다. 삭제를 agent 혼자 결정하게 두지 않는다.
        // Gold SQL 이 닿는 Eval Case 가 있어도 같다 — 그 케이스의 결과를 바꿀 수 있는 삭제다.
        if (!confirmed && AffectedEvalCases.reachesAny(tests)) {
            return card(entity, semanticLayerService.previewExpressionDeletion(entity.getVersionId(),
                    entity.getExpressionId()), tests, state, toolName, args);
        }
        CascadeDeletePreviewDto preview = semanticLayerService.deleteExpression(
                entity.getVersionId(), entity.getExpressionId(), confirmed);
        if (preview != null) {
            return card(entity, preview, tests, state, toolName, args);
        }

        return ToolResponse.success(new DeleteExpressionData(
                "Expression deleted successfully",
                entity.getName(), tests));
    }

    private static String card(SemanticExpression entity, CascadeDeletePreviewDto preview, AffectedTests tests,
                               ToolState state, String toolName, DeleteExpressionArgs args) {
        CardSpeech speech = CardSpeech.of(Said.of("lead.delete.expression", "target", entity.getName()),
                        ColumnDeleteHandler.takesAlong(preview)
                                ? Said.of("effect.delete.expression", "target", entity.getName()) : null)
                .forAgent("EditExpression replaces such a call.");
        return ToolResponse.success(ConfirmRequiredData.forDelete(List.of(entity.getName()), preview, tests, speech,
                state, toolName, args));
    }
}
