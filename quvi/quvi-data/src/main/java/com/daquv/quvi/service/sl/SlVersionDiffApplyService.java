package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticExpression;
import com.daquv.quvi.entity.SemanticJoin;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.entity.SemanticAccessRule;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticJoinRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.repository.SemanticAccessRuleRepository;
import com.daquv.quvi.dto.sl.DiffCategory;
import com.daquv.quvi.dto.sl.DiffStatus;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.prompt.PromptManagementService;
import com.daquv.quvi.service.agentcustomcontext.AgentCustomContextService;
import com.daquv.quvi.service.agentcustomcontext.SemanticContexts;
import com.daquv.quvi.service.tooltuning.ToolTuningService;
import com.daquv.quvi.service.responseformat.ResponseFormatManagementService;
import com.daquv.quvi.service.decision.DecisionExampleVersionService;
import com.daquv.quvi.service.decoding.DecodingRuleVersionService;
import com.daquv.quvi.service.document.DocumentVersionService;
import com.daquv.quvi.service.sl.codemapping.CodeMappingVersionService;
import com.daquv.quvi.service.sl.spec.EntityDiffApplier;
import com.daquv.quvi.service.sl.spec.FieldSpec;
import com.daquv.quvi.service.eval.EvalCaseVersionService;
import com.daquv.quvi.service.tool.ToolManagementService;

import com.daquv.quvi.dto.sl.SlDiffResult;
import com.daquv.quvi.dto.sl.SlDiffResult.DiffEntry;
import com.daquv.quvi.dto.sl.SlDiffResult.FieldChange;

import jakarta.annotation.PostConstruct;
import com.daquv.quvi.service.agent.WiringVersioning;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

@Slf4j
@Service
@RequiredArgsConstructor
public class SlVersionDiffApplyService {

    private final SemanticTableRepository tableRepository;
    private final SemanticColumnRepository columnRepository;
    private final SemanticExpressionRepository expressionRepository;
    private final SemanticJoinRepository joinRepository;
    private final SemanticAccessRuleRepository accessRuleRepository;
    private final PromptManagementService promptManagementService;
    private final ToolManagementService toolManagementService;
    private final ResponseFormatManagementService responseFormatManagementService;
    private final ColumnDescriptionHelper columnDescriptionHelper;
    private final TableSourceCommentHelper tableSourceCommentHelper;
    private final AgentCustomContextService agentCustomContextService;
    private final WiringVersioning wiringVersioning;
    private final CodeMappingVersionService codeMappingVersionService;
    private final DocumentVersionService documentVersionService;
    private final DecodingRuleVersionService decodingRuleVersionService;
    private final DecisionExampleVersionService decisionExampleVersionService;
    private final VersionSettingService versionSettingService;
    private final ToolTuningService toolTuningService;
    private final EvalCaseVersionService evalCaseVersionService;
    private final SlCascadeService cascadeService;
    private final SemanticTablePhysicalTables physicalTables;
    private final SemanticNamespace semanticNamespace;
    private final SemanticContexts semanticContexts;
    private final LayerVersionRepository layerVersionRepository;
    private final UniverseService universeService;

    /**
     * Registry: DiffCategory → 해당 카테고리 적용 로직.
     * {@code @PostConstruct} 에서 빌드되며 새 DiffCategory 가 enum 에 추가되었는데 등록을 빠뜨리면
     * ApplierRegistryCompletenessTest 가 실패해 CI 에서 탐지된다.
     */
    private final Map<DiffCategory, EntityDiffApplier> applierRegistry = new EnumMap<>(DiffCategory.class);

    @PostConstruct
    void initApplierRegistry() {
        applierRegistry.put(DiffCategory.TABLE, (e, t, s) -> applyTableDiff(e, t));
        applierRegistry.put(DiffCategory.COLUMN, (e, t, s) -> applyColumnDiff(e, t));
        applierRegistry.put(DiffCategory.EXPRESSION, (e, t, s) -> applyExpressionDiff(e, t));
        applierRegistry.put(DiffCategory.JOIN, (e, t, s) -> applyJoinDiff(e, t));
        // RLS 는 applier 가 sourceVersionId 를 필요로 한다 (applyAccessRuleDiff 참조).
        applierRegistry.put(DiffCategory.ACCESS_RULE, (e, t, s) -> applyAccessRuleDiff(e, t, s));
        // Prompt/Tool/RF: ACTIVE는 main(NULL)에 직접 upsert, DEACTIVE는 targetVersionId로 태깅
        applierRegistry.put(DiffCategory.PROMPT, (e, t, s) -> promptManagementService.applyDiff(e, t));
        applierRegistry.put(DiffCategory.TOOL, (e, t, s) -> toolManagementService.applyDiff(e, t));
        applierRegistry.put(DiffCategory.RESPONSE_FORMAT, (e, t, s) -> responseFormatManagementService.applyDiff(e, t));
        applierRegistry.put(DiffCategory.CUSTOM_CONTEXT, (e, t, s) -> agentCustomContextService.applyDiff(e, t));
        // 배선도 값을 source version 의 같은 항목에서 읽는다 — diff 의 값은 JSON 이 펼쳐진 표시용이다.
        applierRegistry.put(DiffCategory.AGENT, wiringVersioning::applyDiff);
        // Code Mapping 은 값을 source version 의 행에서 읽는다 — 수기 값 묶음을 diff 의 줄에서 되살리지 않는다.
        applierRegistry.put(DiffCategory.CODE_MAPPING, codeMappingVersionService::applyDiff);
        applierRegistry.put(DiffCategory.DOCUMENT_QUERY, documentVersionService::applyQueryDiff);
        applierRegistry.put(DiffCategory.DOCUMENT_ENTRY, documentVersionService::applyEntryDiff);
        applierRegistry.put(DiffCategory.DECODING_RULE, decodingRuleVersionService::applyDiff);
        // Training Example 도 값을 source version 의 같은 identity 에서 읽는다 — 본문은 옮기지 않고 id 를 옮긴다.
        applierRegistry.put(DiffCategory.DECISION_EXAMPLE, decisionExampleVersionService::applyDiff);
        // Eval Case 는 값을 항목이 아니라 source version 의 같은 case 에서 읽는다 — sourceVersionId 가 필요하다.
        applierRegistry.put(DiffCategory.EVAL_CASE, evalCaseVersionService::applyDiff);
        applierRegistry.put(DiffCategory.SETTING, versionSettingService::applyDiff);
        // main 에는 쓰지 않는다 — applier 가 main 커밋 대상이면 건너뛴다. Branch 대상(rebase·discard)만 쓴다.
        applierRegistry.put(DiffCategory.TOOL_TUNING, toolTuningService::applyDiff);
    }

