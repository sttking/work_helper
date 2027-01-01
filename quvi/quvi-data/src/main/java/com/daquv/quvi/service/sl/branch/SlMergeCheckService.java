package com.daquv.quvi.service.sl.branch;

import com.daquv.quvi.service.sl.SemanticIdentityHelper;
import com.daquv.quvi.service.sl.SemanticLayerService;
import com.daquv.quvi.service.sl.SemanticTablePhysicalTables;
import com.daquv.quvi.service.sl.SlDiffMemo;
import com.daquv.quvi.service.sl.SlJoinEndpoints;
import com.daquv.quvi.service.sl.SlVersionDiffService;
import com.daquv.quvi.service.sl.codemapping.CodeMappingVersionService;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.SemanticJoin;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.PrSelectedEntryRepository;
import com.daquv.quvi.repository.SemanticJoinRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.sl.spec.ApplyMode;

import com.daquv.quvi.dto.sl.ConflictCheckResult;
import com.daquv.quvi.dto.sl.ConflictCheckResult.ConflictEntry;
import com.daquv.quvi.dto.sl.ConflictCheckResult.FieldConflict;
import com.daquv.quvi.dto.sl.DiffCategory;
import com.daquv.quvi.dto.sl.DiffStatus;
import com.daquv.quvi.dto.sl.SlDiffResult;
import com.daquv.quvi.dto.sl.SlDiffResult.DiffEntry;
import com.daquv.quvi.dto.sl.SlDiffResult.FieldChange;

import com.daquv.quvi.service.agent.ContextScopeKind;
import com.daquv.quvi.service.document.DocumentVersionService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import static com.daquv.quvi.entity.LayerVersion.MAIN_BRANCH_NAME;

@Service
@RequiredArgsConstructor
public class SlMergeCheckService {

    private final LayerVersionRepository versionRepository;
    private final PrSelectedEntryRepository prSelectedEntryRepository;
    private final SlVersionDiffService diffService;
    private final SemanticTableRepository tableRepository;
    private final SemanticJoinRepository joinRepository;
    private final SlJoinEndpoints joinEndpoints;
    private final SemanticTablePhysicalTables physicalTables;

    // ===== Conflict 검사 =====

    @Transactional(readOnly = true)
    public ConflictCheckResult checkConflicts(Long branchVersionId) {
        LayerVersion branch = versionRepository.findById(branchVersionId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));

