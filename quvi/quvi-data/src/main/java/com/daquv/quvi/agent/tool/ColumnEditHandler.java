package com.daquv.quvi.agent.tool;

import com.daquv.quvi.service.tool.AbstractToolHandler;
import com.daquv.quvi.service.tool.ChangeEntry;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.EditColumnArgs;
import com.daquv.quvi.agent.tool.dto.EditColumnData;
import com.daquv.quvi.agent.tool.dto.EditColumnListData;
import com.daquv.quvi.agent.tool.dto.AffectedTests;
import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData;
import com.daquv.quvi.dto.sl.SlColumnDto;
import com.daquv.quvi.entity.ColumnAdditivity;
import com.daquv.quvi.entity.ColumnDisplayType;
import com.daquv.quvi.entity.ColumnNotation;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.sl.SemanticEncPreviewService;
import com.daquv.quvi.service.sl.SemanticIdentityHelper;
import com.daquv.quvi.service.sl.SemanticLayerService;
import com.daquv.quvi.service.sl.EvalCaseImpactService;
import com.daquv.quvi.service.sl.SlTextStoreKey;
import com.daquv.quvi.service.sql.mask.MaskFormatPreviewService;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Semantic Layer 컬럼의 설명·additivity·Notation·Display Type·이름을 고친다. 이름 바꾸기와 Masking·키 이름은 카드로 가는
 * 단건의 길이고, {@code columns} 는 앞의 네 칸만 컬럼 여럿에 한 번에 쓴다.
 */
public class ColumnEditHandler extends AbstractToolHandler<ToolState, EditColumnArgs> {

    static final int MAX_COLUMNS = 200;

    private final SemanticLayerService semanticLayerService;
    private final SemanticTableRepository tableRepository;
    private final SemanticColumnRepository columnRepository;
    private final TextStoreService textStoreService;
    private final EvalCaseImpactService evalCaseImpactService;
    private final ColumnMaskingEdit maskingEdit;

    public ColumnEditHandler(SemanticLayerService semanticLayerService,
            SemanticTableRepository tableRepository,
            SemanticColumnRepository columnRepository,
            TextStoreService textStoreService,
            EvalCaseImpactService evalCaseImpactService) {
        this(semanticLayerService, tableRepository, columnRepository, textStoreService, evalCaseImpactService, null,
                null);
    }

    /** 미리보기 service 가 null 이면 카드는 그 미리보기 없이 선다. */
    public ColumnEditHandler(SemanticLayerService semanticLayerService,
            SemanticTableRepository tableRepository,
            SemanticColumnRepository columnRepository,
            TextStoreService textStoreService,
            EvalCaseImpactService evalCaseImpactService,
            MaskFormatPreviewService maskFormatPreview,
            SemanticEncPreviewService encPreview) {
        super(EditColumnArgs.class);
        this.semanticLayerService = semanticLayerService;
        this.tableRepository = tableRepository;
        this.columnRepository = columnRepository;
        this.textStoreService = textStoreService;
        this.evalCaseImpactService = evalCaseImpactService;
        this.maskingEdit = new ColumnMaskingEdit(semanticLayerService, maskFormatPreview, encPreview,
                evalCaseImpactService);
    }

    @Override
    public boolean canHandle(String toolName) {
        return ToolName.EDIT_COLUMN.matches(toolName);
    }

    @Override
    public Optional<String> auditTarget(ToolState state, String toolName, Map<String, Object> arguments) {
        return SemanticItemAuditTarget.column(tableRepository, columnRepository, state.getVersionId(),
                arguments);
    }

