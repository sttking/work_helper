package com.daquv.quvi.agent.tool;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

import com.daquv.quvi.service.tool.AbstractToolHandler;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.SetColumnVisibilityArgs;
import com.daquv.quvi.agent.tool.dto.CardSpeech;
import com.daquv.quvi.agent.tool.dto.CardValue;
import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData;
import com.daquv.quvi.agent.tool.dto.SetColumnVisibilityData;
import com.daquv.quvi.dto.sl.CascadeDeletePreviewDto;
import com.daquv.quvi.dto.sl.SlBulkColumnStatusResultDto;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.sl.SemanticIdentityHelper;
import com.daquv.quvi.service.sl.SemanticLayerService;

/**
 * 한 table 의 column 여럿을 질의 표면에 올리거나 내린다(INCLUDED⇄EXCLUDED).
 *
 * <p>table 하나로 묶는 이유: 일괄 전환의 정본 경로가 semantic table 단위 all-or-nothing 이라 그 경계를 그대로
 * 도구 계약으로 쓴다. 여러 table 을 받으면 앞 table 만 반영된 채 뒤에서 실패하는 절반 상태가 생긴다.
 */
public class SetColumnVisibilityHandler extends AbstractToolHandler<ToolState, SetColumnVisibilityArgs> {

    private final SemanticLayerService semanticLayerService;
    private final SemanticTableRepository tableRepository;
    private final SemanticColumnRepository columnRepository;

    public SetColumnVisibilityHandler(SemanticLayerService semanticLayerService,
                                  SemanticTableRepository tableRepository,
                                  SemanticColumnRepository columnRepository) {
        super(SetColumnVisibilityArgs.class);
        this.semanticLayerService = semanticLayerService;
        this.tableRepository = tableRepository;
        this.columnRepository = columnRepository;
    }

    @Override
    public boolean canHandle(String toolName) {
        return ToolName.SET_COLUMN_VISIBILITY.matches(toolName);
    }

    @Override
    public Optional<String> auditTarget(ToolState state, String toolName, Map<String, Object> arguments) {
        return SemanticItemAuditTarget.table(tableRepository, state.getVersionId(), arguments);
    }

