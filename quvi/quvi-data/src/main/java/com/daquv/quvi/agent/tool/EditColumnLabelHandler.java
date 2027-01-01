package com.daquv.quvi.agent.tool;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import com.daquv.quvi.service.tool.AbstractToolHandler;
import com.daquv.quvi.service.tool.ChangeEntry;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.ColumnLabelRow;
import com.daquv.quvi.agent.tool.dto.EditColumnLabelArgs;
import com.daquv.quvi.agent.tool.dto.CardSpeech;
import com.daquv.quvi.agent.tool.dto.CardValue;
import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData;
import com.daquv.quvi.agent.tool.dto.EditColumnLabelData;
import com.daquv.quvi.agent.tool.dto.EditColumnLabelListData;
import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.columnlabel.ColumnLabelDto;
import com.daquv.quvi.dto.sl.SlColumnDto;
import com.daquv.quvi.entity.ColumnDisplayType;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.PromptStatus;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.WorkflowType;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.sl.SemanticLayerService;
import com.daquv.quvi.service.sl.SlTextStoreKey;
import com.daquv.quvi.service.sl.columnlabel.ColumnLabelManagementService;
import com.daquv.quvi.service.sl.columnlabel.ColumnLabelManagementService.BulkAction;
import com.daquv.quvi.service.sl.manifest.SemanticService;
import com.daquv.quvi.util.Strings;

/**
 * 결과 열 하나의 이름을 운영자가 지시한 대로 고치거나 내린다. 어디에 쓸지는 agent 가 고르지 않고 여기서 정한다:
 * INCLUDED Semantic Column 으로 되짚어지는 열은 그 semantic column 의 label(working Branch), 아니면 Column Label 저장소
 * (Universe 전체에 즉시). 해소 순서가 Semantic Layer 먼저라, semantic column 이 있는 열을 저장소에 쓰면 보이지 않는다.
 * EXCLUDED·DEPRECATED semantic column 은 해소가 건너뛰므로 그 열은 저장소 쪽이다 — semantic column label 에 쓰면 성공해도
 * 보이지 않는다.
 *
 * <p>{@code labels} 는 Semantic Layer column 여럿을 Branch 에 한 번에 쓴다 — 저장소 쓰기는 이 경로에 없다.
 *
 * <p>저장소 쓰기는 첫 호출에서 실행하지 않는다 — Branch 가 없어 운영자가 결과를 보고 되돌릴 자리가 없다. id 로 고른 저장소 행의
 * 일괄 승인·거절·비활성도 같은 저장소 쓰기라 같은 카드로 간다.
 */
public class EditColumnLabelHandler extends AbstractToolHandler<ToolState, EditColumnLabelArgs> {

    static final String TARGET_SEMANTIC_LAYER = "SEMANTIC_LAYER";
    static final String TARGET_STORE = "COLUMN_LABEL_STORE";
    static final int MAX_BULK_IDS = 200;
    static final int MAX_LABELS = 200;

    private final ColumnLabelManagementService columnLabelManagementService;
    private final SemanticLayerService semanticLayerService;
    private final SemanticTableRepository tableRepository;
    private final SemanticColumnRepository columnRepository;
    private final TextStoreService textStoreService;

    public EditColumnLabelHandler(ColumnLabelManagementService columnLabelManagementService,
                                  SemanticLayerService semanticLayerService,
                                  SemanticTableRepository tableRepository,
                                  SemanticColumnRepository columnRepository,
                                  TextStoreService textStoreService) {
        super(EditColumnLabelArgs.class);
        this.columnLabelManagementService = columnLabelManagementService;
        this.semanticLayerService = semanticLayerService;
        this.tableRepository = tableRepository;
        this.columnRepository = columnRepository;
        this.textStoreService = textStoreService;
    }

    @Override
    public boolean canHandle(String toolName) {
        return ToolName.EDIT_COLUMN_LABEL.matches(toolName);
    }