    /** 외부(테스트 등) 에서 registry 완전성 검증용 — 불변 뷰 반환. */
    public Map<DiffCategory, EntityDiffApplier> applierRegistrySnapshot() {
        return Map.copyOf(applierRegistry);
    }

    public void applyDiff(SlDiffResult diff, Long targetVersionId, Long sourceVersionId) {
        SlDiffMemo.forget(targetVersionId);
        if (diff == null || diff.getEntries() == null || diff.getEntries().isEmpty()) return;

        SurfaceExit exit = surfaceExitOf(diff, targetVersionId);
        List<DiffEntry> movedTables = diff.getEntries().stream().filter(SlVersionDiffApplyService::movesAddress).toList();
        for (DiffEntry diffEntry : inApplyOrder(diff.getEntries())) {
            DiffEntry entry = atAddressAfterTableEntry(diffEntry, movedTables);
            EntityDiffApplier applier = applierRegistry.get(entry.getCategory());
            if (applier == null) {
                throw new IllegalStateException("No EntityDiffApplier registered for category=" + entry.getCategory()
                        + " — SlVersionDiffApplyService.initApplierRegistry() 에 등록 필요");
            }
            applier.apply(entry, targetVersionId, sourceVersionId);
        }
        renumberEvalCasesAfterDeletes(diff, targetVersionId);
        documentVersionService.settleMovedQueries(diff, targetVersionId, sourceVersionId);
        documentVersionService.rejectTakenNames(diff, targetVersionId);
        rejectSharedNames(diff, targetVersionId);
        rejectPhysicalTablesTaken(diff, targetVersionId);
        rejectTableNamesTaken(diff, targetVersionId);
        walkSurfaceExit(exit, targetVersionId);
        log.info("Diff applied to version {}: {} entries", targetVersionId, diff.getEntries().size());
    }