    @Override
    protected String handle(ToolState state, String toolName, SetColumnVisibilityArgs args) {
        Long versionId = state.getVersionId();
        if (versionId == null) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, "versionId is not set");
        }
        if (args.tableName() == null || args.tableName().isBlank()) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "'tableName' is required");
        }
        if (args.columnNames() == null || args.columnNames().isEmpty()) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "'columnNames' is required");
        }
        ColumnVisibility target = parseTargetType(args.visibility());
        if (target == null) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT,
                    "'visibility' must be INCLUDED or EXCLUDED, got: " + args.visibility());
        }
        boolean invert = Boolean.TRUE.equals(args.invert());

        Optional<SemanticTable> tableOpt = SemanticIdentityHelper.resolveTable(
                tableRepository, versionId, args.tableName().trim());
        if (tableOpt.isEmpty()) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "Table not found: " + args.tableName());
        }
        SemanticTable table = tableOpt.get();
        // 응답은 semantic table 이름으로 말한다 — 입력이 physical 이름이었어도 다음 호출이 같은 이름을 쓰게.
        String displayTable = table.getName();

        List<SemanticColumn> all = columnRepository
                .findByVersionIdAndTableIdOrderByNameAsc(versionId, table.getTableId());

        // 이름 → semantic column. 이름을 못 찾으면 통째로 거절 — 일부만 처리하면 응답 뒤에 처리되지 않은
        // 선택이 남고 그 상태는 성공으로 보인다.
        Set<Long> named = new LinkedHashSet<>();
        List<String> notFound = new ArrayList<>();
        for (String raw : args.columnNames()) {
            String ref = stripTablePrefix(raw, table.getTableName(), table.getName());
            Optional<SemanticColumn> hit = ref == null ? Optional.empty()
                    : SemanticIdentityHelper.resolveColumn(columnRepository, versionId, table.getTableId(), ref);
            if (hit.isEmpty()) {
                notFound.add(raw);
            } else {
                named.add(hit.get().getColumnId());
            }
        }
        if (!notFound.isEmpty()) {
            // column 은 semantic 이름으로도 physical 이름으로도 찾는다 — 둘 다 빗나갔다는 것을 physical table 과 함께 알린다.
            String physical = table.getTableName() == null || table.getTableName().equalsIgnoreCase(displayTable)
                    ? "" : " (physical table " + table.getTableName() + ")";
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT,
                    "Column not found in " + displayTable + physical + " by semantic or physical column name: "
                            + notFound);
        }

        List<SemanticColumn> targets = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        if (invert) {
            for (SemanticColumn e : all) {
                if (named.contains(e.getColumnId())) continue;
                if (e.getVisibility() == ColumnVisibility.INCLUDED || e.getVisibility() == ColumnVisibility.EXCLUDED) {
                    targets.add(e);
                } else {
                    skipped.add(e.getName() + "(" + e.getVisibility() + ")");
                }
            }
            if (targets.isEmpty()) {
                return ToolResponse.error(ToolResponse.NO_OP_EDIT,
                        "No other INCLUDED/EXCLUDED columns in " + displayTable + " besides the listed ones");
            }
        } else {
            for (SemanticColumn e : all) {
                if (named.contains(e.getColumnId())) targets.add(e);
            }
        }

        List<String> targetNames = new ArrayList<>(new TreeSet<>(
                targets.stream().map(SemanticColumn::getName).toList()));

        // 이미 목표 상태인 전환은 쓰지 않고 거절하며 지금 상태를 echo 한다 — success 로 돌리면 "진전 없음" 신호가
        // 없어 LLM 은 같은 호출을 되풀이한다(case-17).
        if (targets.stream().allMatch(e -> e.getVisibility() == target)) {
            return ToolResponse.error(ToolResponse.NO_OP_EDIT,
                    "No change applied — every targeted column of " + displayTable + " is already "
                            + target.name() + " (nothing was written): " + targetNames
                            + ". Do NOT re-submit the same call.");
        }

        // 대상의 종류 검증은 정본 경로가 한다(INCLUDED/EXCLUDED 밖이면 한 건도 바꾸지 않고 거절).
        // 내려가는 컬럼을 참조하는 파생 정의가 있거나 그 컬럼을 인용한 설명이 있으면 preview 가 돌아온다 — 사람이
        // 카드를 누르기 전에는 실행하지 않는다. 삭제를 agent 혼자 결정하게 두지 않기 위해서다(화면의 모달과 같은 자리).
        boolean confirmed = state.confirms(args.confirm());
        Object outcome = semanticLayerService.setColumnStatuses(
                versionId, table.getTableId(),
                targets.stream().map(SemanticColumn::getColumnId).toList(), target, confirmed, true);
        if (outcome instanceof CascadeDeletePreviewDto preview) {
            CardSpeech speech = CardSpeech.of(Said.of("lead.excludeColumns", "table", displayTable),
                    ColumnDeleteHandler.takesAlong(preview) ? Said.of("effect.excludeColumns") : null);
            List<ConfirmRequiredData.Change> changes = targets.stream()
                    .sorted(Comparator.comparing(SemanticColumn::getName)).map(e -> {
                        ConfirmRequiredData.Change row = ConfirmRequiredData.Change.named(
                                Said.data(displayTable + "." + e.getName()),
                                CardValue.code("visibility", e.getVisibility()), CardValue.code("visibility", target));
                        return e.getVisibility() == target ? row.unchanged() : row;
                    }).toList();
            return ToolResponse.success(ConfirmRequiredData.forHide(
                    targetNames.stream().map(n -> displayTable + "." + n).toList(), changes, preview, speech, state,
                    toolName, args));
        }
        SlBulkColumnStatusResultDto result = (SlBulkColumnStatusResultDto) outcome;

        String message = result.getChanged() == 0
                ? "No changes — all targets were already " + target.name()
                : result.getChanged() + " column(s) set to " + target.name();
        return ToolResponse.success(new SetColumnVisibilityData(
                message, displayTable, target.name(),
                result.getChanged(), result.getUnchanged(), targetNames, skipped));
    }


    /** "Table.column" 으로 와도 받는다 — GetTableSchema 출력을 그대로 복사한 호출이 흔하다. 다른 table 접두면 null. */
    private static String stripTablePrefix(String raw, String physicalTableName, String modelName) {
        if (raw == null || raw.isBlank()) return null;
        String v = raw.trim();
        int dot = v.indexOf('.');
        if (dot <= 0 || dot == v.length() - 1) return v;
        String prefix = v.substring(0, dot);
        if (prefix.equalsIgnoreCase(physicalTableName) || prefix.equalsIgnoreCase(modelName)) {
            return v.substring(dot + 1);
        }
        return null;
    }

    /** INCLUDED / EXCLUDED 만 수락. 그 외(DEPRECATED·오타·null)는 null. */
    private static ColumnVisibility parseTargetType(String raw) {
        if (raw == null) return null;
        String v = raw.trim().toUpperCase(Locale.ROOT);
        if (ColumnVisibility.INCLUDED.name().equals(v)) return ColumnVisibility.INCLUDED;
        if (ColumnVisibility.EXCLUDED.name().equals(v)) return ColumnVisibility.EXCLUDED;
        return null;
    }
}
