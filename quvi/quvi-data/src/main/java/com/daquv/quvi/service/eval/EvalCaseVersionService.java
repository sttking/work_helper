package com.daquv.quvi.service.eval;

import com.daquv.quvi.dto.sl.DiffCategory;
import com.daquv.quvi.dto.sl.SlDiffResult.DiffEntry;
import com.daquv.quvi.dto.sl.SlDiffResult.FieldChange;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.EvalCase;
import com.daquv.quvi.entity.EvalCaseToolLimit;
import com.daquv.quvi.entity.EvalRunResult;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.repository.EvalCaseToolLimitRepository;
import com.daquv.quvi.repository.EvalRunResultRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.sl.VersionWriteGuard;
import com.daquv.quvi.service.sl.retrieval.ExpressionCorpusChanged;
import com.daquv.quvi.service.sl.retrieval.ExpressionEvalCaseLabelLoader;
import com.daquv.quvi.util.InListChunks;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.stream.Collectors;

import static com.daquv.quvi.entity.LayerVersion.MAIN_BRANCH_NAME;

/**
 * Eval Case 의 Semantic Layer version 축 — 사본 복사·삭제·version 사이 짝 찾기·diff 투영·적용.
 *
 * <p>⚠️ 행 id 는 version 마다 다르다(사본은 새 id 를 받고 text_store·tool limit 도 새 id 로 옮겨 간다).
 * version 을 가로지르는 일은 전부 {@code case_key} 로 짝을 찾는다 — id 로 찾으면 다른 version 의 행을 만진다.
 * display_no 는 version 마다 따로 부여되는 표시 번호라 diff 대상이 아니다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EvalCaseVersionService {

    public static final String ENTRY_KEY_PREFIX = DiffCategory.EVAL_CASE.getValue() + ":";

    /** text_store(EVAL_CASE) 에 사는 저작 필드 전부 — 사본이 빠뜨리면 그 필드는 fork 마다 조용히 사라진다. */
    public static final List<String> TEXT_FIELDS = List.of(
            EvalCrudService.FIELD_INPUT_QUESTION,
            EvalCrudService.FIELD_GOLD_SQL,
            EvalCrudService.FIELD_ALT_GOLD_SQLS,
            EvalCrudService.FIELD_DESCRIPTION,
            EvalCrudService.FIELD_FOLLOW_UP_TURNS,
            EvalCrudService.FIELD_TURN0_TRAJECTORY,
            EvalCrudService.FIELD_SOURCE_UTTERANCE);

    public static final String FIELD_TOOL_LIMITS = "toolLimits";

    private record Scalar(String name, Function<EvalCase, Object> getter, BiConsumer<EvalCase, EvalCase> copy) {}

    private static final List<Scalar> SCALARS = List.of(
            new Scalar("ignoreRowOrder", EvalCase::getIgnoreRowOrder,
                    (from, to) -> to.setIgnoreRowOrder(from.getIgnoreRowOrder())),
            new Scalar("ignoreColumnOrder", EvalCase::getIgnoreColumnOrder,
                    (from, to) -> to.setIgnoreColumnOrder(from.getIgnoreColumnOrder())),
            new Scalar("allowExtraColumn", EvalCase::getAllowExtraColumn,
                    (from, to) -> to.setAllowExtraColumn(from.getAllowExtraColumn())),
            new Scalar("allowWiderRange", EvalCase::getAllowWiderRange,
                    (from, to) -> to.setAllowWiderRange(from.getAllowWiderRange())),
            new Scalar("codeLabelEquivalent", EvalCase::getCodeLabelEquivalent,
                    (from, to) -> to.setCodeLabelEquivalent(from.getCodeLabelEquivalent())),
            new Scalar("tolerance", EvalCase::getTolerance,
                    (from, to) -> to.setTolerance(from.getTolerance())),
            new Scalar("conditionCols", EvalCase::getConditionCols,
                    (from, to) -> to.setConditionCols(from.getConditionCols())),
            new Scalar("maxNl2sqlTimeMs", EvalCase::getMaxNl2sqlTimeMs,
                    (from, to) -> to.setMaxNl2sqlTimeMs(from.getMaxNl2sqlTimeMs())),
            new Scalar("maxSqlExecTimeMs", EvalCase::getMaxSqlExecTimeMs,
                    (from, to) -> to.setMaxSqlExecTimeMs(from.getMaxSqlExecTimeMs())),
            new Scalar("maxTotalToolCalls", EvalCase::getMaxTotalToolCalls,
                    (from, to) -> to.setMaxTotalToolCalls(from.getMaxTotalToolCalls())),
            new Scalar("passLevel", EvalCase::getPassLevel,
                    (from, to) -> to.setPassLevel(from.getPassLevel())),
            new Scalar("evalProfile", EvalCase::getEvalProfile,
                    (from, to) -> to.setEvalProfile(from.getEvalProfile())),
            new Scalar("evalSplit", EvalCase::getEvalSplit,
                    (from, to) -> to.setEvalSplit(from.getEvalSplit())),
            new Scalar("starterDraw", EvalCase::getStarterDraw,
                    (from, to) -> to.setStarterDraw(from.getStarterDraw())),
            // 이름은 text_store 칸이던 때의 것이다 — 열린 PR 의 diff 항목과 내보낸 파일이 이 이름으로 든다.
            new Scalar(EvalCrudService.FIELD_TURN0_OUTCOME_TYPE, EvalCase::getTurn0OutcomeType,
                    (from, to) -> to.setTurn0OutcomeType(from.getTurn0OutcomeType())),
            new Scalar(EvalCrudService.FIELD_TURN0_GOLD_SOURCE_ID, EvalCase::getTurn0GoldSourceId,
                    (from, to) -> to.setTurn0GoldSourceId(from.getTurn0GoldSourceId())));

    /** 스칼라 열을 {@code from} 에서 {@code to} 로 옮긴다. 열이 하나 늘면 {@link #SCALARS} 한 줄이 늘 뿐이다. */
    public static void copyScalars(EvalCase from, EvalCase to) {
        SCALARS.forEach(scalar -> scalar.copy().accept(from, to));
    }

    /** 두 행의 스칼라 열 중 하나라도 다른가. */
    public static boolean scalarsDiffer(EvalCase a, EvalCase b) {
        return SCALARS.stream().anyMatch(scalar -> !Objects.equals(scalar.getter().apply(a), scalar.getter().apply(b)));
    }

    /**
     * 스칼라 열의 이름 → 값 — 파일로 내보내는 모양이다. 계약: turn 0 Gold 의 실행 좌표는 이 배포의 binding id 라 파일에 그대로
     * 실으면 안 된다 — 내보내는 쪽이 소스 손잡이로 바꾼다.
     */
    public static Map<String, Object> scalarValues(EvalCase row) {
        Map<String, Object> values = new LinkedHashMap<>();
        SCALARS.forEach(scalar -> values.put(scalar.name(), scalar.getter().apply(row)));
        return values;
    }

    /**
     * diff 가 보는 필드의 순서 — 사람이 읽는 순서이기도 하다(질문·정답이 먼저).
     * 원 발화는 빠진다: 사본에는 따라가지만(copyFields 가 질문을 옮길 때 같이 옮긴다) 리뷰어가 비교할 값이 아니다.
     */
    public static final List<String> DIFF_FIELDS;

    static {
        List<String> fields = new ArrayList<>(TEXT_FIELDS);
        fields.remove(EvalCrudService.FIELD_SOURCE_UTTERANCE);
        SCALARS.forEach(s -> fields.add(s.name()));
        fields.add(FIELD_TOOL_LIMITS);
        DIFF_FIELDS = List.copyOf(fields);
    }

    private static final int DIFF_NAME_MAX = 200;

    private final EvalCaseRepository evalCaseRepository;
    private final EvalCaseToolLimitRepository toolLimitRepository;
    private final EvalRunResultRepository evalRunResultRepository;
    private final LayerVersionRepository layerVersionRepository;
    private final UniverseRepository universeRepository;
    private final TextStoreService textStoreService;
    private final VersionWriteGuard versionWriteGuard;
    private final ExpressionEvalCaseLabelLoader expressionEvalCaseLabelLoader;
    private final ApplicationEventPublisher eventPublisher;

    // ===== 읽기·쓰기 version =====

    /** 읽을 version. null 은 그 Universe 의 active main 이다. 계약: main 이 없으면 null 을 돌려준다. */
    @Transactional(readOnly = true)
    public Long readVersion(Long versionId, Long universeId) {
        if (versionId != null) return versionId;
        if (universeId == null) return null;
        return layerVersionRepository.findByUniverseIdAndBranchNameAndStatus(
                        universeId, MAIN_BRANCH_NAME, LayerVersionStatus.ACTIVE)
                .map(LayerVersion::getVersionId)
                .orElse(null);
    }

    /**
     * Eval Case 를 쓸 version — 살아 있는 Branch 여야 한다. null 은 그 Universe 의 active main 으로 풀려 거부된다
     * (main 은 승인된 PR 로만 바뀐다). version 이 그 Universe 의 것이 아니어도 거부한다.
     */
    @Transactional(readOnly = true)
    public Long requireWritableVersion(Long versionId, Long universeId) {
        Long resolved = versionId != null ? versionId : readVersion(null, universeId);
        if (resolved == null) {
            throw new BusinessException(ExceptionMessage.MAIN_VERSION_NOT_WRITABLE);
        }
        LayerVersion version = requireWritable(resolved);
        if (universeId != null && !Objects.equals(universeId, version.getUniverseId())) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "그 version 은 이 Universe 의 것이 아닙니다: versionId=" + resolved);
        }
        return resolved;
    }

    /** id 로 지목한 Eval Case 를 고칠 수 있나 — 그 행이 사는 version 이 판정한다. */
    @Transactional(readOnly = true)
    public EvalCase requireWritableCase(Integer evalCaseId) {
        EvalCase test = evalCaseRepository.findById(evalCaseId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
        if (test.getVersionId() == null) {
            // 기동 이관 전의 옛 행 — 어느 version 의 것도 아니라 고칠 자리가 없다.
            throw new BusinessException(ExceptionMessage.MAIN_VERSION_NOT_WRITABLE);
        }
        requireWritable(test.getVersionId());
        return test;
    }

    /**
     * {@link #requireWritableCase} 의 일괄판 — 없는 id 는 건너뛰고, 쓰기 판정은 version 마다 한 번만 한다.
     * 한 건이라도 거부되면 던진다.
     */
    @Transactional(readOnly = true)
    public List<EvalCase> requireWritableCases(Collection<Integer> evalCaseIds) {
        if (evalCaseIds == null || evalCaseIds.isEmpty()) return List.of();
        List<EvalCase> rows = findAllByIdChunked(new ArrayList<>(new HashSet<>(evalCaseIds)));
        for (EvalCase test : rows) {
            if (test.getVersionId() == null) {
                throw new BusinessException(ExceptionMessage.MAIN_VERSION_NOT_WRITABLE);
            }
        }
        // versionId 오름차순 — 판정이 그 Branch 를 쥐므로, 여러 Branch 에 걸친 삭제끼리 순서가 갈리면 데드락이 된다.
        rows.stream().map(EvalCase::getVersionId).distinct().sorted().forEach(this::requireWritable);
        return rows;
    }

    /** 화면이 쓰기 버튼을 잠글지 — 판정은 {@link #requireWritableVersion} 과 같지만 던지지 않는다. */
    @Transactional(readOnly = true)
    public boolean isWritable(Long versionId) {
        if (versionId == null) return false;
        return layerVersionRepository.findById(versionId)
                .map(v -> v.getStatus() == LayerVersionStatus.ACTIVE
                        && !MAIN_BRANCH_NAME.equalsIgnoreCase(v.getBranchName()))
                .orElse(false);
    }

    private LayerVersion requireWritable(Long versionId) {
        versionWriteGuard.rejectIfNotWritable(versionId);
        return layerVersionRepository.findById(versionId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
    }

    // ===== version 사이 짝 =====

    /**
     * 행 id 들을 그 Eval Case 의 {@code versionId} 사본 id 로 옮긴다. 그 version 에 짝이 없는 id 는 결과에서 빠진다
     * — 다른 version 의 행을 그대로 돌려주면 호출자가 남의 version 을 읽는다.
     */
    @Transactional(readOnly = true)
    public Map<Integer, Integer> translateToVersion(Collection<Integer> rowIds, Long versionId) {
        if (rowIds == null || rowIds.isEmpty() || versionId == null) return Map.of();
        Map<Integer, Integer> out = new LinkedHashMap<>();
        Map<String, List<Integer>> idsByKey = new LinkedHashMap<>();
        List<Integer> distinct = new ArrayList<>(new HashSet<>(rowIds));
        List<EvalCase> rows = findAllByIdChunked(distinct);
        // 행이 아예 없는 id 는 옮길 근거가 없어 그대로 둔다 — 호출자가 그 version 의 케이스와 대조하면 어차피 걸러진다.
        Set<Integer> found = rows.stream().map(EvalCase::getId).collect(Collectors.toSet());
        distinct.stream().filter(id -> !found.contains(id)).forEach(id -> out.put(id, id));
        for (EvalCase row : rows) {
            if (versionId.equals(row.getVersionId())) {
                out.put(row.getId(), row.getId());
            } else if (row.getCaseKey() != null) {
                idsByKey.computeIfAbsent(row.getCaseKey(), k -> new ArrayList<>()).add(row.getId());
            }
        }
        if (!idsByKey.isEmpty()) {
            for (EvalCase target : findByCaseKeysChunked(versionId, idsByKey.keySet())) {
                for (Integer from : idsByKey.getOrDefault(target.getCaseKey(), List.of())) {
                    out.put(from, target.getId());
                }
            }
        }
        return out;
    }

    /**
     * 행 id → 그 Eval Case 의 {@code versionId} 안 번호. 지난 run 의 결과를 사람이 지금 부르는 번호로 보일 때 쓴다 —
     * 결과가 가리키는 행의 번호는 그 run 의 version 것이라 지금 화면의 번호와 다를 수 있다. 짝이 없으면 빠진다.
     */
    @Transactional(readOnly = true)
    public Map<Integer, Integer> displayNosInVersion(Collection<Integer> rowIds, Long versionId) {
        Map<Integer, Integer> target = translateToVersion(rowIds, versionId);
        if (target.isEmpty()) return Map.of();
        Map<Integer, Integer> displayNoById = new HashMap<>();
        for (EvalCase t : findAllByIdChunked(new ArrayList<>(new HashSet<>(target.values())))) {
            displayNoById.put(t.getId(), t.getDisplayNo());
        }
        Map<Integer, Integer> out = new HashMap<>();
        target.forEach((from, to) -> {
            Integer no = displayNoById.get(to);
            if (no != null) out.put(from, no);
        });
        return out;
    }

    /** 같은 Eval Case 의 모든 version 사본 id — 누적 판정처럼 version 을 가로지르는 이력용. */
    @Transactional(readOnly = true)
    public List<Integer> sameCaseRowIds(Integer rowId) {
        EvalCase row = evalCaseRepository.findById(rowId).orElse(null);
        if (row == null || row.getCaseKey() == null) return List.of(rowId);
        return evalCaseRepository.findByCaseKey(row.getCaseKey()).stream().map(EvalCase::getId).toList();
    }

    // ===== 사본 =====

    /** {@code from} 의 Eval Case 전부를 {@code to} 로 복사한다 — fork·merge·revert·main 전진의 공통 경로. */
    @Transactional
    public int copyToVersion(Long fromVersionId, Long toVersionId) {
        List<EvalCase> sources = evalCaseRepository.findByVersionIdWithToolLimits(fromVersionId);
        if (sources.isEmpty()) return 0;
        LayerVersion target = layerVersionRepository.findById(toVersionId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND,
                        "Version not found: " + toVersionId));
        // 원본 version 은 지난 snapshot 일 수 있어 복사가 원본 행을 고치지 않는다. 기동 이관이 모든 옛 행에 case_key 를
        // 주므로 키 없는 행은 없어야 하지만, 나타나면 키 없이 그대로 옮긴다: 빼면 그 케이스가 이후 모든 version 에서
        // 사라지고, 사본에만 새 키를 주면 원본과 짝이 갈려 diff 가 그 케이스를 ADDED 로 보고 merge 가 main 에 한 벌 더 세운다.
        // 키 없는 행은 diff 가 양쪽에서 건너뛰므로 그대로 옮기는 것이 아무것도 만들지도 지우지도 않는다.
        long keyless = sources.stream().filter(s -> s.getCaseKey() == null).count();
        if (keyless > 0) {
            log.warn("Eval Case copy: case_key 없는 행이 있다 — 키 없이 옮긴다(version 사이 짝을 못 찾는다): from={} count={}",
                    fromVersionId, keyless);
        }
        copyRows(sources, target.getUniverseId(), toVersionId, EvalCase::getDisplayNo);
        log.info("Eval Case copied: from={} to={} count={}", fromVersionId, toVersionId, sources.size());
        return sources.size();
    }

    /**
     * 행·text_store·tool limit 을 대상 version 에 새 id 로 세운다. 원본 행의 toolLimits 가 이미 적재돼 있어야 한다.
     *
     * @return 원본 id → 사본 id
     */
    @Transactional
    public Map<Integer, Integer> copyRows(List<EvalCase> sources, Long universeId, Long toVersionId,
                                          Function<EvalCase, Integer> displayNoOf) {
        if (sources.isEmpty()) return Map.of();
        List<EvalCase> copies = new ArrayList<>(sources.size());
        for (EvalCase s : sources) {
            EvalCase copy = EvalCase.builder()
                    .universeId(universeId)
                    .versionId(toVersionId)
                    .caseKey(s.getCaseKey())
                    .displayNo(displayNoOf.apply(s))
                    .promotionBasis(s.getPromotionBasis())
                    .build();
            copyScalars(s, copy);
            copies.add(copy);
        }
        List<EvalCase> saved = evalCaseRepository.saveAll(copies);
        evalCaseRepository.flush();

        Map<Integer, Integer> idMap = new LinkedHashMap<>();
        for (int i = 0; i < sources.size(); i++) {
            idMap.put(sources.get(i).getId(), saved.get(i).getId());
        }
        copyTexts(idMap);

        List<EvalCaseToolLimit> limits = new ArrayList<>();
        for (EvalCase s : sources) {
            Integer newId = idMap.get(s.getId());
            for (EvalCaseToolLimit l : s.getToolLimits() == null ? List.<EvalCaseToolLimit>of() : s.getToolLimits()) {
                limits.add(EvalCaseToolLimit.builder()
                        .evalCaseId(newId).toolName(l.getToolName()).maxCount(l.getMaxCount()).build());
            }
        }
        if (!limits.isEmpty()) toolLimitRepository.saveAll(limits);
        return idMap;
    }

    private void copyTexts(Map<Integer, Integer> idMap) {
        List<String> sourceIds = idMap.keySet().stream().map(String::valueOf).toList();
        Map<String, Map<String, String>> texts = readTexts(sourceIds);
        Map<String, Map<String, String>> byTarget = new LinkedHashMap<>();
        for (Map.Entry<Integer, Integer> e : idMap.entrySet()) {
            Map<String, String> fields = new LinkedHashMap<>();
            texts.getOrDefault(String.valueOf(e.getKey()), Map.of()).forEach((field, value) -> {
                if (value != null && !value.isEmpty()) fields.put(field, value);
            });
            if (!fields.isEmpty()) byTarget.put(String.valueOf(e.getValue()), fields);
        }
        // 사본 id 는 방금 sequence 가 발급한 것이라 지울 text 가 없다 — field 마다 DELETE-IN 을 보내는 writeBatch 를 쓰지 않는다.
        textStoreService.insertBatchMultiField(TextStoreEntityType.EVAL_CASE, byTarget);
    }

    // ===== 삭제 =====

    /** version 삭제 cascade — 그 version 의 run 이 먼저 지워져 있어야 결과가 고아 포인터를 들지 않는다. */
    @Transactional
    public void deleteByVersion(Long versionId) {
        if (versionId == null) return;
        List<Integer> ids = evalCaseRepository.findIdsByVersionId(versionId);
        if (ids.isEmpty()) return;
        purgeRows(ids);
        deleteRows(ids);
    }

    /**
     * 행의 자식을 app 이 명시 정리한다: tool_limit, eval_run_result.eval_case_id(SET NULL 대행), text_store.
     * 행 자체는 호출자가 지운다. DB FK 의 연쇄에 기대지 않는다.
     *
     * <p>계약: 호출자는 행을 bulk 로 지워야 한다({@link #deleteRows}) — 자식도 bulk 로 지워 session 이 모르므로,
     * 엔티티 삭제를 쓰면 적재된 toolLimits 를 cascade 가 다시 지우려다 행 수 불일치로 실패한다.
     */
    @Transactional
    public void purgeRows(Collection<Integer> evalCaseIds) {
        if (evalCaseIds == null || evalCaseIds.isEmpty()) return;
        for (List<Integer> chunk : InListChunks.split(evalCaseIds)) {
            toolLimitRepository.bulkDeleteByEvalCaseIds(chunk);
            evalRunResultRepository.nullifyEvalCaseIds(chunk);
        }
        textStoreService.deleteByEntityIds(TextStoreEntityType.EVAL_CASE,
                evalCaseIds.stream().map(String::valueOf).collect(Collectors.toList()));
    }

    /** {@link #purgeRows} 뒤에 행 자체를 bulk 로 지운다. */
    @Transactional
    public void deleteRows(Collection<Integer> evalCaseIds) {
        if (evalCaseIds == null || evalCaseIds.isEmpty()) return;
        for (List<Integer> chunk : InListChunks.split(evalCaseIds)) {
            evalCaseRepository.deleteAllByIdInBatch(chunk);
        }
    }

    // ===== display_no =====

    /**
     * display_no 를 쓰는 <b>모든</b> 경로(신규 부여·재배치)의 첫 걸음 — 그 Universe 의 부여 구간을 직렬화한다.
     * 빼면 max 읽기~저장 사이에 다른 부여나 재배치가 끼어들어 같은 번호가 두 번 나가거나 빈 칸이 남는다.
     *
     * <p>⚠️ 한 트랜잭션이 여러 Universe 를 잠글 때는 universeId <b>오름차순</b>으로 부를 것 — 순서가 갈리면 데드락이다.
     *
     * <p>계약: 이 락보다 먼저 읽는 트랜잭션은 READ COMMITTED 로 연다 — REPEATABLE READ(MySQL·MariaDB 기본)에서는 앞선 읽기가
     * 스냅숏을 고정해, 락을 얻은 뒤의 max 와 재배치할 행이 락을 기다리기 전의 것이다.
     */
    public void lockForDisplayNo(Long universeId) {
        universeRepository.lockForDisplayNoAssignment(universeId);
    }

    public int nextDisplayNo(Long versionId) {
        Integer max = evalCaseRepository.findMaxDisplayNoByVersionId(versionId);
        return (max == null ? 0 : max) + 1;
    }

    /**
     * 한 version 의 display_no 를 지금 순서대로 dense 1..N 재배치. 2-pass(offset→dense)로 unique 제약의
     * transient 충돌을 피한다. raw id·결과·trace 는 불변이다.
     */
    @Transactional
    public int renumberDense(Long universeId, Long versionId) {
        lockForDisplayNo(universeId);
        List<EvalCase> tests = evalCaseRepository.findByVersionIdOrderByIdAsc(versionId);
        if (tests.isEmpty()) return 0;
        tests.sort(Comparator.comparing(EvalCase::getDisplayNo));
        final int offset = 1_000_000;
        for (EvalCase t : tests) t.setDisplayNo(t.getDisplayNo() + offset);
        evalCaseRepository.saveAll(tests);
        evalCaseRepository.flush();
        int n = 1;
        for (EvalCase t : tests) t.setDisplayNo(n++);
        evalCaseRepository.saveAll(tests);
        evalCaseRepository.flush();
        return tests.size();
    }

    public static String newCaseKey() {
        return UUID.randomUUID().toString();
    }

    // ===== 실행 결과 =====

    /**
     * run 들의 결과가 가리키는 행을 {@code toVersionId} 의 사본으로 다시 잇는다 — merge 로 닫히는 Branch 의 Eval Case 행이 지워지기 전에.
     * 새 main 에 짝이 없는(Branch 가 지운) Eval Case 의 결과는 포인터를 잃는다 — 삭제와 같은 취급이다.
     */
    @Transactional
    public int repointResults(Collection<Long> runIds, Long toVersionId) {
        if (runIds == null || runIds.isEmpty() || toVersionId == null) return 0;
        int changed = 0;
        for (List<Long> chunk : InListChunks.split(runIds)) {
            List<EvalRunResult> results = evalRunResultRepository.findByRunIdIn(chunk);
            Set<Integer> rowIds = results.stream().map(EvalRunResult::getEvalCaseId)
                    .filter(Objects::nonNull).collect(Collectors.toSet());
            Map<Integer, Integer> map = translateToVersion(rowIds, toVersionId);
            List<EvalRunResult> dirty = new ArrayList<>();
            for (EvalRunResult r : results) {
                if (r.getEvalCaseId() == null) continue;
                Integer mapped = map.get(r.getEvalCaseId());
                if (!Objects.equals(mapped, r.getEvalCaseId())) {
                    r.setEvalCaseId(mapped);
                    dirty.add(r);
                }
            }
            if (!dirty.isEmpty()) evalRunResultRepository.saveAll(dirty);
            changed += dirty.size();
        }
        return changed;
    }

    // ===== diff =====

    /** diff 가 비교하는 한 Eval Case 의 단면. {@code fields} 의 값은 diff 표시용 문자열이다(null = 값 없음). */
    public record CaseSnapshot(String caseKey, Integer displayNo, String question, Map<String, String> fields) {}

    @Transactional(readOnly = true)
    public Map<String, CaseSnapshot> snapshotForDiff(Long versionId) {
        List<EvalCase> tests = evalCaseRepository.findByVersionIdWithToolLimits(versionId);
        if (tests.isEmpty()) return Map.of();
        Map<String, Map<String, String>> texts = readTexts(
                tests.stream().map(t -> String.valueOf(t.getId())).toList());
        Map<String, CaseSnapshot> out = new LinkedHashMap<>();
        for (EvalCase t : tests) {
            if (t.getCaseKey() == null) continue;
            Map<String, String> text = texts.getOrDefault(String.valueOf(t.getId()), Map.of());
            Map<String, String> fields = new LinkedHashMap<>();
            for (String f : TEXT_FIELDS) {
                if (!DIFF_FIELDS.contains(f)) continue;
                String v = text.get(f);
                fields.put(f, v == null || v.isEmpty() ? null : v);
            }
            for (Scalar s : SCALARS) {
                Object v = s.getter().apply(t);
                fields.put(s.name(), v == null ? null : String.valueOf(v));
            }
            fields.put(FIELD_TOOL_LIMITS, toolLimitsText(t.getToolLimits()));
            out.put(t.getCaseKey(), new CaseSnapshot(t.getCaseKey(), t.getDisplayNo(),
                    text.get(EvalCrudService.FIELD_INPUT_QUESTION), fields));
        }
        return out;
    }

    /** diff 항목의 표시 이름 — 질문 문장. 신원은 entryKey 가 진다. */
    public static String entryName(CaseSnapshot snapshot) {
        String q = snapshot.question();
        if (q == null || q.isBlank()) return "#" + snapshot.displayNo();
        String trimmed = q.strip();
        return trimmed.length() <= DIFF_NAME_MAX ? trimmed : trimmed.substring(0, DIFF_NAME_MAX - 1) + "…";
    }

    public static String entryKey(String caseKey) {
        return ENTRY_KEY_PREFIX + caseKey;
    }

    private static String caseKeyOf(DiffEntry entry) {
        String key = entry.getEntryKey();
        if (key == null || !key.startsWith(ENTRY_KEY_PREFIX)) {
            throw new IllegalStateException("Eval Case diff 항목에 신원이 없다: " + key);
        }
        return key.substring(ENTRY_KEY_PREFIX.length());
    }

    private static String toolLimitsText(List<EvalCaseToolLimit> limits) {
        if (limits == null || limits.isEmpty()) return null;
        return limits.stream()
                .sorted(Comparator.comparing(EvalCaseToolLimit::getToolName))
                .map(l -> l.getToolName() + ": " + l.getMaxCount())
                .collect(Collectors.joining("\n"));
    }

    /**
     * 한 diff 항목을 대상 version 에 적용한다 — 값은 항목이 아니라 {@code sourceVersionId} 의 같은 Eval Case 에서
     * 읽는다(diff 의 표시값은 JSON 을 보기 좋게 고쳐 둔 것이라 원문이 아니다). MODIFIED 는 항목에 실린 필드만
     * 옮긴다 — rebase 에서 사람이 ours 를 고른 필드는 항목에서 빠져 들어오므로 대상 값이 남는다.
     *
     * <p>ADDED 는 대상 version 의 다음 번호를 받는다. DELETED 는 번호를 당기지 않는다 — 호출자가 항목을 다 적용한 뒤 {@link #renumberDense} 를 한 번 부른다.
     */
    @Transactional
    public void applyDiff(DiffEntry entry, Long targetVersionId, Long sourceVersionId) {
        String caseKey = caseKeyOf(entry);
        LayerVersion target = layerVersionRepository.findById(targetVersionId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
        EvalCase existing = evalCaseRepository.findByVersionIdAndCaseKey(targetVersionId, caseKey).orElse(null);
        switch (entry.getStatus()) {
            case ADDED -> {
                EvalCase source = sourceRow(sourceVersionId, caseKey);
                if (source == null) {
                    log.warn("Eval Case diff ADDED 의 원본이 없다: caseKey={} source={}", caseKey, sourceVersionId);
                    return;
                }
                if (existing != null) {
                    copyFields(source, existing, DIFF_FIELDS);
                } else {
                    lockForDisplayNo(target.getUniverseId());
                    int next = nextDisplayNo(targetVersionId);
                    copyRows(List.of(source), target.getUniverseId(), targetVersionId, s -> next);
                }
            }
            case MODIFIED -> {
                EvalCase source = sourceRow(sourceVersionId, caseKey);
                if (existing == null || source == null) return;
                List<String> fields = entry.getChanges() == null ? List.of()
                        : entry.getChanges().stream().map(FieldChange::getField).filter(Objects::nonNull).toList();
                copyFields(source, existing, fields);
            }
            case DELETED -> {
                if (existing == null) return;
                // 지우기 전에 Universe 락 — 행 락을 쥔 채 그 락을 기다리면 같은 version 의 다른 삭제와 맞물린다(TI-C3).
                lockForDisplayNo(target.getUniverseId());
                purgeRows(List.of(existing.getId()));
                deleteRows(List.of(existing.getId()));
            }
        }
        invalidateCachesAfterCommit(targetVersionId);
    }

    private EvalCase sourceRow(Long sourceVersionId, String caseKey) {
        if (sourceVersionId == null) return null;
        return evalCaseRepository.findByVersionIdAndCaseKey(sourceVersionId, caseKey)
                .flatMap(t -> evalCaseRepository.findByIdWithToolLimits(t.getId()))
                .orElse(null);
    }

    private void copyFields(EvalCase source, EvalCase target, Collection<String> fields) {
        Set<String> wanted = new HashSet<>(fields);
        boolean scalarChanged = false;
        for (Scalar s : SCALARS) {
            if (wanted.contains(s.name())) {
                s.copy().accept(source, target);
                scalarChanged = true;
            }
        }
        if (scalarChanged) evalCaseRepository.save(target);

        // 원 발화는 diff 줄이 없어 wanted 에 오르지 않는다 — 질문이 옮겨 갈 때 같이 가야 질문과 출처가 갈리지 않는다.
        List<String> textFields = TEXT_FIELDS.stream()
                .filter(f -> wanted.contains(f)
                        || (EvalCrudService.FIELD_SOURCE_UTTERANCE.equals(f)
                        && wanted.contains(EvalCrudService.FIELD_INPUT_QUESTION)))
                .toList();
        if (!textFields.isEmpty()) {
            Map<String, String> sourceText = textStoreService.readBatchMultiField(TextStoreEntityType.EVAL_CASE,
                    List.of(String.valueOf(source.getId())), textFields)
                    .getOrDefault(String.valueOf(source.getId()), Map.of());
            for (String f : textFields) {
                textStoreService.write(TextStoreEntityType.EVAL_CASE, String.valueOf(target.getId()), f,
                        sourceText.get(f));
            }
        }

        if (wanted.contains(FIELD_TOOL_LIMITS)) {
            // bulk DELETE 가 아니라 엔티티 삭제 — 같은 키로 곧 다시 persist 하므로 session 의 옛 인스턴스도 치워야 한다.
            toolLimitRepository.deleteByEvalCaseId(target.getId());
            toolLimitRepository.flush();
            List<EvalCaseToolLimit> limits = new ArrayList<>();
            for (EvalCaseToolLimit l : source.getToolLimits() == null ? List.<EvalCaseToolLimit>of() : source.getToolLimits()) {
                limits.add(EvalCaseToolLimit.builder()
                        .evalCaseId(target.getId()).toolName(l.getToolName()).maxCount(l.getMaxCount()).build());
            }
            if (!limits.isEmpty()) toolLimitRepository.saveAll(limits);
        }
    }

    void invalidateCachesAfterCommit(Long versionId) {
        // label cache 를 비우는 것만으로는 retriever 색인이 모른다 — 색인은 build 시점의 corpus 를 스냅샷한다.
        Runnable task = () -> {
            expressionEvalCaseLabelLoader.invalidate(versionId);
            eventPublisher.publishEvent(new ExpressionCorpusChanged(versionId));
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    task.run();
                }
            });
        } else {
            task.run();
        }
    }

    // ===== 조회 도우미 =====

    // readBatchMultiField 가 id 목록을 스스로 나눠 읽으므로 여기서 다시 자르지 않는다.
    Map<String, Map<String, String>> readTexts(List<String> entityIds) {
        return textStoreService.readBatchMultiField(TextStoreEntityType.EVAL_CASE, entityIds, TEXT_FIELDS);
    }

    private List<EvalCase> findAllByIdChunked(List<Integer> ids) {
        return InListChunks.query(ids, evalCaseRepository::findAllById);
    }

    private List<EvalCase> findByCaseKeysChunked(Long versionId, Collection<String> keys) {
        return InListChunks.query(keys, chunk -> evalCaseRepository.findByVersionIdAndCaseKeyIn(versionId, chunk));
    }
}