    // Eval Case 삭제마다 재배치하면 삭제 D 건이 version 의 행 N 개를 D 번 다시 쓴다 — 항목을 다 적용한 뒤 한 번만 당긴다.
    // 그 사이 ADDED 가 빈 칸 위의 max+1 을 받아도 재배치가 순서를 지키므로 결과는 같다.
    private void renumberEvalCasesAfterDeletes(SlDiffResult diff, Long targetVersionId) {
        boolean deletesEvalCase = diff.getEntries().stream()
                .anyMatch(e -> e.getCategory() == DiffCategory.EVAL_CASE && e.getStatus() == DiffStatus.DELETED);
        if (!deletesEvalCase) return;
        LayerVersion target = layerVersionRepository.findById(targetVersionId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
        evalCaseVersionService.renumberDense(target.getUniverseId(), targetVersionId);
    }

    // custom context 의 삭제를 먼저 적용한다. 대소문자만 바꾼 이름 바꾸기는 유일성 판정(대소문자 무시)을 지나 diff 에 옛 이름 삭제와
    // 새 이름 추가로 오르는데, 적용의 대상 조회는 DB 대조라 대소문자를 무시하는 collation 에서 추가가 먼저 돌면 옛 행을 제 것으로
    // 잡아 세우지 않고, 뒤의 삭제가 그 행을 지워 항목이 main 에서 사라진다. 다른 항목의 순서는 그대로 둔다 — semantic table 이
    // 자식보다 먼저 와야 한다(atAddressAfterTableEntry).
    // Document Query 의 추가는 맨 뒤다. 이름 A 의 문장이 B 가 되고 A 에 새 문장이 서는 diff 에서 B 의 추가가 먼저 돌면 A 의 행을
    // 옮겨 가, 뒤의 A 변경이 고칠 행을 못 찾아 새 문장이 빠진다.
    static List<DiffEntry> inApplyOrder(List<DiffEntry> entries) {
        List<DiffEntry> ordered = new ArrayList<>(entries.size());
        entries.stream().filter(SlVersionDiffApplyService::deletesCustomContext).forEach(ordered::add);
        entries.stream().filter(e -> !deletesCustomContext(e) && !addsDocumentQuery(e)).forEach(ordered::add);
        entries.stream().filter(SlVersionDiffApplyService::addsDocumentQuery).forEach(ordered::add);
        return ordered;
    }

    private static boolean deletesCustomContext(DiffEntry entry) {
        return entry.getCategory() == DiffCategory.CUSTOM_CONTEXT && entry.getStatus() == DiffStatus.DELETED;
    }

    private static boolean addsDocumentQuery(DiffEntry entry) {
        return entry.getCategory() == DiffCategory.DOCUMENT_QUERY && entry.getStatus() == DiffStatus.ADDED;
    }

    private static boolean movesAddress(DiffEntry entry) {
        return entry.getCategory() == DiffCategory.TABLE && entry.getStatus() == DiffStatus.MODIFIED
                && entry.getSourceId() != null
                && (findDiffChange(entry, SemanticTable.DB_NAME_FIELD.name()) != null
                || findDiffChange(entry, SemanticTable.SCHEMA_NAME_FIELD.name()) != null);
    }

    // semantic table entry 는 자식(semantic column·Access Rule)보다 먼저 적용돼 대상 version 의 semantic table 을 branch 쪽 database·schema 로
    // 옮기고, source version 의 semantic table 은 처음부터 그 자리에 있다. 자식 entry 는 옮기기 전 좌표를 들고 있어 그대로 찾으면
    // 둘 다 못 찾고 그 변경이 merge 에서 조용히 빠진다 — 옮긴 뒤의 좌표로 바꿔 넘긴다.
    private static DiffEntry atAddressAfterTableEntry(DiffEntry entry, List<DiffEntry> movedTables) {
        if (entry.getSourceId() == null) return entry;
        String tableName;
        if (entry.getCategory() == DiffCategory.COLUMN) {
            tableName = entry.getName().split("\\.", 2)[0];
        } else if (entry.getCategory() == DiffCategory.ACCESS_RULE) {
            tableName = entry.getName();
        } else {
            return entry;
        }
        for (DiffEntry moved : movedTables) {
            if (!moved.sameTableAs(entry) || !tableName.equalsIgnoreCase(moved.getName())) continue;
            FieldChange db = findDiffChange(moved, SemanticTable.DB_NAME_FIELD.name());
            FieldChange schema = findDiffChange(moved, SemanticTable.SCHEMA_NAME_FIELD.name());
            return entry.toBuilder()
                    .dbName(db == null ? entry.getDbName() : db.getNewValue())
                    .schemaName(schema == null ? entry.getSchemaName() : schema.getNewValue())
                    .build();
        }
        return entry;
    }

    /**
     * 이 diff 로 사라지거나 질의 표면에서 내려가는 대상(semantic table·semantic column 삭제, semantic column 의 INCLUDED →
     * EXCLUDED/DEPRECATED)과 그 dependent.
     *
     * @param expressionExprs dependent expression 의 산출 시점 본문 — 적용 중 같은 entity 가 고쳐지므로 값으로 떠 둔다
     */
    private record SurfaceExit(List<SlCascadeService.InactiveCascadeImpact> impacts,
                               Map<Long, String> expressionExprs,
                               Map<Long, String> joinExprs) {}

    // 적용 <b>전</b>에 산출한다: 내려간 컬럼은 manifest 에서 빠지고 삭제된 semantic table·semantic column 은 행이 없어,
    // 적용 뒤에는 그것을 가리키던 식을 분석으로 찾을 수 없다. 편집 경로도 전환 전에 산출한다.
    private SurfaceExit surfaceExitOf(SlDiffResult diff, Long targetVersionId) {
        List<SemanticTable> goneTables = new ArrayList<>();
        Map<Long, SemanticTable> tablesById = new LinkedHashMap<>();
        Map<Long, List<SemanticColumn>> loweredByTable = new LinkedHashMap<>();

        for (DiffEntry entry : diff.getEntries()) {
            DiffStatus status = entry.getStatus();
            switch (entry.getCategory()) {
                case TABLE -> {
                    if (status != DiffStatus.DELETED) continue;
                    tableOf(targetVersionId, entry, entry.getName()).ifPresent(goneTables::add);
                }
                case COLUMN -> {
                    if (status == DiffStatus.ADDED) continue;
                    String[] parts = entry.getName().split("\\.", 2);
                    if (parts.length < 2) continue;
                    Optional<SemanticTable> semanticTable = tableOf(targetVersionId, entry, parts[0]);
                    if (semanticTable.isEmpty()) continue;
                    columnRepository.findByVersionIdAndTableIdAndColumnIgnoreCase(
                                    targetVersionId, semanticTable.get().getTableId(), parts[1])
                            .filter(semanticColumn -> status == DiffStatus.DELETED || lowersVisibility(entry, semanticColumn))
                            .ifPresent(semanticColumn -> {
                                tablesById.putIfAbsent(semanticTable.get().getTableId(), semanticTable.get());
                                loweredByTable.computeIfAbsent(semanticTable.get().getTableId(), k -> new ArrayList<>())
                                        .add(semanticColumn);
                            });
                }
                default -> {}
            }
        }

        Map<SemanticTable, List<SemanticColumn>> columnsByTable = new LinkedHashMap<>();
        loweredByTable.forEach((tableId, semanticColumns) -> columnsByTable.put(tablesById.get(tableId), semanticColumns));
        List<SlCascadeService.InactiveCascadeImpact> impacts =
                cascadeService.computeImpacts(targetVersionId, goneTables, columnsByTable);

        Map<Long, String> expressionExprs = new HashMap<>();
        Map<Long, String> joinExprs = new HashMap<>();
        for (SlCascadeService.InactiveCascadeImpact impact : impacts) {
            impact.dependentExpressions().forEach(e -> expressionExprs.put(e.getExpressionId(), e.getExpr()));
            impact.dependentJoins().forEach(j -> joinExprs.put(j.getJoinId(), j.getExpr()));
        }
        return new SurfaceExit(impacts, expressionExprs, joinExprs);
    }

    private boolean lowersVisibility(DiffEntry entry, SemanticColumn semanticColumn) {
        if (semanticColumn.getVisibility() != ColumnVisibility.INCLUDED) return false;
        FieldChange change = findDiffChange(entry, SemanticColumn.VISIBILITY_FIELD);
        return change != null && change.getNewValue() != null
                && ColumnVisibility.valueOf(change.getNewValue()).isInactive();
    }

    // dependent 중 적용 뒤에도 산출 때 본문 그대로 남은 것만 걷는다. diff 가 함께 고친 식은 더 이상 그
    // 대상을 가리키지 않을 수 있고, diff 가 지운 식은 이미 없다.
    private void walkSurfaceExit(SurfaceExit exit, Long targetVersionId) {
        for (SlCascadeService.InactiveCascadeImpact impact : exit.impacts()) {
            List<SemanticExpression> standingExpressions = impact.dependentExpressions().stream()
                    .filter(e -> expressionRepository.findById(new SemanticExpression.PK(e.getExpressionId(), targetVersionId))
                            .filter(current -> Objects.equals(current.getExpr(), exit.expressionExprs().get(e.getExpressionId())))
                            .isPresent())
                    .toList();
            List<SemanticJoin> standingJoins = impact.dependentJoins().stream()
                    .filter(j -> joinRepository.findById(new SemanticJoin.PK(j.getJoinId(), targetVersionId))
                            .filter(current -> Objects.equals(current.getExpr(), exit.joinExprs().get(j.getJoinId())))
                            .isPresent())
                    .toList();
            cascadeService.executeInactiveCascade(new SlCascadeService.InactiveCascadeImpact(
                    targetVersionId, impact.targetColumns(), standingExpressions, standingJoins));
        }
    }

    private void applyTableDiff(DiffEntry entry, Long targetVersionId) {
        // entry.getName() 은 semantic table 의 tableName. 소스(와 겹칠 때 database·schema)는 따로 온다.
        String tableName = entry.getName();
        Long sourceId = entry.getSourceId();
        switch (entry.getStatus()) {
            case ADDED -> {
                if (tableOf(targetVersionId, entry, tableName).isEmpty()) {
                    SemanticTable semanticTable = SemanticTable.builder()
                            .versionId(targetVersionId)
                            .universeSourceId(requireSourceOfTargetUniverse(sourceId, tableName, targetVersionId))
                            .tableName(tableName)
                            .build();
                    applyScalarFields(semanticTable, entry, SemanticTable.VERSIONED_FIELDS);
                    SemanticTable saved = tableRepository.save(semanticTable);
                    applySourceComments(saved, entry);
                }
            }
            case MODIFIED -> tableOf(targetVersionId, entry, tableName)
                    .ifPresent(semanticTable -> {
                        applyScalarFields(semanticTable, entry, SemanticTable.VERSIONED_FIELDS);
                        SemanticTable saved = tableRepository.save(semanticTable);
                        applySourceComments(saved, entry);
                    });
            case DELETED -> tableOf(targetVersionId, entry, tableName)
                    .ifPresent(semanticTable -> {
                        columnDescriptionHelper.deleteByTable(semanticTable.getVersionId(), semanticTable.getTableId());
                        columnRepository.deleteByVersionIdAndTableId(semanticTable.getVersionId(), semanticTable.getTableId());
                        // RLS 는 semantic table 자식이고 enforced FK 가 없어(논리 참조) app 이 명시 정리한다
                        // — 안 지우면 semantic table 삭제 시 규칙이 고아로 남는다 (CLAUDE.md app-owned cascade).
                        accessRuleRepository.deleteByVersionIdAndTableId(semanticTable.getVersionId(), semanticTable.getTableId());
                        tableSourceCommentHelper.delete(semanticTable.getVersionId(), semanticTable.getTableId());
                        tableRepository.delete(semanticTable);
                    });
        }
    }

    // sourceComments 는 @Transient 라 applyScalarFields 가 메모리만 고친다 — text_store 쓰기는 여기서.
    // 엔티티의 값이 아니라 diff 의 change 를 본다: 같은 트랜잭션에서 diff 를 낸 version 이 대상이면 그 행에
    // 자기 값이 이미 붙어 있어 "null 이 아니면 변경"이 성립하지 않는다.
    private void applySourceComments(SemanticTable semanticTable, DiffEntry entry) {
        FieldChange change = findDiffChange(entry, SemanticTable.SOURCE_COMMENTS_FIELD);
        if (change == null) return;
        if (change.getNewValue() != null) {
            tableSourceCommentHelper.writeRaw(semanticTable.getVersionId(), semanticTable.getTableId(), change.getNewValue());
        } else {
            tableSourceCommentHelper.delete(semanticTable.getVersionId(), semanticTable.getTableId());
        }
    }

    /**
     * 항목이 가리키는 테이블의 semantic table — 소스·database·schema·이름이 모두 맞는 것만. 이름만 맞는 다른 schema 의
     * semantic table 로 떨어지면 그 테이블의 semantic table 을 덮어쓰거나, ADDED 를 "이미 있다" 로 건너뛴다.
     */
    private Optional<SemanticTable> tableOf(Long versionId, DiffEntry entry, String tableName) {
        if (entry.getSourceId() == null) {
            return SemanticIdentityHelper.resolveTableByTableName(tableRepository, versionId, tableName);
        }
        return physicalTables.find(versionId, entry.getSourceId(), entry.getDbName(), entry.getSchemaName(), tableName);
    }

    /**
     * ADDED semantic table 의 소스 — diff 가 실어 온 값을 그대로 쓴다. 없으면 추측하지 않고 던진다:
     * 아무 소스나 고르면 다른 소스를 가리키는 행이 만들어지고, 그 사실은 질의가 빈 결과를 낼 때에야
     * 드러난다.
     */
    // 모든 쓰기는 좌표를 version 에서 유도한다(SL-I7) — diff 가 싣고 온 binding 이 대상 version 의 Universe 것이 아니면, 그 Universe
    // 가 묶지 않은 소스를 가리키는 Semantic Table 이 선다(SL-I6 은 그런 것이 생길 수 없다고 한다). DB 는 이것을 막지 않는다.
    private Long requireSourceOfTargetUniverse(Long sourceId, String tableName, Long targetVersionId) {
        Long binding = requireSource(sourceId, tableName);
        Long universeId = layerVersionRepository.findById(targetVersionId).map(LayerVersion::getUniverseId).orElse(null);
        if (universeId == null || !universeId.equals(universeService.universeIdOfBinding(binding))) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "diff 항목의 소스가 이 Universe 의 DB Source 가 아니라 Semantic Table 을 만들 수 없습니다: " + tableName);
        }
        return binding;
    }

    private static Long requireSource(Long sourceId, String tableName) {
        if (sourceId == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "diff 항목에 소스가 없어 Semantic Table 을 만들 수 없습니다: " + tableName);
        }
        return sourceId;
    }

    private static BusinessException missingTable(DiffEntry entry, String tableName) {
        return new BusinessException(ExceptionMessage.INVALID_INPUT,
                "diff 항목이 가리키는 Semantic Table 을 찾지 못해 " + entry.getCategory().getValue() + " 변경을 적용할 수 없습니다: "
                        + tableName);
    }

    private void applyColumnDiff(DiffEntry entry, Long targetVersionId) {
        // entry.getName() 형식: "<tableName>.<column>". 부모 semantic table 의 소스는 entry.sourceId.
        String[] parts = entry.getName().split("\\.", 2);
        if (parts.length < 2) return;
        String tableName = parts[0];
        String column = parts[1];

        Optional<SemanticTable> tableOpt = tableOf(targetVersionId, entry, tableName);
        if (tableOpt.isEmpty()) {
            // 지워진 semantic table 의 semantic column 삭제만 정상으로 비는 경우다 — 그 밖에는 변경이 빠지는 것이라 알린다.
            if (entry.getStatus() == DiffStatus.DELETED) return;
            throw missingTable(entry, tableName);
        }
        Long tableId = tableOpt.get().getTableId();

        switch (entry.getStatus()) {
            case ADDED -> {
                if (columnRepository.findByVersionIdAndTableIdAndColumnIgnoreCase(
                        targetVersionId, tableId, column).isEmpty()) {
                    SemanticColumn semanticColumn = SemanticColumn.builder()
                            .versionId(targetVersionId)
                            .tableId(tableId)
                            .column(column)
                            .visibility(ColumnVisibility.INCLUDED)  // default, overwritten by FieldSpec if present
                            .build();
                    applyScalarFields(semanticColumn, entry, SemanticColumn.VERSIONED_FIELDS);
                    SemanticColumn saved = columnRepository.save(semanticColumn);
                    columnDescriptionHelper.write(saved.getVersionId(), saved.getColumnId(),
                            semanticColumn.getDescription());
                }
            }
            case MODIFIED -> columnRepository.findByVersionIdAndTableIdAndColumnIgnoreCase(
                            targetVersionId, tableId, column)
                    .ifPresent(semanticColumn -> {
                        applyScalarFields(semanticColumn, entry, SemanticColumn.VERSIONED_FIELDS);
                        columnRepository.save(semanticColumn);
                        // description 은 @Transient — FieldSpec 으로 in-memory 만 갱신됨. text_store 쓰기는 여기서.
                        // JPA-loaded semantic column 은 description 이 null 이므로 applyScalarFields 가 세팅했으면 변경이 있다는 뜻.
                        String description = semanticColumn.getDescription();
                        if (description != null && !description.isEmpty()) {
                            columnDescriptionHelper.write(semanticColumn.getVersionId(),
                                    semanticColumn.getColumnId(), description);
                        } else if (hasDiffField(entry, SemanticColumn.DESCRIPTION_FIELD)) {
                            // 설명을 비운 변경. write("") 는 no-op 이라 text_store 행을 명시적으로 지워야
                            // 실제로 비워진다.
                            columnDescriptionHelper.delete(semanticColumn.getVersionId(),
                                    semanticColumn.getColumnId());
                        }
                    });
            case DELETED -> columnRepository.findByVersionIdAndTableIdAndColumnIgnoreCase(
                            targetVersionId, tableId, column)
                    .ifPresent(semanticColumn -> {
                        columnDescriptionHelper.delete(semanticColumn.getVersionId(), semanticColumn.getColumnId());
                        columnRepository.delete(semanticColumn);
                    });
        }
    }

    private void applyExpressionDiff(DiffEntry entry, Long targetVersionId) {
        // identity = name. entry.getName() 이 name.
        String name = entry.getName();
        if (name == null || name.isBlank()) return;
        switch (entry.getStatus()) {
            case ADDED -> {
                if (SemanticIdentityHelper.resolveExpression(expressionRepository, targetVersionId, name).isEmpty()) {
                    SemanticExpression entity = SemanticExpression.builder()
                            .versionId(targetVersionId)
                            .name(name)
                            .build();
                    applyScalarFields(entity, entry, SemanticExpression.VERSIONED_FIELDS);
                    expressionRepository.save(entity);
                }
            }
            case MODIFIED -> SemanticIdentityHelper.resolveExpression(expressionRepository, targetVersionId, name)
                    .ifPresent(entity -> {
                        applyScalarFields(entity, entry, SemanticExpression.VERSIONED_FIELDS);
                        expressionRepository.save(entity);
                    });
            case DELETED -> SemanticIdentityHelper.resolveExpression(expressionRepository, targetVersionId, name)
                    .ifPresent(expressionRepository::delete);
        }
    }

    private void applyJoinDiff(DiffEntry entry, Long targetVersionId) {
        // identity = name (DiffEntry.name == name).
        String name = entry.getName();
        if (name == null || name.isBlank()) return;

        switch (entry.getStatus()) {
            case ADDED -> {
                if (SemanticIdentityHelper.resolveJoin(joinRepository, targetVersionId, name).isEmpty()) {
                    SemanticJoin join = SemanticJoin.builder()
                            .versionId(targetVersionId)
                            .name(name)
                            .build();
                    applyScalarFields(join, entry, SemanticJoin.VERSIONED_FIELDS);
                    joinRepository.save(join);
                }
            }
            case MODIFIED -> SemanticIdentityHelper.resolveJoin(joinRepository, targetVersionId, name)
                    .ifPresent(join -> {
                        applyScalarFields(join, entry, SemanticJoin.VERSIONED_FIELDS);
                        joinRepository.save(join);
                    });
            case DELETED -> SemanticIdentityHelper.resolveJoin(joinRepository, targetVersionId, name)
                    .ifPresent(joinRepository::delete);
        }
    }

    /**
     * diff 가 세운 Expression·Join·Semantic Context Skill 이 대상 version 에서 다른 것과 이름을 나눠 가지면 거절한다 — 화면의 저장과
     * 같은 규칙을 merge·rebase·되돌리기에도 건다. diff 를 다 반영한 뒤에 불러야 한다.
     */
    private void rejectSharedNames(SlDiffResult diff, Long targetVersionId) {
        // 항목마다 보지 않고 다 옮긴 뒤에 본다 — Join x 를 지우고 Expression x 를 세운 diff 는 반영 도중에만 겹친다
        // (Expression 이 Join 보다 먼저 반영된다).
        Map<String, SemanticNamespace.Holder> introduced = new LinkedHashMap<>();
        for (DiffEntry entry : diff.getEntries()) {
            SemanticNamespace.Holder holder = switch (entry.getCategory()) {
                case EXPRESSION -> SemanticNamespace.Holder.EXPRESSION;
                case JOIN -> SemanticNamespace.Holder.JOIN;
                case CUSTOM_CONTEXT -> SemanticNamespace.Holder.SKILL;
                default -> null;
            };
            if (holder == null || entry.getName() == null) continue;
            boolean becomesSkill = holder == SemanticNamespace.Holder.SKILL
                    && entry.getStatus() == DiffStatus.MODIFIED
                    && findDiffChange(entry, SlVersionDiffService.CUSTOM_CONTEXT_KIND) != null;
            if (entry.getStatus() == DiffStatus.ADDED || becomesSkill) {
                introduced.put(entry.getName(), holder);
            }
        }
        introduced.forEach((name, holder) -> {
            Set<SemanticNamespace.Holder> holders = semanticNamespace.holders(targetVersionId, name);
            // 세운 것이 이 이름을 갖지 않으면(memory 로 세운 custom context 등) 이 diff 가 만든 겹침이 아니다.
            if (!holders.remove(holder) || holders.isEmpty()) return;
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    holder.label() + " '" + name + "' 을 더할 수 없습니다 — 대상 version 의 "
                            + SemanticNamespace.labels(holders) + " 이름과 같아 [[" + name + "]] 인용이 갈립니다."
                            + " Branch 에서 한쪽 이름을 바꾼 뒤 다시 시도해주세요.");
        });
    }

    /**
     * diff 가 세우거나 database·schema 를 옮긴 semantic table 의 물리 테이블을 대상 version 의 다른 semantic table 이 이미 가리키면
     * 거절한다 — 화면의 테이블 저장과 같은 규칙이다. diff 를 다 반영한 뒤에 불러야 한다.
     */
    private void rejectPhysicalTablesTaken(SlDiffResult diff, Long targetVersionId) {
        for (DiffEntry entry : diff.getEntries()) {
            if (entry.getCategory() != DiffCategory.TABLE || entry.getSourceId() == null) continue;
            boolean added = entry.getStatus() == DiffStatus.ADDED;
            if (!added && !movesAddress(entry)) continue;
            FieldChange db = added ? null : findDiffChange(entry, SemanticTable.DB_NAME_FIELD.name());
            FieldChange schema = added ? null : findDiffChange(entry, SemanticTable.SCHEMA_NAME_FIELD.name());
            Set<String> names = new LinkedHashSet<>();
            // 자리가 이미 차 있으면 ADDED 적용은 행을 세우지 않고 건너뛴다 — 행 수로는 안 보이므로 세우려던 이름을 함께 견준다.
            // 양쪽이 똑같이 세운 semantic table 은 이름도 같아 걸리지 않는다.
            if (added) {
                FieldChange name = findDiffChange(entry, SemanticTable.NAME_FIELD);
                names.add(name == null || name.getNewValue() == null ? entry.getName() : name.getNewValue());
            }
            physicalTables.findAll(targetVersionId, entry.getSourceId(),
                            db == null ? entry.getDbName() : db.getNewValue(),
                            schema == null ? entry.getSchemaName() : schema.getNewValue(),
                            entry.getName())
                    .forEach(table -> names.add(SemanticIdentityHelper.forTable(table)));
            if (names.size() < 2) continue;
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "Semantic Table '" + String.join("', '", names) + "' 이 같은 Physical Table '" + entry.getName()
                            + "' 을 가리켜 반영할 수 없습니다 — 한 Physical Table 에는 Semantic Table 하나만 둡니다."
                            + " Branch 에서 한쪽의 Database·Schema 를 바꾸거나 한쪽을 지운 뒤 다시 시도해주세요.");
        }
    }

    /**
     * diff 가 세우거나 이름을 바꾼 semantic table 의 이름(논리·물리)이 대상 version 의 Expression·Join·Skill 이름과 같거나,
     * 다른 semantic table 의 이름을 가리면(논리 이름이 남의 물리 이름과, 남의 논리 이름이 제 물리 이름과 같으면) 거절한다 —
     * 화면의 테이블 저장과 같은 규칙이다. diff 를 다 반영한 뒤에 불러야 한다.
     */
    private void rejectTableNamesTaken(SlDiffResult diff, Long targetVersionId) {
        List<SemanticTable> versionTables = null;
        for (DiffEntry entry : diff.getEntries()) {
            if (entry.getCategory() != DiffCategory.TABLE || entry.getName() == null) continue;
            SemanticTable table;
            List<String> names = new ArrayList<>();
            switch (entry.getStatus()) {
                case ADDED -> {
                    table = tableOf(targetVersionId, entry, entry.getName()).orElse(null);
                    if (table != null) {
                        names.add(table.getName());
                        names.add(table.getTableName());
                    }
                }
                case MODIFIED -> {
                    // 이름을 바꾸지 않은 수정은 이 규칙 전에 저장된 겹침이 있어도 막지 않는다. 물리 테이블 이름은 diff 의 identity 라
                    // 수정으로는 바뀌지 않는다(대소문자만 바뀐 경우는 겹침이 이미 있던 것이다).
                    if (findDiffChange(entry, SemanticTable.NAME_FIELD) == null) continue;
                    table = tableOf(targetVersionId, entry, entry.getName()).orElse(null);
                    if (table != null) names.add(table.getName());
                }
                default -> table = null;
            }
            if (table == null) continue;
            SemanticNameRules.rejectIfTableNameTaken(expressionRepository, joinRepository,
                    semanticContexts.citableTitles(targetVersionId), targetVersionId, names.toArray(String[]::new));
            // 두 Branch 가 각자 겹치지 않게 저장한 것도 합치면 겹친다 — 한쪽은 이름을, 다른 쪽은 그 물리 테이블을 들인 경우.
            if (versionTables == null) versionTables = tableRepository.findByVersionIdOrderByNameAsc(targetVersionId);
            SemanticIdentityHelper.findTableNameShadowConflict(
                            versionTables, table.getTableId(), table.getName(), table.getTableName())
                    .ifPresent(conflict -> {
                        throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                                "Semantic Table '" + SemanticIdentityHelper.forTable(table)
                                        + "' 을 반영할 수 없습니다 — 대상 version 의 Semantic Table '"
                                        + SemanticIdentityHelper.forTable(conflict) + "'(Physical Table '"
                                        + conflict.getTableName() + "')과 Semantic Table 이름·Physical Table 이름이 겹쳐,"
                                        + " Physical Table 이름으로 쓴 SQL 이 다른 Semantic Table 로 풀립니다."
                                        + " Branch 에서 한쪽 이름을 바꾼 뒤 다시 시도해주세요.");
                    });
        }
    }

    /**
     * 해당 필드의 FieldChange. 없으면 null.
     *
     * <p>값이 아니라 <b>변경 자체</b>를 돌려주는 이유: "값이 null 로 바뀜"과 "이 필드는 변경 없음"이
     * newValue 만으로는 구분되지 않는다. {@code map(getNewValue).findFirst()} 로 값만
     * 뽑으면 전자에서 {@code Optional.of(null)} 로 NPE 가 났다.
     */
    private static FieldChange findDiffChange(DiffEntry entry, String fieldName) {
        if (entry.getChanges() == null) return null;
        return entry.getChanges().stream()
                .filter(c -> fieldName.equals(c.getField()))
                .findFirst().orElse(null);
    }

    /**
     * FieldSpec 선언에 따라 엔티티의 쓰기 가능한 필드를 diff 의 newValue 로 갱신. ADDED/MODIFIED 공용.
     *
     * <p>⚠️ diff 에 실린 필드는 newValue 가 null 이어도 그대로 쓴다(= 비운다). changes 에는 실제로 달라진
     * 필드만 실리므로 "null 로 바뀜"과 "변경 없음"은 change 의 유무로 이미 갈린다 — null 을 건너뛰면
     * branch 에서 비운 설명·label 이 diff 에는 보이는데 merge 결과에는 옛 값으로 남는다.
     */
    private <T> void applyScalarFields(T entity, DiffEntry entry, List<FieldSpec<T>> specs) {
        for (FieldSpec<T> spec : specs) {
            if (!spec.supportsWrite()) continue;
            FieldChange change = findDiffChange(entry, spec.name());
            if (change == null) continue;
            spec.setter().accept(entity, change.getNewValue());
        }
    }

    /**
     * RLS diff 반영 — 규칙 행이 immutable(semantic table 단위 full-replace)이라 scalar 쓰기가 아니라 <b>대상 semantic table 의
     * 규칙을 비우고 source version 에서 전량 재복사</b>한다. {@code entry.getName()} 은 semantic table 의 tableName
     * (RLS snapshot identity).
     *
     * <p>이 applier 가 없으면 branch 의 RLS 편집이 merge 에서 조용히 사라진다 — merge 는 현재 main 을
     * copy 한 뒤 diff 만 적용하므로, diff 에 RLS 항목이 없으면 branch 변경이 반영될 자리가 없다.
     */
    private void applyAccessRuleDiff(DiffEntry entry, Long targetVersionId, Long sourceVersionId) {
        String tableName = entry.getName();
        SemanticTable target = tableOf(targetVersionId, entry, tableName).orElse(null);
        // semantic table 자체가 대상 version 에 없으면(동반 삭제 등) 규칙도 둘 자리가 없다. 삭제가 아닌 변경이면 빠지는 것이라 알린다.
        if (target == null) {
            if (entry.getStatus() == DiffStatus.DELETED) return;
            throw missingTable(entry, tableName);
        }

        // source 의 semantic table 을 먼저 찾는다 — 못 찾은 채 대상의 규칙만 비우면 규칙이 통째로 사라진다.
        SemanticTable source = entry.getStatus() == DiffStatus.DELETED ? null
                : tableOf(sourceVersionId, entry, tableName).orElseThrow(() -> missingTable(entry, tableName));

        // 어느 상태든 대상 semantic table 의 기존 규칙을 먼저 비운다 (full-replace 시맨틱).
        accessRuleRepository.deleteByVersionIdAndTableId(target.getVersionId(), target.getTableId());

        // DELETED 는 규칙 전량 삭제 — 위에서 비운 상태가 최종
        if (source != null) {
            copyAccessRules(sourceVersionId, source.getTableId(), target.getTableId(), targetVersionId);
        }
    }

    /** source semantic table 의 규칙을 저장 순서(rls_id ASC) 그대로 target semantic table 로 복사 — 순서가 diff identity 다. */
    private void copyAccessRules(Long sourceVersionId, Long sourceTableId, Long targetTableId,
                                 Long targetVersionId) {
        for (SemanticAccessRule r : accessRuleRepository
                .findByVersionIdAndTableIdOrderByAccessRuleIdAsc(sourceVersionId, sourceTableId)) {
            accessRuleRepository.save(SemanticAccessRule.builder()
                    .tableId(targetTableId)
                    .versionId(targetVersionId)
                    .ruleType(r.getRuleType())
                    .enforcement(r.getEnforcement())
                    .expression(r.getExpression())
                    .condition(r.getCondition())
                    .description(r.getDescription())
                    .build());
        }
    }

    /** 계약: "필드가 diff 에 실렸는가" — 실린 채 값이 null 인 것과 아예 안 실린 것을 가른다. */
    private boolean hasDiffField(DiffEntry entry, String fieldName) {
        if (entry.getChanges() == null) return false;
        return entry.getChanges().stream().anyMatch(c -> fieldName.equals(c.getField()));
    }

}
