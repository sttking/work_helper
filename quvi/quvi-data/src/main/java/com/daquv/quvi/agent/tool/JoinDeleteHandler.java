package com.daquv.quvi.agent.tool;

import com.daquv.quvi.service.tool.AbstractToolHandler;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.AffectedTests;
import com.daquv.quvi.agent.tool.dto.CardSpeech;
import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData;
import com.daquv.quvi.agent.tool.dto.DeleteJoinArgs;
import com.daquv.quvi.agent.tool.dto.DeleteJoinData;
import com.daquv.quvi.dto.sl.CascadeDeletePreviewDto;
import com.daquv.quvi.entity.SemanticJoin;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.repository.SemanticJoinRepository;
import com.daquv.quvi.service.sl.SemanticIdentityHelper;
import com.daquv.quvi.service.sl.SemanticLayerService;
import com.daquv.quvi.service.sl.EvalCaseImpactService;

import java.util.List;

public class JoinDeleteHandler extends AbstractToolHandler<ToolState, DeleteJoinArgs> {

    private final SemanticLayerService semanticLayerService;
    private final SemanticJoinRepository joinRepository;
    private final EvalCaseImpactService evalCaseImpactService;

    /** @param evalCaseImpactService null 이면 Eval Case 를 가리지 못한 것으로 답한다 */
    public JoinDeleteHandler(SemanticLayerService semanticLayerService, SemanticJoinRepository joinRepository,
                             EvalCaseImpactService evalCaseImpactService) {
        super(DeleteJoinArgs.class);
        this.semanticLayerService = semanticLayerService;
        this.joinRepository = joinRepository;
        this.evalCaseImpactService = evalCaseImpactService;
    }

    @Override
    public boolean canHandle(String toolName) {
        return ToolName.DELETE_JOIN.matches(toolName);
    }

    @Override
    protected String handle(ToolState state, String toolName, DeleteJoinArgs args) {
        Long versionId = state.getVersionId();
        if (versionId == null) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, "versionId is not set");
        }
        if (args.name() == null || args.name().isBlank()) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "'name' is required to identify the join");
        }
        String name = args.name().trim();
        SemanticJoin join = SemanticIdentityHelper.resolveJoin(joinRepository, versionId, name).orElse(null);
        if (join == null) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "Join not found with name: " + name);
        }
        AffectedTests tests = AffectedEvalCases.of(evalCaseImpactService,
                impact -> impact.ofJoin(join.getVersionId(), List.of(join.getExpr()), state.getUserId()));
        // join 은 함께 지울 것이 없다 — 카드는 Gold SQL 이 그 join 의 table 들을 딛는 Eval Case 가 있을 때만 선다.
        if (!state.confirms(args.confirm()) && AffectedEvalCases.reachesAny(tests)) {
            return ToolResponse.success(ConfirmRequiredData.forDelete(List.of(join.getName()),
                    CascadeDeletePreviewDto.builder().build(), tests,
                    CardSpeech.of(Said.of("lead.delete.join", "target", join.getName())), state, toolName, args));
        }
        semanticLayerService.deleteJoin(join.getVersionId(), join.getJoinId());

        return ToolResponse.success(new DeleteJoinData(
                "Join deleted successfully",
                join.getName(), tests));
    }
}
