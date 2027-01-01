package com.daquv.quvi.agent.tool;

import com.daquv.quvi.service.tool.AbstractToolHandler;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.AffectedTests;
import com.daquv.quvi.agent.tool.dto.CardSpeech;
import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData;
import com.daquv.quvi.agent.tool.dto.DeleteTableArgs;
import com.daquv.quvi.agent.tool.dto.DeleteTableData;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.sl.SemanticIdentityHelper;
import com.daquv.quvi.service.sl.SemanticLayerService;
import com.daquv.quvi.service.sl.EvalCaseImpactService;

import java.util.Map;
import java.util.Optional;

/**
 * semantic table 하나를 그 semantic column 들과 함께 대화의 Branch 에서 지운다 — 늘 사람이 누르는 카드로만.
 */
public class TableDeleteHandler extends AbstractToolHandler<ToolState, DeleteTableArgs> {

    private final SemanticLayerService semanticLayerService;
    private final SemanticTableRepository tableRepository;
    private final EvalCaseImpactService evalCaseImpactService;

    /** @param evalCaseImpactService null 이면 Eval Case 를 가리지 못한 것으로 답한다 */
    public TableDeleteHandler(SemanticLayerService semanticLayerService, SemanticTableRepository tableRepository,
                              EvalCaseImpactService evalCaseImpactService) {
        super(DeleteTableArgs.class);
        this.semanticLayerService = semanticLayerService;
        this.tableRepository = tableRepository;
        this.evalCaseImpactService = evalCaseImpactService;
    }

    @Override
    public boolean canHandle(String toolName) {
        return ToolName.DELETE_TABLE.matches(toolName);
    }

    @Override
    public Optional<String> auditTarget(ToolState state, String toolName, Map<String, Object> arguments) {
        return SemanticItemAuditTarget.table(tableRepository, state.getVersionId(), arguments);
    }

    @Override
    protected String handle(ToolState state, String toolName, DeleteTableArgs args) {
        Long versionId = state.getVersionId();
        if (versionId == null) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, "versionId is not set");
        }
        if (args.tableName() == null || args.tableName().isBlank()) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "'tableName' is required");
        }
        Optional<SemanticTable> tableOpt = SemanticIdentityHelper.resolveTable(
                tableRepository, versionId, args.tableName().trim());
        if (tableOpt.isEmpty()) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "Table not found: " + args.tableName());
        }
        SemanticTable table = tableOpt.get();
        AffectedTests tests = AffectedEvalCases.of(evalCaseImpactService,
                impact -> impact.ofTable(versionId, table.getTableId(), state.getUserId()));

        // 함께 걷을 것이 없어도 카드를 세운다 — 함께 지워지는 column 설명은 한 table 을 다듬은 일의 전부라, Expression 하나를
        // 지우는 것과 달리 agent 혼자 정하게 두지 않는다. 화면도 이 삭제마다 확인창을 띄운다.
        if (!state.confirms(args.confirm())) {
            return ToolResponse.success(ConfirmRequiredData.forTableDelete(table.getName(),
                    semanticLayerService.previewTableDeletion(versionId, table.getTableId()), tests,
                    CardSpeech.of(Said.of("lead.delete.table", "target", table.getName()),
                            Said.of("effect.delete.table")),
                    state, toolName, args));
        }
        semanticLayerService.deleteTable(versionId, table.getTableId(), true);
        return ToolResponse.success(new DeleteTableData("Table deleted successfully", table.getName(), tests));
    }
}