    @Override
    protected String handle(ToolState state, String toolName, EditColumnLabelArgs args) {
        String userId = state.getUserId();
        if (userId == null) {
            return ToolResponse.error(ToolResponse.NOT_CONFIGURED, "userId is not set in AgentState");
        }
        if (args.labels() != null) {
            if (Strings.blankToNull(args.column()) != null || Strings.blankToNull(args.label()) != null
                    || Boolean.TRUE.equals(args.remove()) || (args.ids() != null && !args.ids().isEmpty())
                    || Strings.blankToNull(args.action()) != null) {
                return ToolResponse.error(ToolResponse.INVALID_ARGUMENT,
                        "Give 'labels' alone — not with column, label, remove, ids or action");
            }
            return writeSemanticLabels(state, args.labels());
        }
        boolean bulk = (args.ids() != null && !args.ids().isEmpty()) || Strings.blankToNull(args.action()) != null;
        if (bulk) {
            if (Strings.blankToNull(args.column()) != null || Strings.blankToNull(args.label()) != null
                    || Boolean.TRUE.equals(args.remove())) {
                return ToolResponse.error(ToolResponse.INVALID_ARGUMENT,
                        "Give either ids with action, or column with label or remove=true — not both");
            }
            return bulk(state, userId, toolName, args);
        }
        Long versionId = state.getVersionId();
        if (versionId == null) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, "versionId is not set");
        }
        if (args.column() == null || args.column().isBlank()) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "Give 'column', or 'ids' with 'action'");
        }
        String column = args.column().trim();
        String label = args.label() == null || args.label().isBlank() ? null : args.label().trim();
        boolean remove = Boolean.TRUE.equals(args.remove());
        if ((label != null) == remove) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "Give either 'label' or remove=true");
        }

        ColumnRefResolver.Resolved resolved =
                ColumnRefResolver.resolve(tableRepository, columnRepository, versionId, column);
        if (!resolved.ok() && !resolved.notFound()) {
            return resolved.error();
        }
        List<String> storeKeys = List.of(column);
        ColumnVisibility inactive = null;
        if (resolved.ok()) {
            SemanticColumn semanticColumn = resolved.column();
            ColumnVisibility visibility = semanticColumn.getVisibility();
            if (visibility.isInactive()) {
                inactive = visibility;
            } else {
                String current = semanticColumn.getLabel();
                if (label != null) {
                    return writeSemanticLabel(state, resolved, column, label);
                }
                if (current != null && !current.isBlank()) {
                    return writeSemanticLabel(state, resolved, column, "");
                }
            }
            // label 이 없거나 EXCLUDED·DEPRECATED 라 해소가 건너뛰는 semantic column 이면 지금 보이는 이름은 저장소에서 온다.
            storeKeys = ColumnRefResolver.storeKeys(semanticColumn);
        }
        // 확인할 운영자가 없으면 confirm 은 모델의 판단일 뿐이다 — Semantic Layer 쪽은 Branch 에 쓰여 남지만 저장소는 막는다.
        if (WorkflowType.BOT_TRIGGER.equals(state.getWorkflowType())) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET,
                    "No operator is present in this turn to agree to a Column Label store write, so '" + storeKeys.get(0)
                            + "' was not changed. Say in your result which label should be "
                            + (label == null ? "taken down" : "pinned as '" + label + "'")
                            + " so an operator can do it in a conversation or on the screen");
        }
        return writeStore(userId, storeKeys, label, inactive, state, toolName, args);
    }

    /**
     * Semantic Layer column 여럿의 label 을 working Branch 에 한 번에 쓴다. 항목마다 따로 검증하고 따로 알린다 — 안 되는
     * 항목은 이름과 까닭으로 알리고 되는 항목은 쓴다. 저장소 쓰기는 운영자 확인 카드라 이 경로에 없다.
     */
    private String writeSemanticLabels(ToolState state, List<EditColumnLabelArgs.LabelEntry> labels) {
        if (labels.isEmpty()) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "'labels' is empty — give {column, label} entries");
        }
        if (labels.size() > MAX_LABELS) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT,
                    labels.size() + " labels given; one call takes at most " + MAX_LABELS
                            + " — send the rest in the next call");
        }
        Long versionId = state.getVersionId();
        if (versionId == null) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, "versionId is not set");
        }
        if (!AuthContext.hasRole(QuviRole.SL_EDITOR)) {
            return ToolResponse.error(ToolResponse.NOT_AUTHORIZED, "Semantic Layer column labels are Semantic Layer "
                    + "definitions: writing them takes a Semantic Layer role (Editor or above), as on the Semantic "
                    + "Layer screen — nothing was changed. Say in your answer which names should change so a "
                    + "Semantic Layer Editor can do it");
        }

        List<LabelPlan> plans = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        for (EditColumnLabelArgs.LabelEntry entry : labels) {
            plans.add(plan(entry, versionId, seen));
        }
        if (plans.stream().anyMatch(LabelPlan::writes)) {
            String required = state.branchRequired();
            if (required != null) {
                return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, required);
            }
            state.beforeBranchWrite();
            if (!Objects.equals(versionId, state.getVersionId())) {
                // fork 가 새 Branch 로 옮겼다 — 쓸 항목의 column 은 main 의 것이라 그 Branch 의 같은 열을 다시 찾는다.
                Set<Long> forkedSeen = new HashSet<>();
                plans.replaceAll(p -> p.writes() ? plan(p.entry(), state.getVersionId(), forkedSeen) : p);
            }
        }

        List<EditColumnLabelListData.Item> items = new ArrayList<>();
        int changed = 0;
        int unchanged = 0;
        for (LabelPlan plan : plans) {
            if (!plan.writes()) {
                items.add(plan.item());
                unchanged += EditColumnLabelListData.ALREADY_SET.equals(plan.item().outcome()) ? 1 : 0;
                continue;
            }
            String before = Strings.blankToNull(plan.resolved().column().getLabel());
            try {
                writeLabel(plan.resolved().column(), plan.newLabel());
                items.add(new EditColumnLabelListData.Item(plan.resolved().displayName(),
                        EditColumnLabelListData.CHANGED, before, plan.newLabel(), null));
                changed++;
            } catch (RuntimeException e) {
                items.add(new EditColumnLabelListData.Item(plan.resolved().displayName(),
                        EditColumnLabelListData.REFUSED, null, null, "Not written: " + e.getMessage()));
            }
        }
        int notWritten = items.size() - changed - unchanged;
        String message = changed == 0
                ? "No change applied — nothing was written. Do NOT re-submit the same call; each item's reason is in items"
                : changed + " Semantic Layer label(s) updated on the working Branch — answers from the deployed main "
                        + "Version keep the old names until the Branch is merged"
                        + (notWritten == 0 ? "" : "; " + notWritten + " item(s) were not written, see items");
        return ToolResponse.success(new EditColumnLabelListData(message, TARGET_SEMANTIC_LAYER, changed, unchanged,
                notWritten, items));
    }

    private record LabelPlan(EditColumnLabelArgs.LabelEntry entry, ColumnRefResolver.Resolved resolved,
                             String newLabel, EditColumnLabelListData.Item item) {
        boolean writes() {
            return item == null;
        }
    }

    // item 이 있으면 쓰지 않는 항목이고 알릴 말이 거기 있다. 없으면 쓸 항목이다.
    private LabelPlan plan(EditColumnLabelArgs.LabelEntry entry, Long versionId, Set<Long> seen) {
        String column = entry == null || entry.column() == null ? "" : entry.column().trim();
        String label = entry == null || entry.label() == null ? "" : entry.label().trim();
        if (column.isEmpty() || label.isEmpty()) {
            return skipped(entry, column, EditColumnLabelListData.REFUSED, null,
                    "Each entry needs both 'column' and a non-empty 'label'; take a name down with a single call "
                            + "(column with remove=true)");
        }
        ColumnRefResolver.Resolved resolved = ColumnRefResolver.resolve(tableRepository, columnRepository, versionId, column);
        if (resolved.ambiguous()) {
            return skipped(entry, column, EditColumnLabelListData.AMBIGUOUS, null,
                    ToolResponse.errorReason(resolved.error()));
        }
        if (resolved.notFound()) {
            return skipped(entry, column, EditColumnLabelListData.NOT_FOUND, null,
                    "Not a Semantic Layer column. A result column outside the Semantic Layer is named through the "
                            + "Column Label store: one call with column and label, which raises a card for the operator");
        }
        if (!resolved.ok()) {
            return skipped(entry, column, EditColumnLabelListData.NOT_FOUND, null,
                    ToolResponse.errorReason(resolved.error()));
        }
        SemanticColumn semanticColumn = resolved.column();
        String display = resolved.displayName();
        if (semanticColumn.getVisibility().isInactive()) {
            return skipped(entry, display, EditColumnLabelListData.REFUSED, null,
                    "Its Semantic Layer column is " + semanticColumn.getVisibility() + ", so its Semantic Layer label "
                            + "is not shown; its name comes from the Column Label store: one call with column and label");
        }
        if (!seen.add(semanticColumn.getColumnId())) {
            return skipped(entry, display, EditColumnLabelListData.REFUSED, null,
                    "Listed more than once — only its first entry is applied");
        }
        String current = Strings.blankToNull(semanticColumn.getLabel());
        if (Objects.equals(current, label)) {
            return skipped(entry, display, EditColumnLabelListData.ALREADY_SET, current,
                    "Already has this label — nothing was written");
        }
        return new LabelPlan(entry, resolved, label, null);
    }

    private static LabelPlan skipped(EditColumnLabelArgs.LabelEntry entry, String column, String outcome,
                                     String before, String reason) {
        return new LabelPlan(entry, null, null, new EditColumnLabelListData.Item(column, outcome, before, null, reason));
    }

    private void writeLabel(SemanticColumn semanticColumn, String newLabel) {
        SlColumnDto dto = new SlColumnDto();
        dto.setName(semanticColumn.getName());
        dto.setVisibility(semanticColumn.getVisibility());
        dto.setType(semanticColumn.getType());
        dto.setColumn(semanticColumn.getColumn());
        dto.setLabel(newLabel);
        // semanticColumn.getDescription() 은 @Transient 라 이 경로에서 null 이다 — text store 의 현재 설명을 되쓴다.
        dto.setDescription(textStoreService.read(TextStoreEntityType.GRAPH_COLUMN,
                SlTextStoreKey.of(semanticColumn.getVersionId(), semanticColumn.getColumnId()), "description"));
        semanticLayerService.updateColumn(semanticColumn.getVersionId(), semanticColumn.getColumnId(), dto, false);
    }

    /** {@code newLabel} 이 빈 문자열이면 label 을 비운다 — 해소가 빈 label 을 건너뛰어 저장소로 내려간다. */
    private String writeSemanticLabel(ToolState state, ColumnRefResolver.Resolved resolved, String column,
                                      String newLabel) {
        String displayName = resolved.displayName();
        // 도구는 저장소 쓰기 때문에 큐레이터 누구에게나 실린다 — semantic column label 은 Semantic Layer 정의 쓰기라 여기서 잰다.
        // 빠뜨리면 main 에서는 열 수 없는 Branch 를 열라 하고, Branch 에서는 Version 쓰기 가드의 거절이 내부 오류로 돌아온다.
        if (!AuthContext.hasRole(QuviRole.SL_EDITOR)) {
            return ToolResponse.error(ToolResponse.NOT_AUTHORIZED, displayName + " is a Semantic Layer column, so its "
                    + "name is its Semantic Layer label, and changing that writes the Semantic Layer definition: it "
                    + "takes a Semantic Layer role (Editor or above), as on the Semantic Layer screen — nothing was "
                    + "changed. Say in your answer what its name should be so a Semantic Layer Editor can change "
                    + "it; the Column Label store does not change this column's name, because its Semantic Layer "
                    + "label is read first");
        }
        String current = resolved.column().getLabel();
        if (Objects.equals(Strings.blankToNull(current), Strings.blankToNull(newLabel))) {
            return ToolResponse.error(ToolResponse.NO_OP_EDIT,
                    "No change applied — " + displayName + " already has this Semantic Layer label (nothing was "
                            + "written). If it is already correct, do NOT re-submit the same edit.\n"
                            + "--- column ---\n" + displayName + "\n"
                            + "--- current label ---\n" + current);
        }
        // Branch 가 필요한 것은 이 자리뿐이다 — 저장소 쓰기는 main 위에서도 운영자 확인으로 돈다.
        String required = state.branchRequired();
        if (required != null) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, required);
        }
        Long before = state.getVersionId();
        state.beforeBranchWrite();
        SemanticColumn semanticColumn = resolved.column();
        if (!Objects.equals(before, state.getVersionId())) {
            // fork 가 새 Branch 로 옮겼다 — semantic column 은 main 의 것이라 그 Branch 의 같은 열을 다시 찾는다.
            ColumnRefResolver.Resolved forked =
                    ColumnRefResolver.resolve(tableRepository, columnRepository, state.getVersionId(), column);
            if (!forked.ok()) {
                return forked.error();
            }
            semanticColumn = forked.column();
        }
        writeLabel(semanticColumn, newLabel);
        return ToolResponse.success(new EditColumnLabelData(
                "Semantic Layer label updated on the working Branch — answers from the deployed main Version keep "
                        + "the old name until the Branch is merged",
                displayName, TARGET_SEMANTIC_LAYER,
                List.of(ChangeEntry.edited("label", Strings.blankToNull(current), Strings.blankToNull(newLabel))),
                null));
    }

    /**
     * {@code storeKeys} 는 캐시 lookup 이 읽는 순서다 — 비어 있지 않다. {@code inactive} 는 열이 되짚어지는 semantic column 이
     * 질의 표면에서 내려갔을 때 그 visibility, 아니면 null 이다.
     */
    private String writeStore(String userId, List<String> storeKeys, String label, ColumnVisibility inactive,
                              ToolState state, String toolName, EditColumnLabelArgs args) {
        Map<String, List<ColumnLabelRow>> byKey = new HashMap<>();
        for (ColumnLabelDto dto : columnLabelManagementService.labelsOf(userId, storeKeys)) {
            byKey.computeIfAbsent(SemanticService.normalizeColumnKey(dto.getColumnName()), k -> new ArrayList<>())
                    .add(ColumnLabelRow.of(dto));
        }
        // 지금 보이는 이름의 키에 쓴다 — 앞 키에 ACTIVE 가 없으면 lookup 이 다음 키의 것을 보인다. 다른 키의 행을 내리면
        // 성공을 알려도 보이는 이름은 그대로다.
        String column = storeKeys.stream().filter(k -> hasActive(byKey, k)).findFirst().orElse(storeKeys.get(0));
        List<ColumnLabelRow> rows = byKey.getOrDefault(SemanticService.normalizeColumnKey(column), List.of());
        List<ColumnLabelRow> active = rows.stream()
                .filter(r -> PromptStatus.ACTIVE.name().equals(r.status())).toList();
        if (label == null && active.isEmpty()) {
            return ToolResponse.error(ToolResponse.NO_OP_EDIT,
                    "No ACTIVE Column Label for '" + column + "' — check the name with ListColumnLabels");
        }
        String displayType;
        try {
            displayType = label == null ? null : ColumnDisplayType.parse(args.displayType());
        } catch (IllegalArgumentException e) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, e.getMessage());
        }
        if (label != null && rows.isEmpty() && displayType == null) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT,
                    "'" + column + "' has no Column Label store row yet and "
                            + (inactive != null
                                    ? "its Semantic Layer column is " + inactive + ", so its label is not shown. "
                                    : "it is not a Semantic Layer column. ")
                            + "Its first label needs 'displayType' too, one of " + ColumnDisplayType.ALL
                            + ": check that the name is the result column's header, then call again with the type its "
                            + "values are, asking the operator if you cannot tell");
        }
        if (!state.confirms(args.confirm())) {
            // 운영자가 앞서 세운 행이 있으면 지정은 그 행의 문구를 고쳐 쓴다 — 카드는 그 행을 밀리는 행이 아니라 바뀌는 행으로 보인다.
            ColumnLabelRow reworded = label == null ? null
                    : columnLabelManagementService.pinTarget(userId, column).map(ColumnLabelRow::of).orElse(null);
            // 카드는 보인 행의 id 를 싣는다 — 누르기 전 ACTIVE 가 되거나 고쳐 쓰일 자리에 선 행은 운영자가 보지 않았다.
            List<Long> shownIds = label == null ? active.stream().map(ColumnLabelRow::id).toList()
                    : reworded == null ? List.of() : List.of(reworded.id());
            // 고쳐 쓰는 행은 제 Display Type 을 그대로 둔다 — 카드에도 싣지 않는다.
            String newRowType = reworded == null ? displayType : null;
            EditColumnLabelArgs shown = new EditColumnLabelArgs(args.column(), args.label(), args.remove(), null, null,
                    null, shownIds, null, newRowType);
            return ToolResponse.success(
                    ConfirmRequiredData.forColumnLabel(column, label, active, reworded, newRowType, state, toolName,
                            shown));
        }
        // 카드가 shownIds 를 싣기 전에 세운 것이면 null 이다 — 그때는 누를 때의 행에 쓴다.
        List<Long> shownIds = args.shownIds();
        if (label == null) {
            List<ColumnLabelRow> rejected = (shownIds == null
                    ? columnLabelManagementService.rejectActive(userId, column)
                    : columnLabelManagementService.rejectShown(userId, column, shownIds))
                    .stream().map(ColumnLabelRow::of).toList();
            return ToolResponse.success(new EditColumnLabelData(
                    rejected.size() + " label(s) rejected — applied to the whole Universe now"
                            + (shownIds == null ? "" : leftOut(shownIds, active, rejected)),
                    column, TARGET_STORE, null, rejected));
        }
        ColumnLabelRow pinned;
        if (shownIds == null) {
            pinned = ColumnLabelRow.of(columnLabelManagementService.pinLabel(userId, column, label));
        } else {
            Long shownTarget = shownIds.isEmpty() ? null : shownIds.get(0);
            pinned = columnLabelManagementService.pinAsShown(userId, column, label, displayType, shownTarget)
                    .map(ColumnLabelRow::of).orElse(null);
            if (pinned == null) {
                String now = columnLabelManagementService.pinTarget(userId, column)
                        .map(d -> "row " + d.getId() + " ('" + d.getLabel() + "')").orElse("no row");
                return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET,
                        "Nothing was written — the operator-set label this pin rewords for '" + column
                                + "' changed after the card was shown: the card showed "
                                + (shownTarget == null ? "no row (a new label would be added)" : "row " + shownTarget)
                                + ", and it is now " + now + ". Call EditColumnLabel again with the same column and"
                                + " label to raise a card that shows what changes now");
            }
        }
        return ToolResponse.success(new EditColumnLabelData(
                "Label pinned — applied to the whole Universe now", column, TARGET_STORE, null, List.of(pinned)));
    }

    // 카드가 보인 행과 누를 때의 ACTIVE 가 다르면 그 행을 댄다 — 남긴 ACTIVE 가 있으면 열은 여전히 그 이름으로 보인다.
    private static String leftOut(List<Long> shownIds, List<ColumnLabelRow> active, List<ColumnLabelRow> rejected) {
        Set<Long> taken = new LinkedHashSet<>();
        rejected.forEach(r -> taken.add(r.id()));
        List<String> newer = active.stream().filter(r -> !shownIds.contains(r.id()))
                .map(r -> r.id() + " ('" + r.label() + "')").toList();
        List<Long> gone = shownIds.stream().filter(id -> !taken.contains(id)).toList();
        return (newer.isEmpty() ? "" : "; rows " + newer + " turned ACTIVE after the card was shown and were left as"
                        + " they are, so the column can still show one of them — call EditColumnLabel again to raise a"
                        + " card that shows them")
                + (gone.isEmpty() ? "" : "; rows " + gone + " were no longer ACTIVE and were left as they are");
    }

    // 저장소 행을 id 로 고르는 일괄 연산 — 화면의 일괄 버튼과 같은 core 를 누른 사람으로 지난다. 언제나 카드다.
    private String bulk(ToolState state, String userId, String toolName, EditColumnLabelArgs args) {
        if (args.ids() == null || args.ids().isEmpty()) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT,
                    "'ids' is required with 'action' — the id of each row from ListColumnLabels");
        }
        if (args.action() == null || args.action().isBlank()) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT,
                    "'action' is required with 'ids': one of " + Arrays.toString(BulkAction.values()));
        }
        BulkAction action;
        try {
            action = BulkAction.valueOf(args.action().trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT,
                    "Unknown action '" + args.action() + "': one of " + Arrays.toString(BulkAction.values()));
        }
        List<Long> ids = args.ids().stream().filter(Objects::nonNull).distinct().toList();
        if (ids.size() > MAX_BULK_IDS) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT,
                    ids.size() + " ids given; one call takes at most " + MAX_BULK_IDS);
        }
        if (WorkflowType.BOT_TRIGGER.equals(state.getWorkflowType())) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET,
                    "No operator is present in this turn to agree to a Column Label store write, so no row was "
                            + "changed. Say in your result which rows (ids " + ids + ") should be "
                            + verb(action) + " so an operator can do it in a conversation or on the screen");
        }
        if (state.confirms(args.confirm())) {
            List<ColumnLabelRow> changed = columnLabelManagementService.bulk(userId, action, ids).stream()
                    .map(ColumnLabelRow::of).toList();
            Set<Long> taken = new HashSet<>();
            changed.forEach(r -> taken.add(r.id()));
            List<Long> rest = ids.stream().filter(id -> !taken.contains(id)).toList();
            Map<Long, ColumnLabelDto> now = ownById(userId, rest);
            return ToolResponse.success(new EditColumnLabelData(
                    changed.size() + " label(s) " + verb(action) + " — applied to the whole Universe now."
                            + leftNote(action, rest.stream().map(id -> leftOut(id, now.get(id))).toList()),
                    null, TARGET_STORE, null, changed));
        }

        Map<Long, ColumnLabelDto> own = ownById(userId, ids);
        List<Long> eligible = new ArrayList<>();
        List<ConfirmRequiredData.LeftOut> leftOut = new ArrayList<>();
        List<ConfirmRequiredData.Change> changes = new ArrayList<>();
        Set<String> columns = new LinkedHashSet<>();
        for (Long id : ids) {
            ColumnLabelDto row = own.get(id);
            if (row == null || !action.from().contains(PromptStatus.valueOf(row.getStatus()))) {
                leftOut.add(leftOut(id, row));
            } else {
                eligible.add(id);
                columns.add(row.getColumnName());
                changes.add(ConfirmRequiredData.Change.named(Said.data(rowName(row)),
                        CardValue.code("labelStatus", row.getStatus()), CardValue.code("labelStatus", action.to())));
            }
        }
        String left = leftNote(action, leftOut);
        if (eligible.isEmpty()) {
            return ToolResponse.error(ToolResponse.NO_OP_EDIT, "No row to change — nothing was written." + left
                    + " Read the rows with ListColumnLabels and pass their id values");
        }
        // 카드는 바뀔 행의 id 만 싣는다 — 누르기 전 다른 id 의 상태가 바뀌어도 카드에 보이지 않은 행은 쓰지 않는다.
        EditColumnLabelArgs shown = new EditColumnLabelArgs(null, null, null, eligible, action.name(), null, null, null,
                null);
        return ToolResponse.success(ConfirmRequiredData.forColumnLabelBulk(new ArrayList<>(columns), changes,
                leftOut, speech(action, eligible.size()).forAgent(Strings.stripToNull(left)), state, toolName,
                shown));
    }

    private Map<Long, ColumnLabelDto> ownById(String userId, List<Long> ids) {
        Map<Long, ColumnLabelDto> own = new HashMap<>();
        columnLabelManagementService.labelsById(userId, ids).forEach(d -> own.put(d.getId(), d));
        return own;
    }

    private static String rowName(ColumnLabelDto row) {
        return row.getColumnName() + " · " + row.getLabel();
    }

    private static ConfirmRequiredData.LeftOut leftOut(Long id, ColumnLabelDto row) {
        return row == null ? new ConfirmRequiredData.LeftOut(id, null, null)
                : new ConfirmRequiredData.LeftOut(id, rowName(row), row.getStatus());
    }

    private static String leftNote(BulkAction action, List<ConfirmRequiredData.LeftOut> leftOut) {
        List<Long> unknown = leftOut.stream().filter(l -> l.status() == null)
                .map(ConfirmRequiredData.LeftOut::id).toList();
        List<String> wrongState = leftOut.stream().filter(l -> l.status() != null)
                .map(l -> l.id() + " (" + l.status() + ") '" + l.target() + "'").toList();
        return (unknown.isEmpty() ? "" : " Ids " + unknown + " are not Column Label rows of this Universe.")
                + (wrongState.isEmpty() ? "" : " Rows " + wrongState + " are left out: " + action + " takes only "
                        + action.from() + " rows.");
    }

    private static String verb(BulkAction action) {
        return switch (action) {
            case APPROVE -> "approved";
            case REJECT -> "rejected";
            case DEACTIVATE -> "deactivated";
        };
    }

    private static CardSpeech speech(BulkAction action, int n) {
        Said effect = switch (action) {
            case APPROVE -> Said.of("effect.columnLabels.approve");
            case REJECT -> Said.of("effect.columnLabels.reject");
            case DEACTIVATE -> Said.of("effect.columnLabels.deactivate");
        };
        Said lead = switch (action) {
            case APPROVE -> Said.of("lead.columnLabels.approve", "n", n);
            case REJECT -> Said.of("lead.columnLabels.reject", "n", n);
            case DEACTIVATE -> Said.of("lead.columnLabels.deactivate", "n", n);
        };
        return CardSpeech.of(lead, Said.all(Said.of("effect.columnLabels.scope"), effect));
    }

    private static boolean hasActive(Map<String, List<ColumnLabelRow>> byKey, String key) {
        return byKey.getOrDefault(SemanticService.normalizeColumnKey(key), List.of()).stream()
                .anyMatch(r -> PromptStatus.ACTIVE.name().equals(r.status()));
    }
}