    @Override
    protected String handle(ToolState state, String toolName, EditColumnArgs args) {
        Long versionId = state.getVersionId();
        if (versionId == null) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, "versionId is not set");
        }

        if (args.columns() != null) {
            if (args.givesSingleForm()) {
                return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "Give 'columns' alone — not with columnName, "
                        + "description, additivity, notation, displayType, newName, Masking, key names or confirm. "
                        + "A rename and Masking or key names go through a single call");
            }
            return editContents(state, versionId, args.columns());
        }

        String input = args.columnName();
        if (input == null || input.isBlank()) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "'columnName' is required");
        }

        ColumnRefResolver.Resolved resolved =
                ColumnRefResolver.resolve(tableRepository, columnRepository, versionId, input);
        if (!resolved.ok()) {
            return resolved.error();
        }
        SemanticColumn column = resolved.column();
        String displayName = resolved.displayName();

        // Masking·키 이름은 누가 무엇을 보는지 정해 카드로만 바뀐다 — 노출 여부와 무관하게 걸리므로 INCLUDED 판정 앞이다.
        if (args.touchesMasking()) {
            return maskingEdit.handle(state, toolName, args, column, displayName,
                    textStoreService.read(TextStoreEntityType.GRAPH_COLUMN,
                            SlTextStoreKey.of(column.getVersionId(), column.getColumnId()), "description"));
        }

        boolean hasDescription = args.description() != null && !args.description().isBlank();
        boolean hasAdditivity = args.additivity() != null;
        boolean hasNotation = args.notation() != null;
        boolean hasDisplayType = args.displayType() != null;
        String newName = args.newName() == null || args.newName().isBlank() ? null : args.newName().trim();
        if (!hasDescription && !hasAdditivity && !hasNotation && !hasDisplayType && newName == null) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT,
                    "'description', 'additivity', 'notation', 'displayType' or 'newName' is required");
        }
        Requested requested;
        try {
            requested = Requested.parse(args.additivity(), args.notation(), args.displayType());
        } catch (IllegalArgumentException e) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, e.getMessage());
        }
        ColumnAdditivity requestedAdditivity = requested.additivity();
        String requestedNotation = requested.notation();
        String requestedDisplayType = requested.displayType();

        // INCLUDED 컬럼만 고친다 — EXCLUDED·DEPRECATED 는 agent prompt 에 닿지 않아 고쳐도 의미가 없다.
        // 노출 여부 자체는 운영자의 결정이고 SetColumnVisibility 소관이다.
        ColumnVisibility currentType = column.getVisibility();
        if (currentType != ColumnVisibility.INCLUDED) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT,
                    "Column cannot be edited: " + displayName + " (" + currentType
                            + ") — only INCLUDED columns are edited");
        }

        String beforeDesc = textStoreService.read(TextStoreEntityType.GRAPH_COLUMN,
                SlTextStoreKey.of(column.getVersionId(), column.getColumnId()), "description");

        ColumnAdditivity beforeAdditivity = column.getAdditivity();
        String beforeNotation = column.getNotation();
        String beforeDisplayType = column.getDisplayType();
        String afterDesc = hasDescription ? args.description() : beforeDesc;

        String beforeName = SemanticIdentityHelper.forColumn(column);
        boolean renaming = newName != null && !newName.equals(beforeName);
        boolean descriptionChanged = hasDescription && !Objects.equals(beforeDesc, args.description());
        boolean additivityChanged = hasAdditivity && beforeAdditivity != requestedAdditivity;
        boolean notationChanged = hasNotation && !Objects.equals(beforeNotation, requestedNotation);
        boolean displayTypeChanged = hasDisplayType && !Objects.equals(beforeDisplayType, requestedDisplayType);

        // 저장본과 같은 제출은 쓰지 않고 거부하며 지금 값을 echo 한다 — success 로 돌리면 "진전 없음" 신호가 없고,
        // 저장된 설명이 안 보이면 LLM 은 제출 == 저장본임을 몰라 같은 설명을 되풀이해 보낸다(case-17).
        if (!renaming && !descriptionChanged && !additivityChanged && !notationChanged && !displayTypeChanged) {
            return ToolResponse.error(ToolResponse.NO_OP_EDIT, buildNoOpMessage(beforeName, beforeDesc,
                    hasAdditivity ? (beforeAdditivity != null ? beforeAdditivity.name() : "") : null,
                    hasNotation ? Objects.toString(beforeNotation, "") : null,
                    hasDisplayType ? Objects.toString(beforeDisplayType, "") : null));
        }

        SlColumnDto dto = contentDto(column, renaming ? newName : column.getName(), afterDesc, hasAdditivity,
                hasNotation, hasDisplayType, requested);

        // 화면과 같은 경로다 — 다시 쓰일 본문이 있으면 사람이 카드를 누르기 전에는 아무것도 저장하지 않고 목록만 돌아온다.
        // 종류는 지금 값 그대로라 status cascade 는 돌지 않는다.
        SemanticLayerService.ColumnUpdate outcome = semanticLayerService.updateColumn(column.getVersionId(),
                column.getColumnId(), dto, state.confirms(args.confirm()));
        if (outcome instanceof SemanticLayerService.ColumnCascadePreview pending) {
            return ToolResponse.success(ConfirmRequiredData.forRename(displayName, newName, pending.preview(), state,
                    toolName, args));
        }
        // rename 이면 service 가 dto 설명의 자기 인용을 새 이름으로 고쳐 저장한다 — TableEditHandler 와 같이
        // 보고와 인용 검사는 저장된 글로 한다.
        String savedDesc = dto.getDescription();

        List<ChangeEntry> changes = new ArrayList<>();
        if (renaming) {
            changes.add(ChangeEntry.edited("name", beforeName, newName));
        }
        if (descriptionChanged) {
            changes.add(ChangeEntry.edited("description", beforeDesc, savedDesc));
        }
        if (additivityChanged) {
            changes.add(ChangeEntry.edited("additivity",
                    beforeAdditivity != null ? beforeAdditivity.name() : null,
                    requestedAdditivity != null ? requestedAdditivity.name() : null));
        }
        if (notationChanged) {
            changes.add(ChangeEntry.edited("notation", beforeNotation, requestedNotation));
        }
        if (displayTypeChanged) {
            changes.add(ChangeEntry.edited("displayType", beforeDisplayType, requestedDisplayType));
        }

        return ToolResponse.success(new EditColumnData(
                "Column updated successfully",
                displayName,
                changes,
                // 그대로인 설명의 경고는 직전 저장 때 이미 돌려줬다 — 다시 보이면 agent 는 아직 안 고쳐졌다고
                // 읽고 같은 인자를 되풀이한다
                DescriptionCitationWarnings.of(semanticLayerService, versionId,
                        descriptionChanged ? savedDesc : null, column.getColumnId()),
                AffectedEvalCases.of(evalCaseImpactService, impact -> impact.ofColumn(column.getVersionId(),
                        column.getColumnId(), state.getUserId()))));
    }

    private record Requested(ColumnAdditivity additivity, String notation, String displayType) {

        /** 어휘 밖의 값이면 agent 가 읽을 까닭을 message 로 던진다. */
        static Requested parse(String additivity, String notation, String displayType) {
            ColumnAdditivity parsedAdditivity;
            try {
                parsedAdditivity = ColumnAdditivity.parse(additivity);
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("Unknown additivity: " + additivity);
            }
            return new Requested(parsedAdditivity, ColumnNotation.parse(notation), ColumnDisplayType.parse(displayType));
        }
    }

    private static SlColumnDto contentDto(SemanticColumn column, String name, String description, boolean hasAdditivity,
                                          boolean hasNotation, boolean hasDisplayType, Requested requested) {
        SlColumnDto dto = new SlColumnDto();
        dto.setName(name);
        dto.setVisibility(column.getVisibility());
        dto.setType(column.getType());
        dto.setLabel(column.getLabel());
        dto.setColumn(column.getColumn());
        // column.getDescription() 을 fallback 으로 두지 않는다 — 그 필드는 @Transient 라 이 경로에서
        // 언제나 null 이다(있는 값을 되쓰는 것처럼 보이지만 아니다). 가산성만 고치는 호출은
        // text store 에서 읽은 현재 설명을 되쓴다.
        dto.setDescription(description);
        if (hasAdditivity) {
            dto.setAdditivity(requested.additivity() != null ? requested.additivity().name() : "");
        }
        if (hasNotation) {
            dto.setNotation(requested.notation() != null ? requested.notation() : "");
        }
        if (hasDisplayType) {
            dto.setDisplayType(requested.displayType() != null ? requested.displayType() : "");
        }
        return dto;
    }

    /**
     * 컬럼 여럿의 설명·additivity·Notation·Display Type 을 한 번에 쓴다. 항목마다 단건과 같은 규칙으로 따로 검증하고 따로
     * 알린다 — 안 되는 항목은 이름과 까닭으로 알리고 되는 항목은 쓴다. 이름 바꾸기·Masking·키 이름은 카드로 가서 이 경로에 없다.
     */
    private String editContents(ToolState state, Long versionId, List<EditColumnArgs.ColumnEntry> entries) {
        if (entries.isEmpty()) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT,
                    "'columns' is empty — give {column, description | additivity | notation | displayType} entries");
        }
        if (entries.size() > MAX_COLUMNS) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT,
                    entries.size() + " columns given; one call takes at most " + MAX_COLUMNS
                            + " — send the rest in the next call");
        }
        List<ContentPlan> plans = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        for (EditColumnArgs.ColumnEntry entry : entries) {
            plans.add(plan(entry, versionId, seen));
        }

        List<EditColumnListData.Item> items = new ArrayList<>();
        List<Long> changedIds = new ArrayList<>();
        int changed = 0;
        int unchanged = 0;
        for (ContentPlan plan : plans) {
            if (!plan.writes()) {
                items.add(plan.item());
                unchanged += EditColumnListData.ALREADY_SET.equals(plan.item().outcome()) ? 1 : 0;
                continue;
            }
            SemanticColumn column = plan.column();
            try {
                SemanticLayerService.ColumnUpdate outcome = semanticLayerService.updateColumn(column.getVersionId(),
                        column.getColumnId(), plan.dto(), false);
                if (outcome instanceof SemanticLayerService.ColumnCascadePreview) {
                    items.add(new EditColumnListData.Item(plan.display(), EditColumnListData.REFUSED, null,
                            "Not written: this edit needs the operator's confirmation — use a single call", null));
                    continue;
                }
            } catch (RuntimeException e) {
                if (refusesWholeCall(e)) {
                    throw e;
                }
                items.add(new EditColumnListData.Item(plan.display(), EditColumnListData.REFUSED, null,
                        "Not written: " + e.getMessage(), null));
                continue;
            }
            changed++;
            changedIds.add(column.getColumnId());
            items.add(new EditColumnListData.Item(plan.display(), EditColumnListData.CHANGED, plan.fields(), null,
                    // 그대로인 설명의 경고는 직전 저장 때 이미 돌려줬다 — 단건과 같이 바뀐 설명만 검사한다
                    plan.fields().contains("description")
                            ? DescriptionCitationWarnings.of(semanticLayerService, versionId, plan.dto().getDescription(),
                                    column.getColumnId())
                            : null));
        }
        int notWritten = items.size() - changed - unchanged;
        String message = changed == 0
                ? "No change applied — nothing was written. Do NOT re-submit the same call; each item's reason is in items"
                : changed + " column(s) updated on the working Branch — answers from the deployed main Version keep "
                        + "the old values until the Branch is merged"
                        + (notWritten == 0 ? "" : "; " + notWritten + " item(s) were not written, see items");
        // Eval Case 의 Gold SQL 분석은 컬럼마다가 아니라 한 번이다 — 컬럼 수만큼 되풀이하면 "전부" 요청이 느려진다.
        AffectedTests affected = changedIds.isEmpty() ? null : AffectedEvalCases.of(evalCaseImpactService,
                impact -> impact.ofColumns(versionId, changedIds, state.getUserId()));
        return ToolResponse.success(new EditColumnListData(message, changed, unchanged, notWritten, items, affected));
    }

    private record ContentPlan(SemanticColumn column, String display, SlColumnDto dto, List<String> fields,
                               EditColumnListData.Item item) {
        // item 이 있으면 쓰지 않는 항목이고 알릴 말이 거기 있다. 없으면 쓸 항목이다.
        boolean writes() {
            return item == null;
        }
    }

    private ContentPlan plan(EditColumnArgs.ColumnEntry entry, Long versionId, Set<Long> seen) {
        String input = entry == null || entry.column() == null ? "" : entry.column().trim();
        if (input.isEmpty()) {
            return skipped(input, EditColumnListData.REFUSED,
                    "Each entry needs 'column' (TableName.columnName)");
        }
        boolean hasDescription = entry.description() != null && !entry.description().isBlank();
        boolean hasAdditivity = entry.additivity() != null;
        boolean hasNotation = entry.notation() != null;
        boolean hasDisplayType = entry.displayType() != null;
        if (!hasDescription && !hasAdditivity && !hasNotation && !hasDisplayType) {
            return skipped(input, EditColumnListData.REFUSED,
                    "Give at least one of 'description', 'additivity', 'notation' or 'displayType'; a rename and "
                            + "Masking or key names go through a single call");
        }
        ColumnRefResolver.Resolved resolved =
                ColumnRefResolver.resolve(tableRepository, columnRepository, versionId, input);
        if (resolved.ambiguous()) {
            return skipped(input, EditColumnListData.AMBIGUOUS, ToolResponse.errorReason(resolved.error()));
        }
        if (!resolved.ok()) {
            return skipped(input, EditColumnListData.NOT_FOUND, ToolResponse.errorReason(resolved.error()));
        }
        SemanticColumn column = resolved.column();
        String display = resolved.displayName();
        Requested requested;
        try {
            requested = Requested.parse(entry.additivity(), entry.notation(), entry.displayType());
        } catch (IllegalArgumentException e) {
            return skipped(display, EditColumnListData.REFUSED, e.getMessage());
        }
        if (column.getVisibility() != ColumnVisibility.INCLUDED) {
            return skipped(display, EditColumnListData.REFUSED, "Column cannot be edited (" + column.getVisibility()
                    + ") — only INCLUDED columns are edited");
        }
        if (!seen.add(column.getColumnId())) {
            return skipped(display, EditColumnListData.REFUSED, "Listed more than once — only its first entry is applied");
        }

        String beforeDesc = textStoreService.read(TextStoreEntityType.GRAPH_COLUMN,
                SlTextStoreKey.of(column.getVersionId(), column.getColumnId()), "description");
        List<String> fields = new ArrayList<>();
        if (hasDescription && !Objects.equals(beforeDesc, entry.description())) {
            fields.add("description");
        }
        if (hasAdditivity && column.getAdditivity() != requested.additivity()) {
            fields.add("additivity");
        }
        if (hasNotation && !Objects.equals(column.getNotation(), requested.notation())) {
            fields.add("notation");
        }
        if (hasDisplayType && !Objects.equals(column.getDisplayType(), requested.displayType())) {
            fields.add("displayType");
        }
        if (fields.isEmpty()) {
            return skipped(display, EditColumnListData.ALREADY_SET,
                    "Already has these values — nothing was written");
        }
        SlColumnDto dto = contentDto(column, column.getName(), hasDescription ? entry.description() : beforeDesc,
                hasAdditivity, hasNotation, hasDisplayType, requested);
        return new ContentPlan(column, display, dto, fields, null);
    }

    private static ContentPlan skipped(String column, String outcome, String reason) {
        return new ContentPlan(null, column, null, null,
                new EditColumnListData.Item(column, outcome, null, reason, null));
    }

    // additivity·notation·displayType 은 그 호출이 넘긴 것만 echo 한다 (null 이면 줄 자체가 없다).
    private static String buildNoOpMessage(String currentName, String currentDescription,
            String currentAdditivity, String currentNotation, String currentDisplayType) {
        StringBuilder sb = new StringBuilder()
                .append("No change applied — the submitted values already match the saved column ")
                .append("(nothing was written). If the text you intend to add/remove is not present ")
                .append("below, you are likely editing a different column. If it is already correct, do NOT ")
                .append("re-submit the same edit — investigate elsewhere (other columns/tables/expressions, or the ")
                .append("generated SQL itself).\n")
                .append("--- current name ---\n").append(currentName).append("\n")
                .append("--- current description ---\n").append(currentDescription == null ? "" : currentDescription);
        if (currentAdditivity != null) {
            sb.append("\n--- current additivity ---\n").append(currentAdditivity);
        }
        if (currentNotation != null) {
            sb.append("\n--- current notation ---\n").append(currentNotation);
        }
        if (currentDisplayType != null) {
            sb.append("\n--- current displayType ---\n").append(currentDisplayType);
        }
        return sb.toString();
    }
}
