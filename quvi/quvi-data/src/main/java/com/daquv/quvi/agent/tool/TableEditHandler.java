package com.daquv.quvi.agent.tool;

import com.daquv.quvi.service.tool.AbstractToolHandler;
import com.daquv.quvi.service.tool.ChangeEntry;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.EditTableArgs;
import com.daquv.quvi.agent.tool.dto.EditTableData;
import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData;
import com.daquv.quvi.dto.sl.CascadeDeletePreviewDto;
import com.daquv.quvi.dto.sl.SlTableDto;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.sl.SemanticAccessRuleService;
import com.daquv.quvi.service.sl.SemanticLayerService;
import com.daquv.quvi.service.sl.SemanticIdentityHelper;
import com.daquv.quvi.service.sl.EvalCaseImpactService;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public class TableEditHandler extends AbstractToolHandler<ToolState, EditTableArgs> {

    private final SemanticLayerService semanticLayerService;
    private final SemanticTableRepository tableRepository;
    private final EvalCaseImpactService evalCaseImpactService;
    private final AccessRulesEdit accessRulesEdit;

    public TableEditHandler(SemanticLayerService semanticLayerService,
            SemanticTableRepository tableRepository,
            EvalCaseImpactService evalCaseImpactService) {
        this(semanticLayerService, tableRepository, evalCaseImpactService, null);
    }

    /** {@code accessRules} 가 null 이면 Access Rule 을 고치는 호출은 거절된다. */
    public TableEditHandler(SemanticLayerService semanticLayerService,
            SemanticTableRepository tableRepository,
            EvalCaseImpactService evalCaseImpactService,
            SemanticAccessRuleService accessRules) {
        super(EditTableArgs.class);
        this.semanticLayerService = semanticLayerService;
        this.tableRepository = tableRepository;
        this.evalCaseImpactService = evalCaseImpactService;
        this.accessRulesEdit = new AccessRulesEdit(accessRules, evalCaseImpactService);
    }

    @Override
    public boolean canHandle(String toolName) {
        return ToolName.EDIT_TABLE.matches(toolName);
    }

    @Override
    public Optional<String> auditTarget(ToolState state, String toolName, Map<String, Object> arguments) {
        return SemanticItemAuditTarget.table(tableRepository, state.getVersionId(), arguments);
    }

    @Override
    protected String handle(ToolState state, String toolName, EditTableArgs args) {
        Long versionId = state.getVersionId();
        if (versionId == null) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, "versionId is not set");
        }

        String tableName = args.tableName();
        if (tableName == null || tableName.isBlank()) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "'tableName' is required");
        }
        // semantic table 이름이 먼저고, physical table 이름은 그 이름을 든 table 이 하나일 때만 받는다(SemanticIdentityHelper).
        Optional<SemanticTable> tableOpt = SemanticIdentityHelper.resolveTable(tableRepository, versionId, tableName);
        if (tableOpt.isEmpty()) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "Table not found: " + tableName);
        }

        SemanticTable table = tableOpt.get();
        if (args.accessRules() != null) {
            return accessRulesEdit.handle(state, toolName, args, table, SemanticIdentityHelper.forTable(table));
        }
        String beforeDesc = table.getDescription();
        String beforeName = SemanticIdentityHelper.forTable(table);
        String newName = args.newName() == null || args.newName().isBlank() ? null : args.newName().trim();
        boolean renaming = newName != null && !newName.equals(beforeName);
        // blank 설명은 "안 줌"이다 — EditColumn 과 같은 인자 계약. 비우는 길로 읽으면 EditColumn 에서 익힌 대로
        // "" 를 보낸 agent 가 테이블 설명을 지운다.
        String description = args.description() == null || args.description().isBlank() ? null : args.description();
        boolean descriptionChanged = description != null && !Objects.equals(beforeDesc, description);
        // 설명과 달리 빈 글은 "지운다" 다 — 화면에서 칸을 비우면 DB Source 의 기본으로 돌아간다(web_quvi 와 같다). 저장 경로는
        // null 을 "그대로" 로 읽으므로 지운 값은 빈 글로 남는다.
        String beforeSchema = table.getSchemaName();
        String beforeDb = table.getDbName();
        String schemaName = args.schemaName() == null ? null : args.schemaName().trim();
        String dbName = args.dbName() == null ? null : args.dbName().trim();
        boolean schemaChanged = schemaName != null && !schemaName.equals(trimmed(beforeSchema));
        boolean dbChanged = dbName != null && !dbName.equals(trimmed(beforeDb));

        // 저장본과 같은 제출은 쓰지 않고 거부하며 지금 값을 echo 한다 — ColumnEditHandler 와 같다.
        if (!renaming && !descriptionChanged && !schemaChanged && !dbChanged) {
            String noOp = buildNoOpMessage(beforeName, beforeDesc);
            if (schemaName != null || dbName != null) {
                noOp += "\n--- current schemaName ---\n" + trimmed(beforeSchema)
                        + "\n--- current dbName ---\n" + trimmed(beforeDb);
            }
            return ToolResponse.error(ToolResponse.NO_OP_EDIT, noOp);
        }

        SlTableDto dto = new SlTableDto();
        dto.setName(renaming ? newName : table.getName());
        dto.setDescription(description != null ? description : beforeDesc);
        dto.setDbName(dbChanged ? dbName : beforeDb);
        dto.setSchemaName(schemaChanged ? schemaName : beforeSchema);
        dto.setTableName(table.getTableName());

        // 화면과 같은 경로다 — 이름 겹침 거부와 rename cascade 를 service 가 한다. 다시 쓰일 본문이 있으면
        // 사람이 카드를 누르기 전에는 아무것도 저장하지 않고 목록만 돌아온다.
        Object outcome = semanticLayerService.updateTable(table.getVersionId(), table.getTableId(), dto,
                state.confirms(args.confirm()));
        if (outcome instanceof CascadeDeletePreviewDto preview) {
            return ToolResponse.success(ConfirmRequiredData.forRename(beforeName, newName, preview, state,
                    toolName, args));
        }
        // rename 이면 service 가 dto 설명의 자기 인용([[OLD]])을 새 이름으로 고쳐 저장한다 — 보고와 인용 검사는
        // 제출한 글이 아니라 저장된 글로 한다. 제출본으로 보면 이미 고쳐진 인용을 대상 없다고 경고하고, agent 는
        // 편집이 안 먹었다고 읽어 같은 호출을 되풀이한다.
        String savedDesc = dto.getDescription();

        List<ChangeEntry> changes = new ArrayList<>();
        if (renaming) {
            changes.add(ChangeEntry.edited("name", beforeName, newName));
        }
        if (descriptionChanged) {
            changes.add(ChangeEntry.edited("description", beforeDesc, savedDesc));
        }
        if (schemaChanged) {
            changes.add(ChangeEntry.edited("schemaName", beforeSchema, schemaName));
        }
        if (dbChanged) {
            changes.add(ChangeEntry.edited("dbName", beforeDb, dbName));
        }

        return ToolResponse.success(new EditTableData(
                "Table updated successfully",
                tableName,
                changes,
                // 그대로인 설명의 경고는 직전 저장 때 이미 돌려줬다 — ColumnEditHandler 와 같다
                DescriptionCitationWarnings.of(semanticLayerService, table.getVersionId(),
                        descriptionChanged ? savedDesc : null),
                AffectedEvalCases.of(evalCaseImpactService, impact -> impact.ofTable(table.getVersionId(),
                        table.getTableId(), state.getUserId()))));
    }

    private static String buildNoOpMessage(String currentName, String currentDescription) {
        return "No change applied — the submitted values already match the saved table "
                + "(nothing was written). If the text you intend to add/remove is not present "
                + "below, you are likely editing a different table. If it is already correct, do NOT "
                + "re-submit the same edit — investigate elsewhere (other tables/columns/joins, or the "
                + "generated SQL itself).\n"
                + "--- current name ---\n" + currentName + "\n"
                + "--- current description ---\n" + (currentDescription == null ? "" : currentDescription);
    }

    private static String trimmed(String value) {
        return value == null ? "" : value.trim();
    }
}
