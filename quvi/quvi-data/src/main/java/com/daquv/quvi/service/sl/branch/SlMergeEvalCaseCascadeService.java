package com.daquv.quvi.service.sl.branch;

import com.daquv.quvi.service.sl.ColumnRef;
import com.daquv.quvi.service.sl.SemanticIdentityHelper;
import com.daquv.quvi.service.sl.SemanticTablePhysicalTables;
import com.daquv.quvi.service.sl.SlCascadeService;
import com.daquv.quvi.service.sl.expr.ExprReferences;
import com.daquv.quvi.dto.sl.DiffCategory;
import com.daquv.quvi.dto.sl.DiffStatus;
import com.daquv.quvi.dto.sl.SlDiffResult;
import com.daquv.quvi.dto.sl.SlDiffResult.DiffEntry;
import com.daquv.quvi.dto.sl.SlDiffResult.FieldChange;
import com.daquv.quvi.dto.sl.EvalCaseMergeCascadeDto;
import com.daquv.quvi.dto.sl.EvalCaseMergeCascadeDto.AffectedTest;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.entity.EvalCase;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.eval.EvalCaseVersionService;
import com.daquv.quvi.service.eval.EvalCrudService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * merge 가 main 에서 지우거나 이름을 바꾸는 Semantic Table·Semantic Column 을 참조하는 Eval Case 를 찾는다 — merge 전에 사람에게 보여 줄 영향이다.
 *
 * <p><b>Semantic Layer 변경 때문에 Eval Case 를 지우거나 고치지 않는다.</b> Gold SQL 은 쓴 이름 그대로 보관되고 이름은
 * 실행 때 해소되므로, Semantic Table 이 빠지면 그 Eval Case 가 실패하고 그것은 "이 merge 로 이 질문에 답하지 못하게 됐다" 는 측정값이다.
 * gold 를 고칠 거라면 Branch 가 같은 PR 에 그 수정을 싣는다 — 그런 케이스는 {@code fixedInBranch} 로 표시된다.
 *
 * <p>⚠️ reference 분석은 <b>currentMain 기준</b>이어야 한다 — 사라질 식별자가 아직 살아 있는 상태에서 봐야 무엇이
 * 그것을 참조하는지 나온다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SlMergeEvalCaseCascadeService {

    private final SlCascadeService cascadeService;
    private final EvalCaseRepository evalCaseRepository;
    private final SemanticTableRepository tableRepository;
    private final SemanticColumnRepository columnRepository;
    private final TextStoreService textStoreService;
    private final SemanticTablePhysicalTables physicalTables;

    /**
     * mergedDiff에 들어있는 delete가 EvalCase 풀에 미칠 영향을 계산. 변경은 안 함.
     *
     * @param currentMainVersionId 분석 baseline (클래스doc 의 currentMain 제약)
     * @param universeId           응답 표시용
     * @param mergedDiff           실제 적용될 diff (partial merge면 selectedKeys로 필터된 subset)
     */
    public EvalCaseMergeCascadeDto computeImpact(Long currentMainVersionId,
                                                Long universeId,
                                                SlDiffResult mergedDiff) {
        if (universeId == null || mergedDiff == null || mergedDiff.getEntries() == null
                || mergedDiff.getEntries().isEmpty()) {
            return emptyDto(universeId);
        }

        List<DeleteOpInternal> deleteOps = new ArrayList<>();
        classifyDiffEntries(currentMainVersionId, mergedDiff.getEntries(), deleteOps);

        if (deleteOps.isEmpty()) {
            return emptyDto(universeId);
        }

        List<EvalCase> allTests = currentMainVersionId == null ? List.of()
                : evalCaseRepository.findByVersionIdOrderByIdAsc(currentMainVersionId);
        if (allTests.isEmpty()) {
            return emptyDto(universeId);
        }
        // inputQuestion 은 text_store(EVAL_CASE) 로 이전됨 — DTO 표시용으로 batch read.
        Map<String, String> inputQuestionByEvalCaseId = textStoreService.readBatch(
                TextStoreEntityType.EVAL_CASE,
                allTests.stream().map(t -> String.valueOf(t.getId())).collect(Collectors.toList()),
                "inputQuestion");

        SlCascadeService.EvalCaseReferenceCache testCache =
                cascadeService.buildEvalCaseReferenceCache(currentMainVersionId, allTests);
        Map<String, Set<Long>> columnOwners = deleteOps.stream().anyMatch(op -> op.kind() == DiffCategory.COLUMN)
                ? columnOwners(currentMainVersionId) : Map.of();
        Set<String> fixedInBranch = fixedInBranch(currentMainVersionId, mergedDiff.getEntries(), deleteOps, columnOwners);

        List<AffectedTest> affected = new ArrayList<>();

        for (EvalCase test : allTests) {
            ExprReferences refs = testCache.get(test.getId());
            if (refs == null) continue;
            for (DeleteOpInternal op : deleteOps) {
                if (referenceMatchesDelete(refs, op, columnOwners)) {
                    affected.add(AffectedTest.builder()
                            .evalCaseId(test.getId())
                            .displayNo(test.getDisplayNo())
                            .inputQuestion(inputQuestionByEvalCaseId.get(String.valueOf(test.getId())))
                            .reason(op.humanReason())
                            .deletedEntityKey(op.entryKey())
                            .fixedInBranch(test.getCaseKey() != null && fixedInBranch.contains(
                                    EvalCaseVersionService.entryKey(test.getCaseKey())))
                            .build());
                    break;
                }
            }
        }

        return EvalCaseMergeCascadeDto.builder()
                .universeId(universeId)
                .affected(affected)
                .build();
    }

    /**
     * Branch 가 지웠거나, Gold SQL 을 고쳐 merge 가 지우거나 이름을 바꾸는 것을 더는 쓰지 않게 한 Eval Case 의 entryKey.
     * 질문·tolerance 만 고친 것은 들지 않는다 — merge 뒤에도 main 의 Gold 가 그대로 남아 실패한다.
     */
    private Set<String> fixedInBranch(Long currentMainVersionId, List<DiffEntry> entries,
                                      List<DeleteOpInternal> deleteOps, Map<String, Set<Long>> columnOwners) {
        Set<String> fixed = new HashSet<>();
        Map<String, String> branchGoldByKey = new HashMap<>();
        for (DiffEntry e : entries) {
            if (e.getCategory() != DiffCategory.EVAL_CASE) continue;
            if (e.getStatus() == DiffStatus.DELETED) {
                fixed.add(e.getEntryKey());
            } else if (e.getStatus() == DiffStatus.MODIFIED && e.changesField(EvalCrudService.FIELD_GOLD_SQL)) {
                String gold = e.newValueOf(EvalCrudService.FIELD_GOLD_SQL);
                if (gold == null || gold.isBlank()) {
                    fixed.add(e.getEntryKey());
                } else {
                    branchGoldByKey.put(e.getEntryKey(), gold);
                }
            }
        }
        if (branchGoldByKey.isEmpty()) return fixed;

        Map<String, ExprReferences> refsByGold = cascadeService.goldSqlReferences(
                currentMainVersionId, new HashSet<>(branchGoldByKey.values()));
        branchGoldByKey.forEach((key, gold) -> {
            // 읽지 못한 Gold 는 고쳤다고 말할 근거가 없다.
            ExprReferences refs = refsByGold.get(gold);
            if (refs != null && deleteOps.stream().noneMatch(op -> branchGoldUses(refs, op, columnOwners))) {
                fixed.add(key);
            }
        });
        return fixed;
    }

    // ===== diff 분류 =====

    private void classifyDiffEntries(Long currentMainVersionId,
                                     List<DiffEntry> entries,
                                     List<DeleteOpInternal> deleteOps) {
        // 항목의 이름은 물리 tableName 이라 currentMain 의 semantic table 로 되짚어야 논리 이름이 나온다.
        List<SemanticTable> mainTables = currentMainVersionId == null ? List.of()
                : tableRepository.findByVersionIdOrderByNameAsc(currentMainVersionId);
        // 좌표는 소스의 기본 database·schema 를 읽는다 — 소스를 든 항목이 있을 때만 만든다.
        SemanticTablePhysicalTables.Defaults defaults = entries.stream().anyMatch(e -> e.getSourceId() != null)
                ? physicalTables.defaults() : null;
        Map<Long, String> newTableNames = newTableNames(entries, mainTables, defaults);

        for (DiffEntry entry : entries) {
            DiffCategory category = entry.getCategory();
            DiffStatus status = entry.getStatus();
            String entryKey = entry.getEntryKey();
            String entryName = entry.getName();

            if (status == DiffStatus.DELETED) {
                if (category == DiffCategory.TABLE) {
                    if (entryName == null) continue;
                    List<SemanticTable> candidates = tablesOf(entry, entryName, mainTables, defaults);
                    if (candidates.isEmpty()) {
                        deleteOps.add(new DeleteOpInternal(DiffCategory.TABLE, entryName, entryName, null,
                                entryName, null, null, entryKey, "Semantic Table '" + entryName + "' 삭제"));
                    }
                    for (SemanticTable m : candidates) {
                        String wrapperName = SemanticIdentityHelper.forTable(m);
                        deleteOps.add(new DeleteOpInternal(DiffCategory.TABLE, wrapperName, entryName, null,
                                entryName, m.getTableId(), null, entryKey,
                                "Semantic Table '" + wrapperName + "' 삭제"));
                    }
                } else if (category == DiffCategory.COLUMN) {
                    int dot = entryName == null ? -1 : entryName.indexOf('.');
                    if (dot < 0) continue;
                    String tableName = entryName.substring(0, dot);
                    String column = entryName.substring(dot + 1);
                    List<SemanticTable> candidates = tablesOf(entry, tableName, mainTables, defaults);
                    if (candidates.isEmpty()) {
                        deleteOps.add(new DeleteOpInternal(DiffCategory.COLUMN, column, column, tableName,
                                tableName, null, null, entryKey,
                                "Semantic Column '" + tableName + "." + column + "' 삭제"));
                    }
                    for (SemanticTable m : candidates) {
                        String tableKey = SemanticIdentityHelper.forTable(m);
                        // currentMain에서 semantic column wrapper name도 lookup
                        String wrapperColumn = SemanticIdentityHelper.resolveColumn(
                                        columnRepository, m.getVersionId(), m.getTableId(), column)
                                .map(SemanticIdentityHelper::forColumn)
                                .orElse(column);
                        deleteOps.add(new DeleteOpInternal(DiffCategory.COLUMN, wrapperColumn, column, tableKey,
                                tableName, m.getTableId(), newTableNames.get(m.getTableId()), entryKey,
                                "Semantic Column '" + tableKey + "." + wrapperColumn + "' 삭제"));
                    }
                }
                // EXPRESSION delete는 EvalCase goldSql과 무관 (expression
                // 본문은 EvalCase goldSql에서 직접 호출되지 않음). skip.
            }

            // 이름 변경 — Gold SQL 은 쓴 이름 그대로 보관되고 이름은 실행 때 해소되므로, main 의 옛 이름을 쓴 Gold 는 merge 뒤
            // 실패한다. 물리 이름은 그대로 풀리니 옛 이름만 맞춘다(physicalName=null).
            if (status == DiffStatus.MODIFIED && entryName != null) {
                int dot = entryName.indexOf('.');
                String physicalName = category == DiffCategory.COLUMN && dot >= 0
                        ? entryName.substring(dot + 1) : entryName;
                FieldChange rename = renameOf(entry, physicalName);
                if (rename == null) continue;
                String oldName = rename.getOldValue();
                String newName = rename.getNewValue();
                if (category == DiffCategory.TABLE) {
                    deleteOps.add(new DeleteOpInternal(DiffCategory.TABLE, oldName, null, null,
                            entryName, null, null, entryKey, "Semantic Table '" + oldName + "' 이름 변경 → '" + newName + "'"));
                } else if (category == DiffCategory.COLUMN) {
                    if (dot < 0) continue;
                    String tableName = entryName.substring(0, dot);
                    for (SemanticTable m : tablesOf(entry, tableName, mainTables, defaults)) {
                        String tableKey = SemanticIdentityHelper.forTable(m);
                        deleteOps.add(new DeleteOpInternal(DiffCategory.COLUMN, oldName, null, tableKey,
                                tableName, m.getTableId(), newTableNames.get(m.getTableId()), entryKey,
                                "Semantic Column '" + tableKey + "." + oldName + "' 이름 변경 → '" + newName + "'"));
                    }
                }
            }
        }
    }

    /** currentMain 의 semantic table id → 이 merge 가 바꿔 다는 이름. Branch 의 Gold 는 그 테이블을 새 이름으로 부른다. */
    private static Map<Long, String> newTableNames(List<DiffEntry> entries, List<SemanticTable> mainTables,
                                                   SemanticTablePhysicalTables.Defaults defaults) {
        Map<Long, String> names = new HashMap<>();
        for (DiffEntry e : entries) {
            if (e.getCategory() != DiffCategory.TABLE || e.getStatus() != DiffStatus.MODIFIED || e.getName() == null) {
                continue;
            }
            String newName = e.newValueOf("name");
            if (newName == null || newName.isBlank()) continue;
            for (SemanticTable m : tablesOf(e, e.getName(), mainTables, defaults)) {
                names.put(m.getTableId(), newName);
            }
        }
        return names;
    }

    /**
     * 그 항목이 가리키는 currentMain 의 semantic table. 항목이 소스·database·schema 를 들면 그 물리 테이블 하나다.
     * 소스가 없는 옛 항목이거나 좌표가 맞는 semantic table 이 없으면 같은 이름의 테이블 전부를 후보로 둔다 — 이 산출은
     * 사람에게 보이는 영향일 뿐이라, 하나를 골라 틀리느니 후보마다 영향을 보이는 쪽이 안전하다.
     */
    private static List<SemanticTable> tablesOf(DiffEntry entry, String tableName, List<SemanticTable> mainTables,
                                                SemanticTablePhysicalTables.Defaults defaults) {
        List<SemanticTable> sameName = mainTables.stream()
                .filter(m -> m.getTableName() != null && m.getTableName().equalsIgnoreCase(tableName))
                .toList();
        if (entry.getSourceId() == null || defaults == null) return sameName;
        List<SemanticTable> inSource = sameName.stream()
                .filter(m -> entry.getSourceId().equals(m.getUniverseSourceId()))
                .toList();
        SemanticTablePhysicalTables.Coordinate wanted = defaults.of(
                entry.getSourceId(), entry.getDbName(), entry.getSchemaName(), tableName);
        List<SemanticTable> exact = inSource.stream()
                .filter(m -> defaults.of(m).equals(wanted))
                .toList();
        return exact.isEmpty() ? inSource : exact;
    }

    /**
     * semantic 이름을 비우지 않고 바꾼 변경. 옛 이름이 없었거나 대소문자만 다르면 null. 옛 이름이 물리 이름과 같으면(감싸지
     * 않은 항목은 이름이 물리 이름으로 채워져 있다) 물리 이름으로 쓴 Gold 는 계속 풀리므로 이름 변경이 아니다.
     */
    private static FieldChange renameOf(DiffEntry entry, String physicalName) {
        if (entry.getChanges() == null) return null;
        return entry.getChanges().stream()
                .filter(c -> "name".equals(c.getField()))
                .filter(c -> c.getOldValue() != null && !c.getOldValue().isBlank())
                .filter(c -> !c.getOldValue().equalsIgnoreCase(c.getNewValue()))
                .filter(c -> !c.getOldValue().equalsIgnoreCase(physicalName))
                .findFirst().orElse(null);
    }

    // ===== Match predicates (ExprReferences 직접 사용) =====
    // gold SQL 은 쓴 이름 그대로(semantic 이름이든 물리 이름이든) 보관되고 분석은 schema 한정자를 떼고 테이블 이름만 돌려준다 — 그래서 물리
    // 이름이 같은 다른 schema 의 테이블을 쓴 gold 도 여기에 걸린다. 이 산출은 지우지 않고 보이기만 하므로
    // 빠뜨리는 쪽보다 더 보이는 쪽이 안전하다.

    private static boolean referenceMatchesDelete(ExprReferences refs, DeleteOpInternal op,
                                                  Map<String, Set<Long>> columnOwners) {
        if (op.kind() == DiffCategory.TABLE) {
            // wrapperName 또는 tableName 어느 식별자로 referenced 됐든 매칭
            for (String t : refs.tables()) {
                if (matchesAny(t, op.wrapperName(), op.physicalName())) return true;
            }
            for (ColumnRef cr : refs.columns()) {
                if (matchesAny(cr.table(), op.wrapperName(), op.physicalName())) return true;
            }
            return false;
        }
        // COLUMN: column이 wrapperName 또는 physicalName이고 table은 tableKey 또는 물리 tableName
        for (ColumnRef cr : refs.columns()) {
            boolean ofTable = cr.table() == null
                    ? bareColumnOf(refs, cr.column(), op, columnOwners)
                    : matchesAny(cr.table(), op.tableKey(), op.tableName());
            if (!ofTable) continue;
            if (matchesAny(cr.column(), op.wrapperName(), op.physicalName())) return true;
        }
        return false;
    }

    // Branch 의 Gold 는 main 과 두 가지가 다르다: 같은 merge 가 이름을 바꾼 테이블을 새 이름으로 부르고, 지워지는 컬럼과 같은
    // 이름의 컬럼을 새 테이블에서 읽을 수 있다 — columnOwners 는 main 의 것이라 그 테이블을 읽는 문장에만 댄다.
    private static boolean branchGoldUses(ExprReferences refs, DeleteOpInternal op,
                                          Map<String, Set<Long>> columnOwners) {
        if (op.kind() == DiffCategory.TABLE) return referenceMatchesDelete(refs, op, columnOwners);
        return Stream.of(op, op.underNewTableName())
                .filter(o -> refs.tables().stream().anyMatch(t -> matchesAny(t, o.tableKey(), o.tableName())))
                .anyMatch(o -> referenceMatchesDelete(refs, o, columnOwners));
    }

    // 한정자 없는 컬럼은 분석이 소속을 비워 둔다 — 문장이 읽는 테이블이 그 semantic table 하나뿐이거나, 그 이름을 가진
    // semantic table 이 그것 하나뿐이면(다른 cascade 의 soleOwner 와 같은 셈법) 그 semantic table 의 것으로 센다. 건너뛰면
    // 흔한 단일 테이블 Gold(`SELECT amount FROM orders`)가 merge 뒤 실패하는데도 영향에 오르지 않는다.
    private static boolean bareColumnOf(ExprReferences refs, String column, DeleteOpInternal op,
                                        Map<String, Set<Long>> columnOwners) {
        if (!refs.tables().isEmpty()
                && refs.tables().stream().allMatch(t -> matchesAny(t, op.tableKey(), op.tableName()))) {
            return true;
        }
        if (op.tableId() == null || column == null) return false;
        Set<Long> owners = columnOwners.getOrDefault(column.toLowerCase(Locale.ROOT), Set.of());
        return owners.size() == 1 && owners.contains(op.tableId());
    }

    /** 소문자 column 식별자(name·물리 column) → 그것을 가진 currentMain 의 semantic table id. */
    private Map<String, Set<Long>> columnOwners(Long currentMainVersionId) {
        Map<String, Set<Long>> owners = new HashMap<>();
        for (SemanticColumn el : columnRepository.findByVersionIdOrderByNameAsc(currentMainVersionId)) {
            for (String identifier : new String[] {el.getName(), el.getColumn()}) {
                if (identifier == null) continue;
                owners.computeIfAbsent(identifier.toLowerCase(Locale.ROOT), k -> new HashSet<>()).add(el.getTableId());
            }
        }
        return owners;
    }

    private static boolean matchesAny(String value, String a, String b) {
        if (value == null) return false;
        if (a != null && value.equalsIgnoreCase(a)) return true;
        return b != null && value.equalsIgnoreCase(b);
    }

    private static EvalCaseMergeCascadeDto emptyDto(Long universeId) {
        return EvalCaseMergeCascadeDto.builder()
                .universeId(universeId)
                .affected(Collections.emptyList())
                .build();
    }

    // ===== internal records =====

    /**
     * @param kind         TABLE or COLUMN
     * @param wrapperName  currentMain의 wrapper 식별자 (forTable/forColumn)
     * @param physicalName tableName (TABLE) or column (COLUMN) — wrapper와 다를 수 있음
     * @param tableKey     COLUMN scope. TABLE이면 null
     * @param tableName    그 semantic table 의 물리 tableName
     * @param tableId      currentMain 에서 짚은 semantic table. 못 짚었거나 이름 변경 TABLE 이면 null
     * @param newTableKey  COLUMN scope. 같은 merge 가 그 semantic table 에 다는 새 이름, 바꾸지 않으면 null
     * @param humanReason  modal 메시지용
     */
    private record DeleteOpInternal(
            DiffCategory kind, String wrapperName, String physicalName, String tableKey,
            String tableName, Long tableId, String newTableKey, String entryKey, String humanReason) {

        DeleteOpInternal underNewTableName() {
            return newTableKey == null ? this : new DeleteOpInternal(kind, wrapperName, physicalName, newTableKey,
                    tableName, tableId, newTableKey, entryKey, humanReason);
        }
    }
}