        if (MAIN_BRANCH_NAME.equals(branch.getBranchName())) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "main Branch 는 conflict 검사 대상이 아닙니다.");
        }

        LayerVersion currentMain = versionRepository.findByUniverseIdAndBranchNameAndStatus(
                        branch.getUniverseId(), MAIN_BRANCH_NAME, LayerVersionStatus.ACTIVE)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
        // 같은 두 version 의 diff 를 아래 표시용으로 다시 부르므로 이 요청 안에서는 한 번만 계산한다.
        try (SlDiffMemo.Scope memo = SlDiffMemo.open()) {
            return checkConflicts(branch, currentMain);
        }
    }

    private ConflictCheckResult checkConflicts(LayerVersion branch, LayerVersion currentMain) {
        Long branchVersionId = branch.getVersionId();
        ConflictCheckResult result = doCheckConflicts(branch, currentMain);

        if (branch.getStatus() == LayerVersionStatus.PR_OPEN) {
            PrSelectionMatcher prScope = PrSelectionMatcher.ofStored(
                    prSelectedEntryRepository.findByVersionId(branchVersionId));
            if (!prScope.isEmpty()) {
                result = filterByPrScope(result, prScope);
            }
        } else {
            showToolTuning(result, branch, currentMain);
        }
        return result;
    }

    /**
     * 화면의 diff 에는 main 으로 오르지 않는 항목(Tool Tuning)도 보인다 — merge 가 쓰는 diff 에서 뺀 것을 표시용으로만 되돌린다.
     * 충돌 판정은 이미 끝났고 main 쪽에는 이 항목이 없어 충돌할 상대도 없다. PR 이 열린 Branch 는 PR 범위만 보이므로 건드리지 않는다.
     */
    private void showToolTuning(ConflictCheckResult result, LayerVersion branch, LayerVersion currentMain) {
        SlDiffResult shown = diffService.diffVersions(resolveMergeBase(branch, currentMain), branch.getVersionId());
        if (shown.getEntries() != null
                && shown.getEntries().stream().anyMatch(e -> e.getCategory() == DiffCategory.TOOL_TUNING)) {
            result.setBranchDiff(shown);
        }
    }

    private ConflictCheckResult filterByPrScope(ConflictCheckResult result, PrSelectionMatcher prScope) {
        SlDiffResult branchDiff = result.getBranchDiff();
        List<DiffEntry> filteredEntries = branchDiff.getEntries() == null
                ? List.of()
                : branchDiff.getEntries().stream()
                        .filter(e -> prScope.contains(entryKeyOf(e)))
                        .collect(Collectors.toList());

        SlDiffResult filteredDiff = SlDiffResult.builder()
                .summary(SlDiffResult.DiffSummary.of(filteredEntries))
                .entries(filteredEntries)
                .build();

        List<ConflictEntry> filteredConflicts = result.getConflicts() == null
                ? List.of()
                : result.getConflicts().stream()
                        .filter(c -> prScope.contains(c.getEntryKey()))
                        .collect(Collectors.toList());

        return ConflictCheckResult.builder()
                .hasConflicts(!filteredConflicts.isEmpty())
                .conflicts(filteredConflicts)
                .branchDiff(filteredDiff)
                .build();
    }

    /** diff 항목의 평문 식별 키. entryKey 미설정 항목을 위한 fallback 포함. */
    static String entryKeyOf(DiffEntry e) {
        if (e.getEntryKey() != null) return e.getEntryKey();
        // 소스를 드는 항목은 소스까지가 키다 — 안 붙이면 소스 둘의 동명 테이블이 한 키로 뭉친다.
        return SlVersionDiffService.buildEntryKey(e, false);
    }

    /**
     * 두 diff(base→main, base→branch)에서 같은 항목을 짝짓는 키. semantic table·semantic column·Access Rule 의 entryKey 는
     * 그 diff 의 두 version 에 동명 테이블이 붐빌 때만 database·schema 를 달아서, 한쪽에만 다른 schema 의 동명 테이블이
     * 생기면 같은 항목이 양쪽에서 다른 entryKey 를 든다 — 짝짓기는 언제나 한정한 꼴로 한다. 화면과 PR 선택은 entryKey 를 쓴다.
     */
    static String pairingKeyOf(DiffEntry e) {
        if (e.getSourceId() != null && TABLE_SCOPED.contains(e.getCategory())) {
            return SlVersionDiffService.buildEntryKey(e, true);
        }
        return e.getEntryKey();
    }

    private static final Set<DiffCategory> TABLE_SCOPED =
            EnumSet.of(DiffCategory.TABLE, DiffCategory.COLUMN, DiffCategory.ACCESS_RULE);

    /** branch diff 의 entryKey → {@link #pairingKeyOf} — 화면이 entryKey 로 보낸 해소를 짝짓기 키로 옮긴다. */
    static Map<String, String> pairingKeysByEntryKey(SlDiffResult diff) {
        Map<String, String> map = new HashMap<>();
        if (diff == null || diff.getEntries() == null) return map;
        for (DiffEntry e : diff.getEntries()) {
            if (e.getEntryKey() != null) map.put(e.getEntryKey(), pairingKeyOf(e));
        }
        return map;
    }

    /**
     * Branch 의 merge base versionId. 머지/부분머지/rebase/conflict 검출/UI 표시 모두 이 base 기준으로 동작해야
     * 머지 결과와 표시가 일치한다. sourceVersionId 가 없으면 currentMain 이다(base==currentMain 이라 충돌 검출이 꺼진다).
     *
     * <p>가리키는 version 이 지워졌으면 <b>거절한다</b> — currentMain 으로 대신하면 main 이 그사이 들인 변경이 안 보여
     * 충돌 검사가 조용히 꺼지고, stale 기준으로 검증된 변경을 새 main 위에 얹게 된다. rebase 도 옛 기준과의 차이로
     * 동작하므로 같은 거절을 받는다.
     */
    public Long resolveMergeBase(LayerVersion branch, LayerVersion currentMain) {
        Long sourceId = branch.getSourceVersionId();
        if (sourceId == null) return currentMain.getVersionId();
        if (!versionRepository.existsById(sourceId)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "Branch '" + branch.getBranchName() + "' 가 갈라져 나온 version 이 삭제되어 main 과의 충돌을 검사할 수"
                            + " 없습니다. 현재 main 에서 새 Branch 를 만들어 변경을 옮기세요.");
        }
        return sourceId;
    }

    /** 머지가 실제 적용할 diff (= diff(mergeBase, branch)). */
    public SlDiffResult computeMergeDiff(LayerVersion branch, LayerVersion currentMain) {
        SlDiffResult full = diffService.diffVersions(resolveMergeBase(branch, currentMain), branch.getVersionId());
        return withoutUnmergeable(full);
    }

    /**
     * main 으로 오르지 않는 항목(Tool Tuning)을 뺀다. 화면의 diff 는 이것을 보여 주되 merge·충돌 검사·PR 의 변경 목록은
     * 이 diff 를 쓰므로, 여기서 한 번 빼면 어느 merge 경로도 그 항목을 적용하지 못한다. 메모에 든 원본은 건드리지 않는다.
     */
    private static SlDiffResult withoutUnmergeable(SlDiffResult full) {
        if (full.getEntries() == null || full.getEntries().stream().noneMatch(e -> e.getCategory() == DiffCategory.TOOL_TUNING)) {
            return full;
        }
        List<DiffEntry> kept = new ArrayList<>();
        List<String> dropped = new ArrayList<>();
        for (DiffEntry e : full.getEntries()) {
            if (e.getCategory() == DiffCategory.TOOL_TUNING) {
                dropped.add(entryKeyOf(e));
                continue;
            }
            kept.add(e);
        }
        return SlDiffResult.builder()
                .summary(SlDiffResult.DiffSummary.of(kept))
                .entries(kept)
                .productOwnedKeys(full.getProductOwnedKeys())
                .unmergeableKeys(dropped)
                .blankAddressKeys(full.getBlankAddressKeys())
                .build();
    }

    /** main이 fork 이후 흡수한 변경 (= diff(mergeBase, currentMain)). rebase 적용/conflict 검출 양쪽에서 사용. */
    public SlDiffResult computeMainAdvanceDiff(LayerVersion branch, LayerVersion currentMain) {
        // main 은 Tool Tuning 을 들지 않는다 — 여기 보이는 Tool Tuning 은 fork 지점(다른 Branch·Eval Run 의 snapshot)의
        // 것이라 전부 DELETED 로 나온다. 남기면 rebase 가 Branch 가 fork 때 물려받은 Tool Tuning 을 충돌 없이 지운다.
        return withoutUnmergeable(
                diffService.diffVersions(resolveMergeBase(branch, currentMain), currentMain.getVersionId()));
    }

    public ConflictCheckResult doCheckConflicts(LayerVersion branch, LayerVersion currentMain) {
        SlDiffResult branchDiff = computeMergeDiff(branch, currentMain);

        // base == currentMain이면 main advance가 0이라 검출할 충돌도 0.
        if (currentMain.getVersionId().equals(resolveMergeBase(branch, currentMain))) {
            return ConflictCheckResult.builder()
                    .hasConflicts(false)
                    .conflicts(List.of())
                    .branchDiff(branchDiff)
                    .build();
        }

        SlDiffResult mainChanges = computeMainAdvanceDiff(branch, currentMain);

        Map<String, EntryChangeDetail> mainDetails = extractChangeDetail(mainChanges);
        Map<String, EntryChangeDetail> branchDetails = extractChangeDetail(branchDiff);

        Map<String, DiffEntry> branchEntryByKey = indexEntriesByKey(branchDiff);
        Map<String, DiffEntry> mainEntryByKey = indexEntriesByKey(mainChanges);

        List<ConflictEntry> conflicts = new ArrayList<>();
        for (Map.Entry<String, EntryChangeDetail> e : mainDetails.entrySet()) {
            String key = e.getKey();
            EntryChangeDetail mainD = e.getValue();
            EntryChangeDetail branchD = branchDetails.get(key);
            if (branchD == null) continue;

            // 양쪽이 같은 변경을 했으면 고를 것이 없다 — 기동이 표준 context 를 main 과 Branch 에 같은 값으로
            // 맞추므로, 이것을 충돌로 보면 표준값이 바뀐 릴리스마다 모든 Branch 의 merge 가 막힌다.
            if (mainD.status() == DiffStatus.DELETED && branchD.status() == DiffStatus.DELETED) continue;

            // DELETED on either side: cannot field-merge — entity-level conflict.
            // Both MODIFIED: conflict only when at least one field was changed on both sides to different values.
            // Both ADDED: 같은 identity 를 양쪽이 따로 세웠다 — 값이 다른 field 가 있으면 conflict. 통과시키면 merge 의
            // ADDED 적용이 이미 선 행을 건너뛰어 Branch 의 값이 말없이 사라진다.
            List<String> overlappingFields = null;
            List<FieldConflict> fieldConflicts = null;
            boolean bothAdded = mainD.status() == DiffStatus.ADDED && branchD.status() == DiffStatus.ADDED;
            if (bothAdded) {
                Set<String> differing = new LinkedHashSet<>(mainD.fields());
                differing.addAll(branchD.fields());
                differing.removeIf(field -> addedValuesEqual(mainEntryByKey.get(key), branchEntryByKey.get(key), field));
                if (differing.contains(CodeMappingVersionService.FIELD_COLLECTION_QUERY)) {
                    dropOperatorDecidedByQuery(mainEntryByKey.get(key), differing);
                }
                if (differing.contains(SlVersionDiffService.CUSTOM_CONTEXT_KIND)) {
                    dropConditionDecidedByKind(mainEntryByKey.get(key), differing);
                }
                if (differing.isEmpty()) continue;
                overlappingFields = new ArrayList<>(differing);
                fieldConflicts = buildFieldConflicts(differing, mainEntryByKey.get(key), branchEntryByKey.get(key));
            } else if (mainD.status() == DiffStatus.ADDED || branchD.status() == DiffStatus.ADDED) {
                // 같은 base 에서 한쪽은 ADDED(base 에 없음), 다른 쪽은 MODIFIED/DELETED(base 에 있음)일 수 없다.
                continue;
            } else if (mainD.status() == DiffStatus.MODIFIED && branchD.status() == DiffStatus.MODIFIED) {
                Set<String> overlap = new LinkedHashSet<>(mainD.fields());
                overlap.retainAll(branchD.fields());
                overlap.removeIf(field -> sameNewValue(mainEntryByKey.get(key), branchEntryByKey.get(key), field));
                if (collectionQueriesDiffer(mainEntryByKey.get(key), branchEntryByKey.get(key))) {
                    dropOperatorDecidedByQuery(mainEntryByKey.get(key), overlap);
                }
                if (overlap.isEmpty()) continue;
                overlappingFields = new ArrayList<>(overlap);
                fieldConflicts = buildFieldConflicts(overlap, mainEntryByKey.get(key), branchEntryByKey.get(key));
            }

            DiffEntry source = branchEntryByKey.get(key);
            DiffCategory category = source != null ? source.getCategory() : DiffCategory.fromValue(key.split(":", 2)[0]);
            String name = source != null ? source.getName() : (key.split(":", 2).length > 1 ? key.split(":", 2)[1] : key);
            String description = describeConflict(mainD.status(), branchD.status(), overlappingFields);
            conflicts.add(ConflictEntry.builder()
                    .category(category)
                    .name(name)
                    .entryKey(source != null && source.getEntryKey() != null ? source.getEntryKey() : key)
                    .description(description)
                    .conflictingFields(overlappingFields)
                    .fieldConflicts(fieldConflicts)
                    .bothAdded(bothAdded ? Boolean.TRUE : null)
                    .build());
        }
        for (ConflictEntry moved : movedQueryConflicts(mainChanges, branchDiff)) {
            // 같은 키에 field 단위 충돌이 있으면 갈아 끼운다 — 그 field 만 고르고 지나가면 이름 충돌이 묻힌다.
            conflicts.removeIf(c -> moved.getEntryKey().equals(c.getEntryKey()));
            conflicts.add(moved);
        }

        return ConflictCheckResult.builder()
                .hasConflicts(!conflicts.isEmpty())
                .conflicts(conflicts)
                .branchDiff(branchDiff)
                .build();
    }

    /**
     * 한쪽이라도 이름을 바꾸거나 거둔 Document Query 를 ref 로 짝지은 충돌. diff 는 이름으로 짝지어 이름 바꾸기가 옛 이름의 삭제와
     * 새 이름의 추가로 갈리므로, 양쪽이 다른 이름으로 바꾸거나 한쪽이 거둔 것은 이름만으로는 서로를 만나지 못한다. 양쪽에서
     * 이름이 같은 문장은 이름 짝짓기가 이미 견준다.
     */
    private List<ConflictEntry> movedQueryConflicts(SlDiffResult mainChanges, SlDiffResult branchDiff) {
        QueryMoves main = QueryMoves.of(mainChanges);
        QueryMoves branch = QueryMoves.of(branchDiff);
        Map<String, String> baseNameByRef = new LinkedHashMap<>(main.leftNameByRef());
        baseNameByRef.putAll(branch.leftNameByRef());

        List<ConflictEntry> conflicts = new ArrayList<>();
        baseNameByRef.forEach((ref, baseName) -> {
            if (!main.changed(ref, baseName) || !branch.changed(ref, baseName)) return;
            String mainName = main.nameOf(ref, baseName);
            String branchName = branch.nameOf(ref, baseName);
            if (Objects.equals(mainName, branchName)) return;

            DiffEntry source = branch.byName().get(branchName != null ? branchName : baseName);
            String description = mainName == null || branchName == null
                    ? describeConflict(mainName == null ? DiffStatus.DELETED : DiffStatus.MODIFIED,
                            branchName == null ? DiffStatus.DELETED : DiffStatus.MODIFIED, null)
                    : "같은 Document Query 가 양쪽에서 바뀌고 이름이 다름: main '" + mainName
                            + "', Branch '" + branchName + "'";
            conflicts.add(ConflictEntry.builder()
                    .category(source.getCategory())
                    .name(source.getName())
                    .entryKey(entryKeyOf(source))
                    .description(description)
                    .build());
        });
        return conflicts;
    }

    /**
     * 한 diff 에서 Document Query 가 ref 로 어디로 갔는가.
     *
     * @param leftNameByRef    base 의 이름을 떠난 문장 — ref → base 의 이름
     * @param arrivedNameByRef 그 이름에 새로 선 문장 — ref → 지금 이름. 떠나고 여기 없으면 거둔 문장이다
     */
    private record QueryMoves(Map<String, DiffEntry> byName, Map<String, String> leftNameByRef,
                              Map<String, String> arrivedNameByRef) {

        static QueryMoves of(SlDiffResult diff) {
            QueryMoves moves = new QueryMoves(new HashMap<>(), new LinkedHashMap<>(), new HashMap<>());
            if (diff.getEntries() == null) return moves;
            for (DiffEntry e : diff.getEntries()) {
                if (e.getCategory() != DiffCategory.DOCUMENT_QUERY) continue;
                moves.byName().put(e.getName(), e);
                if (e.getChanges() == null) continue;
                for (FieldChange c : e.getChanges()) {
                    if (!DocumentVersionService.FIELD_REF.equals(c.getField())) continue;
                    if (c.getOldValue() != null) moves.leftNameByRef().put(c.getOldValue(), e.getName());
                    if (c.getNewValue() != null) moves.arrivedNameByRef().put(c.getNewValue(), e.getName());
                }
            }
            return moves;
        }

        // 이름을 떠나지 않은 문장은 그 이름의 항목이 있으면 제자리에서 고쳐진 것이다.
        boolean changed(String ref, String baseName) {
            return leftNameByRef.containsKey(ref) || byName.containsKey(baseName);
        }

        /** 지금 이름. 거둔 문장이면 null. */
        String nameOf(String ref, String baseName) {
            return leftNameByRef.containsKey(ref) ? arrivedNameByRef.get(ref) : baseName;
        }
    }

    // 두 쪽의 수집 쿼리가 다르면 Operator 는 남는 쿼리를 따라간다 — 따로 고르게 두면 지켜지지 않을 선택을 묻는 셈이다.
    private static void dropOperatorDecidedByQuery(DiffEntry entry, Set<String> fields) {
        if (entry.getCategory() == DiffCategory.CODE_MAPPING) fields.remove(CodeMappingVersionService.FIELD_OPERATOR);
    }

    // 적용 조건은 skill 만 갖는다 — 종류가 갈리면 조건은 고른 종류를 따라간다. 따로 고르게 두면 조건 없는 skill 이나 조건을 든 memory 가 선다.
    private static void dropConditionDecidedByKind(DiffEntry entry, Set<String> fields) {
        if (entry.getCategory() == DiffCategory.CUSTOM_CONTEXT) fields.remove(SlVersionDiffService.CUSTOM_CONTEXT_WHEN);
    }

    // 같은 base 에서 출발한 두 변경이라, 한쪽만 쿼리를 바꿨어도 두 쪽의 쿼리는 다르다.
    private boolean collectionQueriesDiffer(DiffEntry mainEntry, DiffEntry branchEntry) {
        String query = CodeMappingVersionService.FIELD_COLLECTION_QUERY;
        boolean changedOnMain = indexFieldChanges(mainEntry).containsKey(query);
        boolean changedOnBranch = indexFieldChanges(branchEntry).containsKey(query);
        if (changedOnMain != changedOnBranch) return true;
        return changedOnMain && !sameNewValue(mainEntry, branchEntry, query);
    }

    private record EntryChangeDetail(DiffStatus status, Set<String> fields) {}

    private Map<String, EntryChangeDetail> extractChangeDetail(SlDiffResult diffResult) {
        Map<String, EntryChangeDetail> map = new HashMap<>();
        if (diffResult.getEntries() == null) return map;
        for (DiffEntry entry : diffResult.getEntries()) {
            if (entry.getEntryKey() == null) continue;
            Set<String> fields = new LinkedHashSet<>();
            if (entry.getChanges() != null) {
                for (FieldChange fc : entry.getChanges()) {
                    if (fc.getField() == null) continue;
                    if (entry.getStatus() == DiffStatus.ADDED
                            && SlVersionDiffService.isRowBuildOnlyField(entry.getCategory(), fc.getField())) continue;
                    fields.add(fc.getField());
                }
            }
            map.put(pairingKeyOf(entry), new EntryChangeDetail(entry.getStatus(), fields));
        }
        return map;
    }

    private String describeConflict(DiffStatus mainStatus, DiffStatus branchStatus, List<String> overlappingFields) {
        if (mainStatus == DiffStatus.ADDED && branchStatus == DiffStatus.ADDED) {
            return "main과 Branch 에서 각각 새로 만들었고 값이 다름: " + String.join(", ", overlappingFields);
        }
        if (mainStatus == DiffStatus.DELETED && branchStatus == DiffStatus.DELETED) {
            return "main과 Branch 양쪽에서 삭제됨";
        }
        if (mainStatus == DiffStatus.DELETED) {
            return "main에서 삭제되었으나 Branch 에서 수정됨";
        }
        if (branchStatus == DiffStatus.DELETED) {
            return "Branch 에서 삭제되었으나 main에서 수정됨";
        }
        if (overlappingFields != null && !overlappingFields.isEmpty()) {
            return "같은 필드가 양쪽에서 수정됨: " + String.join(", ", overlappingFields);
        }
        return "Branch 생성 이후 main과 Branch 양쪽에서 수정됨";
    }

    private Map<String, DiffEntry> indexEntriesByKey(SlDiffResult diff) {
        Map<String, DiffEntry> map = new HashMap<>();
        if (diff.getEntries() == null) return map;
        for (DiffEntry e : diff.getEntries()) {
            if (e.getEntryKey() != null) map.put(pairingKeyOf(e), e);
        }
        return map;
    }

    /**
     * mainEntry / branchEntry 가 <b>같은 base 에서 출발한</b> diff 라서 어느 쪽 {@code oldValue} 를
     * 집어도 base 값이다 — 그래서 둘 중 있는 쪽으로 baseValue 를 채운다.
     */
    private List<FieldConflict> buildFieldConflicts(Set<String> overlappingFields,
                                                     DiffEntry mainEntry, DiffEntry branchEntry) {
        Map<String, FieldChange> mainByField = indexFieldChanges(mainEntry);
        Map<String, FieldChange> branchByField = indexFieldChanges(branchEntry);
        List<FieldConflict> result = new ArrayList<>();
        for (String field : overlappingFields) {
            FieldChange mainFc = mainByField.get(field);
            FieldChange branchFc = branchByField.get(field);
            String baseValue = mainFc != null ? mainFc.getOldValue()
                    : (branchFc != null ? branchFc.getOldValue() : null);
            String mainValue = mainFc != null ? mainFc.getNewValue() : null;
            String branchValue = branchFc != null ? branchFc.getNewValue() : null;
            result.add(FieldConflict.builder()
                    .field(field)
                    .baseValue(baseValue)
                    .mainValue(mainValue)
                    .branchValue(branchValue)
                    .build());
        }
        return result;
    }

    // 값이 실리지 않은 변경(null)은 같다고 보지 않는다 — 모르는 것을 같다고 치면 진짜 충돌을 삼킨다.
    private boolean sameNewValue(DiffEntry mainEntry, DiffEntry branchEntry, String field) {
        FieldChange mainFc = indexFieldChanges(mainEntry).get(field);
        FieldChange branchFc = indexFieldChanges(branchEntry).get(field);
        // 값은 원문이라 같은 JSON 의 공백 차이도 다르게 보인다 — 펼친 모양으로 견준다.
        return mainFc != null && branchFc != null && mainFc.getNewValue() != null
                && Objects.equals(SlVersionDiffService.tryPrettyPrintJson(mainFc.getNewValue()),
                        SlVersionDiffService.tryPrettyPrintJson(branchFc.getNewValue()));
    }

    // ADDED 는 비거나 null 인 field 를 싣지 않는다 — 실리지 않은 쪽은 "값 없음" 이라 양쪽 다 없으면 같다.
    private boolean addedValuesEqual(DiffEntry mainEntry, DiffEntry branchEntry, String field) {
        FieldChange mainFc = indexFieldChanges(mainEntry).get(field);
        FieldChange branchFc = indexFieldChanges(branchEntry).get(field);
        return Objects.equals(mainFc != null ? mainFc.getNewValue() : null,
                branchFc != null ? branchFc.getNewValue() : null);
    }

    private Map<String, FieldChange> indexFieldChanges(DiffEntry entry) {
        Map<String, FieldChange> map = new HashMap<>();
        if (entry == null || entry.getChanges() == null) return map;
        for (FieldChange fc : entry.getChanges()) {
            if (fc.getField() != null) map.put(fc.getField(), fc);
        }
        return map;
    }

    // ===== Cascade 의존성 확장 (부분 merge용) =====

    /** {@code ApplyMode.MERGE}(전진 적용) 고정 — 되돌리기는 {@code RESTORE} 를 넘기는 쪽을 불러야 한다. */
    public Set<String> expandWithDependencies(Set<String> selectedKeys, List<DiffEntry> allEntries,
                                               Long fromVersionId, Long toVersionId) {
        return expandWithDependencies(selectedKeys, allEntries, fromVersionId, toVersionId, ApplyMode.MERGE);
    }

    /**
     * 선택된 항목의 의존 항목을 자동으로 확장하여 반환한다.
     *
     * <p><b>{@code mode} 에 따라 규칙이 하나 갈린다</b> — 되돌리기는 역방향 diff(branch→base) 위에서
     * 확장을 돌리므로 같은 {@link DiffStatus} 가 반대 의미를 갖는다. 역방향의 {@code ADDED TABLE} 은
     * "새 semantic table 추가"가 아니라 <b>semantic table 삭제의 취소</b>이고, 그 삭제는 {@code SemanticLayerService.deleteTable}
     * 에서 semantic column·RLS 까지 cascade 된 것이라 되살릴 때도 함께 와야 한다
     * ("semantic table 을 되살리면 그 semantic column 도 함께"). 전진 적용에는 이 규칙이 없다 — 거기서 {@code ADDED TABLE}
     * 은 진짜 신규 semantic table 이고, 어느 컬럼을 함께 올릴지는 선택 사항이다. 무조건 넣으면 PR merge 의
     * "고정된 선택에 없던 항목을 더할 수 없다"가 깨진다.
     *
     * @param fromVersionId {@code allEntries} diff 의 출발 version — DELETED 항목이 아직 거기 있다 (RESTORE 에서는 Branch)
     * @param toVersionId   diff 의 도착 version — ADDED 항목이 거기 있다 (RESTORE 에서는 base — 되살릴 대상이 거기 있다)
     */
    public Set<String> expandWithDependencies(Set<String> selectedKeys, List<DiffEntry> allEntries,
                                               Long fromVersionId, Long toVersionId, ApplyMode mode) {
        Map<String, DiffEntry> entryMap = new HashMap<>();
        for (DiffEntry e : allEntries) {
            String k = entryKeyOf(e);
            entryMap.put(k, e);
        }

        Set<String> expanded = new HashSet<>(selectedKeys);
        SemanticTablePhysicalTables.Defaults defaults = physicalTables.defaults();
        DeletedJoinSides deletedJoinSides = new DeletedJoinSides(fromVersionId, defaults);
        boolean changed = true;

        while (changed) {
            changed = false;
            Set<String> toAdd = new HashSet<>();

            for (String key : expanded) {
                DiffEntry entry = entryMap.get(key);
                if (entry == null) continue;

                if (entry.getStatus() == DiffStatus.ADDED) {
                    collectForAdded(toAdd, entryMap, entry, toVersionId, mode, defaults);
                } else if (entry.getStatus() == DiffStatus.DELETED && entry.getCategory() == DiffCategory.TABLE) {
                    collectTableChildren(toAdd, entryMap, entry, DiffStatus.DELETED);
                    addDeletedJoinsOn(toAdd, entryMap, entry, deletedJoinSides, defaults);
                } else if (entry.getStatus() == DiffStatus.DELETED && entry.getCategory() == DiffCategory.CUSTOM_CONTEXT) {
                    // 지운 항목의 실릴 자리도 배선 항목으로 따로 선다 — 행만 지우면 없는 이름의 배선이 남아 merge 와
                    // fork 를 탄다. 되돌리기의 역방향 diff 에서는 Branch 에서 새로 만든 항목이 이 꼴이다.
                    addDeletedAgentKeys(toAdd, entryMap, entry.getName(), ContextScopeKind.CUSTOM_CONTEXT);
                    addDeletedAgentKeys(toAdd, entryMap, entry.getName(), ContextScopeKind.CUSTOM_CONTEXT_NODES);
                }
            }

            if (expanded.addAll(toAdd)) {
                changed = true;
            }
        }

        return expanded;
    }

    private void collectForAdded(Set<String> toAdd, Map<String, DiffEntry> entryMap, DiffEntry entry,
                                 Long branchVersionId, ApplyMode mode, SemanticTablePhysicalTables.Defaults defaults) {
        switch (entry.getCategory()) {
            // 부모 semantic table 의 키는 소스(와 database·schema)로 한정돼 있어 "table:<이름>" 으로 지을 수 없다 —
            // 같은 물리 테이블에 딸린 ADDED semantic table 을 찾는다.
            case COLUMN -> addAddedParentTable(toAdd, entryMap, entry, entry.getName().split("\\.", 2)[0]);
            // RLS identity 는 semantic table 의 tableName 자체 — 신규 semantic table 의 규칙이면 semantic table 을 함께 끌어온다
            // (semantic table 없이 규칙만 적용하면 applyAccessRuleDiff 가 대상 semantic table 을 못 찾아 무시된다).
            case ACCESS_RULE -> addAddedParentTable(toAdd, entryMap, entry, entry.getName());
            case JOIN -> addJoinTables(toAdd, entryMap, branchVersionId, entry.getName(), defaults);
            // 새 항목의 agentTypes·실릴 node 는 배선 항목으로 따로 선다 — 고른 항목만 올리면 태그 없이
            // 서서 엉뚱한 agent 에 실린다.
            case PROMPT -> addAgentKeys(toAdd, entryMap, entry.getName(), ContextScopeKind.PROMPT);
            case RESPONSE_FORMAT ->
                    addAgentKeys(toAdd, entryMap, entry.getName(), ContextScopeKind.RESPONSE_FORMAT);
            case CUSTOM_CONTEXT -> {
                addAgentKeys(toAdd, entryMap, entry.getName(), ContextScopeKind.CUSTOM_CONTEXT);
                addAgentKeys(toAdd, entryMap, entry.getName(), ContextScopeKind.CUSTOM_CONTEXT_NODES);
            }
            // 되돌리기 전용 (expandWithDependencies 의 javadoc). 삭제됐던 semantic table 을 되살리므로 그 자식도 함께 —
            // 안 끌어오면 컬럼 없는 빈 semantic table 만 살아나고 "되돌렸다"는 보고가 거짓이 된다.
            // join 은 제외한다: 두 semantic table 사이의 것이라 끌어오면 ADDED JOIN 규칙과 연쇄해 사용자가 고르지 않은
            // 반대편 semantic table 까지 되살아난다(A→B→C). semantic column·RLS 는 semantic table 의 tableName 을
            // identity 로 쓰는 순수 자식이라 연쇄가 없다.
            case TABLE -> {
                if (mode == ApplyMode.RESTORE) {
                    collectTableChildren(toAdd, entryMap, entry, DiffStatus.ADDED);
                }
            }
            default -> { }
        }
    }

    /**
     * semantic table 에 딸린 {@code status} 상태의 semantic column·RLS(같은 물리 테이블이고 이름이 이어진 것)를 담는다. 테이블도 같아야
     * 한다 — 이름만 보면 다른 소스·schema 의 동명 테이블 자식까지 딸려온다.
     */
    private static void collectTableChildren(Set<String> toAdd, Map<String, DiffEntry> entryMap, DiffEntry table,
                                             DiffStatus status) {
        String semanticTableName = table.getName();
        for (Map.Entry<String, DiffEntry> e : entryMap.entrySet()) {
            DiffEntry de = e.getValue();
            if (de.getStatus() != status) continue;
            boolean child = table.sameTableAs(de)
                    && (de.getCategory() == DiffCategory.COLUMN && de.getName().startsWith(semanticTableName + ".")
                    || de.getCategory() == DiffCategory.ACCESS_RULE && semanticTableName.equals(de.getName()));
            if (child) {
                toAdd.add(e.getKey());
            }
        }
    }

    // join 이름은 자유 텍스트라 끝점을 말하지 않는다 — 지운 semantic table 을 한쪽 끝으로 든 DELETED join 은 그 join 이 아직
    // 있는 출발 version 에서 expr 로 끝점을 읽어 물리 테이블 좌표로 맞춘다. 끝점을 못 가린 join 은 끌어오지 않는다.
    private static void addDeletedJoinsOn(Set<String> toAdd, Map<String, DiffEntry> entryMap, DiffEntry table,
                                          DeletedJoinSides deletedJoinSides, SemanticTablePhysicalTables.Defaults defaults) {
        SemanticTablePhysicalTables.Coordinate deleted = null;
        for (Map.Entry<String, DiffEntry> e : entryMap.entrySet()) {
            DiffEntry de = e.getValue();
            if (de.getCategory() != DiffCategory.JOIN || de.getStatus() != DiffStatus.DELETED) continue;
            if (deleted == null) {
                deleted = defaults.of(table.getSourceId(), table.getDbName(), table.getSchemaName(), table.getName());
            }
            if (deletedJoinSides.of(e.getKey(), de.getName()).contains(deleted)) {
                toAdd.add(e.getKey());
            }
        }
    }

    /** 한 번의 확장 동안 DELETED join 마다 끝점을 한 번만 분석한다 — 확장 루프는 고른 항목을 매 바퀴 다시 돈다. */
    private final class DeletedJoinSides {
        private final Long versionId;
        private final SemanticTablePhysicalTables.Defaults defaults;
        private final Map<String, Set<SemanticTablePhysicalTables.Coordinate>> byKey = new HashMap<>();
        private List<SemanticTable> tables;

        DeletedJoinSides(Long versionId, SemanticTablePhysicalTables.Defaults defaults) {
            this.versionId = versionId;
            this.defaults = defaults;
        }

        Set<SemanticTablePhysicalTables.Coordinate> of(String key, String joinName) {
            return byKey.computeIfAbsent(key, k -> resolve(joinName));
        }

        private Set<SemanticTablePhysicalTables.Coordinate> resolve(String joinName) {
            SemanticJoin join = SemanticIdentityHelper.resolveJoin(joinRepository, versionId, joinName).orElse(null);
            if (join == null || join.getExpr() == null || join.getExpr().isBlank()) return Set.of();
            if (tables == null) {
                tables = tableRepository.findByVersionIdOrderByNameAsc(versionId);
            }
            Set<SemanticTablePhysicalTables.Coordinate> sides = new HashSet<>();
            for (SemanticTable m : joinEndpoints.tablesTouchedBy(versionId, join.getExpr(), tables)) {
                sides.add(defaults.of(m));
            }
            return sides;
        }
    }

    private static void addAgentKeys(Set<String> toAdd, Map<String, DiffEntry> entryMap, String name,
                                        ContextScopeKind kind) {
        String key = DiffCategory.AGENT.getValue() + ":" + kind.field() + ":" + name.toLowerCase(Locale.ROOT);
        if (entryMap.containsKey(key)) {
            toAdd.add(key);
        }
    }

    // 배선 키는 이름을 접어 짓는다 — 대소문자만 다른 이름으로 다시 만든 항목의 배선은 DELETED 가 아니라 그 항목의 것이다.
    private static void addDeletedAgentKeys(Set<String> toAdd, Map<String, DiffEntry> entryMap, String name,
                                               ContextScopeKind kind) {
        String key = DiffCategory.AGENT.getValue() + ":" + kind.field() + ":" + name.toLowerCase(Locale.ROOT);
        DiffEntry wiring = entryMap.get(key);
        if (wiring != null && wiring.getStatus() == DiffStatus.DELETED) {
            toAdd.add(key);
        }
    }

    private static void addAddedParentTable(Set<String> toAdd, Map<String, DiffEntry> entryMap,
                                            DiffEntry child, String tableName) {
        for (Map.Entry<String, DiffEntry> e : entryMap.entrySet()) {
            DiffEntry de = e.getValue();
            if (de.getCategory() == DiffCategory.TABLE && de.getStatus() == DiffStatus.ADDED
                    && child.sameTableAs(de) && tableName.equals(de.getName())) {
                toAdd.add(e.getKey());
            }
        }
    }

    // 이 version 의 entity 가 diff 의 어느 ADDED 항목인가 — diff 의 이름은 물리 tableName 이고, 소스·database·schema
    // 까지 맞춰야 다른 소스의 동명 테이블을 끌어오지 않는다.
    private static void addAddedOn(Set<String> toAdd, Map<String, DiffEntry> entryMap, DiffCategory category,
                                   SemanticTablePhysicalTables.Coordinate table, String name) {
        for (Map.Entry<String, DiffEntry> e : entryMap.entrySet()) {
            DiffEntry de = e.getValue();
            if (de.getCategory() == category && de.getStatus() == DiffStatus.ADDED
                    && Objects.equals(de.getSourceId(), table.universeSourceId())
                    && Objects.equals(de.getDbName(), table.database())
                    && Objects.equals(de.getSchemaName(), table.schema())
                    && name.equalsIgnoreCase(de.getName())) {
                toAdd.add(e.getKey());
            }
        }
    }

    private void addJoinTables(Set<String> toAdd, Map<String, DiffEntry> entryMap, Long versionId,
                               String joinName, SemanticTablePhysicalTables.Defaults defaults) {
        SemanticJoin join = SemanticIdentityHelper.resolveJoin(joinRepository, versionId, joinName).orElse(null);
        if (join == null || join.getExpr() == null || join.getExpr().isBlank()) return;
        List<SemanticTable> tables = tableRepository.findByVersionIdOrderByNameAsc(versionId);
        for (SemanticTable m : joinEndpoints.tablesTouchedBy(versionId, join.getExpr(), tables)) {
            addAddedOn(toAdd, entryMap, DiffCategory.TABLE, defaults.of(m), m.getTableName());
        }
    }
}
