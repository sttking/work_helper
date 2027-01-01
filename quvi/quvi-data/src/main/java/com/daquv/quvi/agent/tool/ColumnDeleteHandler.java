package com.daquv.quvi.agent.tool;

import com.daquv.quvi.service.tool.AbstractToolHandler;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.AffectedTests;
import com.daquv.quvi.agent.tool.dto.CardSpeech;
import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData;
import com.daquv.quvi.agent.tool.dto.DeleteColumnArgs;
import com.daquv.quvi.agent.tool.dto.DeleteColumnData;
import com.daquv.quvi.dto.sl.CascadeDeletePreviewDto;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.sl.SemanticLayerService;
import com.daquv.quvi.service.sl.EvalCaseImpactService;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * import-from-db 가 DEPRECATED 로 둔(물리 column 이 사라진) semantic column 을 대화의 Branch 에서 지운다.
 */
public class ColumnDeleteHandler extends AbstractToolHandler<ToolState, DeleteColumnArgs> {

    private final SemanticLayerService semanticLayerService;
    private final SemanticTableRepository tableRepository;
    private final SemanticColumnRepository columnRepository;
    private final EvalCaseImpactService evalCaseImpactService;

    /** @param evalCaseImpactService null 이면 Eval Case 를 가리지 못한 것으로 답한다 */
    public ColumnDeleteHandler(SemanticLayerService semanticLayerService, SemanticTableRepository tableRepository,
                               SemanticColumnRepository columnRepository, EvalCaseImpactService evalCaseImpactService) {
        super(DeleteColumnArgs.class);
        this.semanticLayerService = semanticLayerService;
        this.tableRepository = tableRepository;
        this.columnRepository = columnRepository;
        this.evalCaseImpactService = evalCaseImpactService;
    }

    @Override
    public boolean canHandle(String toolName) {
        return ToolName.DELETE_COLUMN.matches(toolName);
    }

    @Override
    public Optional<String> auditTarget(ToolState state, String toolName, Map<String, Object> arguments) {
        return SemanticItemAuditTarget.column(tableRepository, columnRepository, state.getVersionId(),
                arguments);
    }

    @Override
    protected String handle(ToolState state, String toolName, DeleteColumnArgs args) {
        Long versionId = state.getVersionId();
        if (versionId == null) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, "versionId is not set");
        }
        if (args.columnName() == null || args.columnName().isBlank()) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "'columnName' is required");
        }
        ColumnRefResolver.Resolved resolved = ColumnRefResolver.resolve(
                tableRepository, columnRepository, versionId, args.columnName().trim());
        if (!resolved.ok()) {
            return resolved.error();
        }
        SemanticColumn column = resolved.column();
        String display = resolved.displayName();

        // 거절 자체는 service 가 한다(DEPRECATED 만 지운다). 여기서 먼저 보는 것은 agent 가 다음에 할 일을 말하기 위해서다 —
        // GetTableSchema 는 DEPRECATED column 을 보이지 않아, 그 table 에 지울 수 있는 column 이 무엇인지 여기서만 안다.
        if (column.getVisibility() != ColumnVisibility.DEPRECATED) {
            List<String> deprecated = columnRepository
                    .findByVersionIdAndTableIdOrderByNameAsc(versionId, column.getTableId()).stream()
                    .filter(c -> c.getVisibility() == ColumnVisibility.DEPRECATED)
                    .map(SemanticColumn::getName)
                    .toList();
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET,
                    "Only a DEPRECATED column can be deleted; " + display + " is " + column.getVisibility()
                            + ". To take it off the query surface use SetColumnVisibility with EXCLUDED. "
                            + (deprecated.isEmpty()
                                    ? resolved.semanticTableName() + " has no DEPRECATED column."
                                    : "DEPRECATED columns of " + resolved.semanticTableName() + ": " + deprecated));
        }

        boolean confirmed = state.confirms(args.confirm());
        AffectedTests tests = AffectedEvalCases.of(evalCaseImpactService,
                impact -> impact.ofColumn(versionId, column.getColumnId(), state.getUserId()));
        // Gold SQL 이 이 column 을 쓰는 Eval Case 는 지운 뒤 실패한다 — 함께 걷을 것이 없어도 사람이 보고 누른다.
        if (!confirmed && AffectedEvalCases.reachesAny(tests)) {
            return card(display, semanticLayerService.previewColumnDeletion(versionId, column.getColumnId()), tests,
                    state, toolName, args);
        }
        CascadeDeletePreviewDto preview = semanticLayerService.deleteColumn(versionId, column.getColumnId(), confirmed);
        if (preview != null) {
            return card(display, preview, tests, state, toolName, args);
        }
        return ToolResponse.success(new DeleteColumnData("Column deleted successfully", display, tests));
    }

    private static String card(String display, CascadeDeletePreviewDto preview, AffectedTests tests,
                               ToolState state, String toolName, DeleteColumnArgs args) {
        CardSpeech speech = CardSpeech.of(Said.of("lead.delete.column", "target", display),
                takesAlong(preview) ? Said.of("effect.delete.column") : null);
        return ToolResponse.success(ConfirmRequiredData.forDelete(List.of(display), preview, tests, speech, state,
                toolName, args));
    }

    /** 함께 지워지는 Expression·Join 이 있는가. */
    static boolean takesAlong(CascadeDeletePreviewDto preview) {
        return preview.getExpressions() != null && !preview.getExpressions().isEmpty()
                || preview.getJoins() != null && !preview.getJoins().isEmpty();
    }
}
