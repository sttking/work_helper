package com.daquv.quvi.service.eval;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.springframework.data.domain.Limit;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quvi.dto.eval.EvalCaseHistoryEntryDto;
import com.daquv.quvi.dto.eval.EvalRunSettingsDiffDto;
import com.daquv.quvi.dto.eval.EvalRunCaseComparisonDto;
import com.daquv.quvi.dto.eval.EvalRunCaseComparisonDto.Bucket;
import com.daquv.quvi.dto.eval.EvalRunCaseComparisonDto.Change;
import com.daquv.quvi.dto.eval.EvalRunConditionDto;
import com.daquv.quvi.dto.eval.EvalRunPageDto;
import com.daquv.quvi.dto.eval.EvalRunSummaryDto;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.EvalCase;
import com.daquv.quvi.entity.EvalRun;
import com.daquv.quvi.entity.EvalRunResult;
import com.daquv.quvi.entity.EvalRunStatus;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.RunCaseVerdict;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.repository.EvalRunRepository;
import com.daquv.quvi.repository.EvalRunResultRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.sl.SlVersionDiffService;
import com.daquv.quvi.util.Hashes;
import com.daquv.quvi.util.ListSort;
import com.daquv.quvi.util.PageBounds;
import com.google.common.collect.Lists;

import lombok.RequiredArgsConstructor;

/**
 * console 의 run 간 비교 조회 — display 전용이라 어떤 run·result 도 옮기거나 복사하지 않는다. 짝은 {@code case_key} 로
 * 짓는다: 결과는 그 run 의 version 에 있는 Eval Case 행을 가리키고, 같은 Eval Case 라도 version 마다 raw id 가 다르다.
 */
@Service
@RequiredArgsConstructor
public class EvalRunComparisonService {

    /** 뒤집힘을 보는 run 수 — 이 run 과 같은 version 에서 그 앞에 끝난 완료 run 넷. */
    public static final int FLIP_WINDOW = 5;
    private static final int REASON_MAX = 500;
    private static final int PAGE_SIZE_MAX = 100;

    // 통과 열은 통과 수로 선다 — 비율은 전체가 0 인 run 에서 나눗셈이 DBMS 마다 다르게 깨진다.
    public static final ListSort<ListSort.Property> RUN_SORT = ListSort.of("time", Sort.Direction.DESC, Map.of(
            "run", ListSort.Property.of("id"),
            "time", ListSort.Property.of("startedAt"),
            "version", ListSort.Property.nullable("versionId"),
            "pass", ListSort.Property.of("passCount"),
            "status", ListSort.Property.of("status"),
            "by", ListSort.Property.nullable("triggeredBy")));

    private static final int HISTORY_MAX = 50;
    private static final int CHUNK = TextStoreService.IN_CHUNK;
    // case_key 가 빈 옛 행은 그 행 하나로만 짝짓는다 — 실제 case_key(UUID)와 겹치지 않는 접두.
    private static final String ROW_KEY = "row:";

    private final EvalRunRepository evalRunRepository;
    private final EvalRunResultRepository evalRunResultRepository;
    private final EvalCaseRepository evalCaseRepository;
    private final LayerVersionRepository layerVersionRepository;
    private final EvalRunService evalRunService;
    private final EvalCaseVersionService evalCaseVersionService;
    private final RunSettingsSnapshotService runSettingsSnapshotService;
    private final SlVersionDiffService slVersionDiffService;
    private final RunOriginService runOriginService;
    private final TextStoreService textStoreService;

    // ── run 목록 page ──

    @Transactional(readOnly = true)
    public EvalRunPageDto runPage(Long universeId, Long versionId, String triggeredBy, int page, int size) {
        return runPage(universeId, versionId, triggeredBy, null, page, size);
    }

    /** {@code sort} 는 요청에 실려 온 {@code 열,방향} 그대로다 — 모르는 값은 최신순. */
    @Transactional(readOnly = true)
    public EvalRunPageDto runPage(Long universeId, Long versionId, String triggeredBy, String sort,
                                  int page, int size) {
        ListSort.Resolved<ListSort.Property> resolved = RUN_SORT.resolve(sort);
        Pageable pageable = PageBounds.of(Math.max(page, 0), Math.min(Math.max(size, 1), PAGE_SIZE_MAX),
                ListSort.toSort(resolved, "id"));
        String by = triggeredBy == null || triggeredBy.isBlank() ? null : triggeredBy;
        Page<EvalRun> runs;
        if (versionId == null) {
            runs = by == null
                    ? evalRunRepository.findPage(universeId, pageable)
                    : evalRunRepository.findPageBy(universeId, by, pageable);
        } else {
            runs = by == null
                    ? evalRunRepository.findPageOfVersion(universeId, versionId, pageable)
                    : evalRunRepository.findPageOfVersionBy(universeId, versionId, by, pageable);
        }
        List<EvalRunSummaryDto> rows = evalRunService.summariesOf(runs.getContent());
        Map<Long, EvalRunConditionDto> conditions = evalRunService.readRunConditions(
                rows.stream().map(EvalRunSummaryDto::getId).toList());

        Map<Long, Long> baseOf = evalRunService.findPreviousCompletedRunIds(runs.getContent());
        Set<Long> involved = new HashSet<>(baseOf.keySet());
        involved.addAll(baseOf.values());
        // 기준이 없는 run 도 — 흔들림 폭은 같은 Eval Case 묶음을 돈 run 끼리만 묶어야 하고, 그 묶음은 결과의 case_key 로만 안다.
        rows.forEach(r -> involved.add(r.getId()));
        Map<Long, Long> settingsVersions = new HashMap<>();
        runs.getContent().forEach(r -> {
            if (r.getSettingsVersionId() != null) settingsVersions.put(r.getId(), r.getSettingsVersionId());
        });
        Map<Long, List<RunCaseVerdict>> byRun = new HashMap<>();
        for (List<Long> chunk : Lists.partition(new ArrayList<>(involved), CHUNK)) {
            evalRunResultRepository.findCaseVerdictsByRunIds(chunk)
                    .forEach(v -> byRun.computeIfAbsent(v.getRunId(), k -> new ArrayList<>()).add(v));
        }

        for (EvalRunSummaryDto row : rows) {
            EvalRunConditionDto c = conditions.get(row.getId());
            if (c != null) {
                row.setLlmModelName(c.getLlmModelName());
                row.setEvalSettingsDigest(c.getEvalSettingsDigest());
                row.setMode(c.getMode());
                row.setClient(c.getClient());
            }
            row.setSettingsVersionId(settingsVersions.get(row.getId()));
            row.setCaseSetDigest(caseSetDigest(byRun.getOrDefault(row.getId(), List.of())));
            Long base = baseOf.get(row.getId());
            if (base == null) continue;
            Map<String, RunCaseVerdict> now = verdictsByKey(byRun.getOrDefault(row.getId(), List.of()));
            Map<String, RunCaseVerdict> before = verdictsByKey(byRun.getOrDefault(base, List.of()));
            int worse = 0;
            int better = 0;
            for (Map.Entry<String, RunCaseVerdict> e : now.entrySet()) {
                RunCaseVerdict b = before.get(e.getKey());
                if (b == null) continue;
                Change change = Change.of(bucketOf(e.getValue()), bucketOf(b));
                if (change == Change.WORSE) worse++;
                if (change == Change.BETTER) better++;
            }
            row.setBaseRunId(base);
            row.setWorseCount(worse);
            row.setBetterCount(better);
        }
        return EvalRunPageDto.builder()
                .content(rows)
                .page(runs.getNumber())
                .size(runs.getSize())
                .totalElements(runs.getTotalElements())
                .totalPages(runs.getTotalPages())
                .triggeredByOptions(evalRunRepository.findDistinctTriggeredByByUniverseId(universeId))
                .sort(resolved.param())
                .build();
    }

    // ── 한 run 의 case 별 짝 ──

    /**
     * 계약: 기준은 {@code baseRunId} → {@code baseVersionId} → 직전 완료 run 순으로 하나만 쓴다. {@code baseRunId} 는 어느
     * version 의 run 이어도 된다(명시 지정). {@code viewVersionId} 는 행 번호를 하나 더 붙일 뿐 짝에는 관여하지 않는다.
     */
    @Transactional(readOnly = true)
    public EvalRunCaseComparisonDto compareCases(Long runId, Long baseRunId, Long baseVersionId, Long viewVersionId) {
        EvalRun run = evalRunService.getRun(runId);
        Long resolvedBase = null;
        List<EvalRunResult> beforeRows;
        if (baseRunId != null) {
            resolvedBase = evalRunService.getRun(baseRunId).getId();
            beforeRows = evalRunResultRepository.findByRunIdOrderByIdAsc(resolvedBase);
        } else if (baseVersionId != null) {
            beforeRows = evalRunService.lineageLatestResultRows(run.getUniverseId(), baseVersionId);
        } else {
            resolvedBase = evalRunService.findPreviousCompletedRunId(run.getUniverseId(), run.getVersionId(), run.getId());
            beforeRows = resolvedBase == null ? List.of() : evalRunResultRepository.findByRunIdOrderByIdAsc(resolvedBase);
        }
        List<EvalRunResult> nowRows = evalRunResultRepository.findByRunIdOrderByIdAsc(runId);
        List<EvalRun> earlier = earlierOnSameVersion(run);
        List<EvalRunResult> windowRows = resultsOf(earlier.stream().map(EvalRun::getId).toList());

        Map<Integer, EvalCase> caseRows = caseRowsOf(
                Stream.of(nowRows, beforeRows, windowRows).flatMap(List::stream).toList());
        Keyed now = keyed(nowRows, caseRows);
        Keyed before = keyed(beforeRows, caseRows);

        // 오래된 run 부터 — 이 run 이 맨 끝.
        Map<Long, List<EvalRunResult>> windowByRun = windowRows.stream()
                .collect(Collectors.groupingBy(EvalRunResult::getRunId));
        List<Map<String, Bucket>> window = new ArrayList<>();
        for (int i = earlier.size() - 1; i >= 0; i--) {
            window.add(bucketsByKey(keyed(windowByRun.getOrDefault(earlier.get(i).getId(), List.of()), caseRows)));
        }
        window.add(bucketsByKey(now));

        Set<String> keys = new LinkedHashSet<>(now.byKey().keySet());
        keys.addAll(before.byKey().keySet());
        Map<String, EvalCase> inRunVersion = rowsInVersion(run.getVersionId(), keys, caseRows);
        Map<String, EvalCase> inView = viewVersionId == null ? Map.of() : rowsInVersion(viewVersionId, keys, caseRows);

        List<EvalRunResult> shown = new ArrayList<>(now.byKey().values());
        shown.addAll(now.unpaired());
        // 사유는 이 run 쪽만 읽는다 — 이 run 에 없는 행만은 기준 쪽 사유가 그 행이 보일 수 있는 전부라 그 쪽을 읽는다.
        Set<Long> withDetail = shown.stream().map(EvalRunResult::getId).collect(Collectors.toSet());
        before.byKey().forEach((key, b) -> {
            if (!now.byKey().containsKey(key)) withDetail.add(b.getId());
        });
        before.unpaired().forEach(b -> withDetail.add(b.getId()));
        shown.addAll(before.byKey().values());
        shown.addAll(before.unpaired());
        Map<Long, EvalRunService.ComparisonText> texts = evalRunService.readComparisonTexts(shown, withDetail, REASON_MAX);

        // 결과에 질문이 남지 않은 행은 그 Eval Case 의 지금 질문으로 채운다 — 빈 칸이면 어느 질문인지 번호를 하나씩 눌러 봐야 안다.
        Map<String, EvalCase> askedBy = new HashMap<>();
        for (String key : keys) {
            EvalRunResult n = now.byKey().get(key);
            EvalRunResult b = before.byKey().get(key);
            if (storedQuestion(n, b, texts) != null) continue;
            EvalCase caseRow = inRunVersion.get(key) != null ? inRunVersion.get(key)
                    : inView.get(key) != null ? inView.get(key)
                    : caseRows.get((n != null ? n : b).getEvalCaseId());
            if (caseRow != null) askedBy.put(key, caseRow);
        }
        Map<String, String> caseQuestions = askedBy.isEmpty() ? Map.of() : textStoreService.readBatch(
                TextStoreEntityType.EVAL_CASE,
                askedBy.values().stream().map(t -> String.valueOf(t.getId())).distinct().toList(),
                EvalCrudService.FIELD_INPUT_QUESTION);

        List<EvalRunCaseComparisonDto.Row> rows = new ArrayList<>();
        for (String key : keys) {
            EvalRunResult n = now.byKey().get(key);
            EvalRunResult b = before.byKey().get(key);
            List<Bucket> recent = n == null ? List.of() : window.stream()
                    .map(m -> m.get(key))
                    .filter(x -> x != null && x != Bucket.NOT_JUDGED)
                    .toList();
            EvalCase inBase = b == null ? null : caseRows.get(b.getEvalCaseId());
            EvalCase asked = askedBy.get(key);
            String caseQuestion = asked == null ? null : caseQuestions.get(String.valueOf(asked.getId()));
            // run 의 version 에서 그 행이 사라졌으면(Branch 가 merge·close 되면 결과가 새 main 의 행으로 옮겨진다) 결과가 지금
            // 가리키는 행을 연다 — 지금 Branch 의 행으로 열면 그 run 을 돌린 Branch 에 서 있을 때만 열린다.
            EvalCase opened = inRunVersion.get(key) != null ? inRunVersion.get(key)
                    : caseRowOf(n, caseRows) != null ? caseRowOf(n, caseRows) : caseRowOf(b, caseRows);
            rows.add(row(inRunVersion.get(key), inView.get(key), inBase, opened, n, b, recent, texts, caseQuestion));
        }
        for (EvalRunResult n : now.unpaired()) {
            Bucket bucket = bucketOf(n);
            rows.add(row(null, null, null, null, n, null, bucket == Bucket.NOT_JUDGED ? List.of() : List.of(bucket),
                    texts, null));
        }
        for (EvalRunResult b : before.unpaired()) {
            rows.add(row(null, null, null, null, null, b, List.of(), texts, null));
        }
        rows.sort(Comparator.comparing(EvalRunCaseComparisonDto.Row::getDisplayNo,
                        Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(EvalRunCaseComparisonDto.Row::getViewDisplayNo,
                        Comparator.nullsLast(Comparator.naturalOrder())));

        return EvalRunCaseComparisonDto.builder()
                .runId(run.getId())
                .runVersionId(run.getVersionId())
                .baseRunId(resolvedBase)
                .baseVersionId(baseRunId == null ? baseVersionId : null)
                .flipWindow(FLIP_WINDOW)
                .rows(rows)
                .build();
    }

    private static EvalCase caseRowOf(EvalRunResult r, Map<Integer, EvalCase> caseRows) {
        return r == null ? null : caseRows.get(r.getEvalCaseId());
    }

    // 결과에 남은 질문 — 그 run 이 물은 문구라 Eval Case 의 지금 질문보다 앞선다.
    private static String storedQuestion(EvalRunResult now, EvalRunResult before,
                                         Map<Long, EvalRunService.ComparisonText> texts) {
        EvalRunService.ComparisonText nowText = now == null ? null : texts.get(now.getId());
        EvalRunService.ComparisonText beforeText = before == null ? null : texts.get(before.getId());
        return nowText != null && nowText.question() != null ? nowText.question()
                : beforeText != null ? beforeText.question() : null;
    }

    private EvalRunCaseComparisonDto.Row row(EvalCase inRun, EvalCase inView, EvalCase inBase, EvalCase opened,
                                             EvalRunResult now,
                                             EvalRunResult before, List<Bucket> recent,
                                             Map<Long, EvalRunService.ComparisonText> texts, String caseQuestion) {
        EvalRunService.ComparisonText nowText = now == null ? null : texts.get(now.getId());
        EvalRunService.ComparisonText beforeText = before == null ? null : texts.get(before.getId());
        String stored = storedQuestion(now, before, texts);
        String question = stored != null ? stored : caseQuestion;
        return EvalRunCaseComparisonDto.Row.builder()
                .evalCaseId(inRun == null ? null : inRun.getId())
                .displayNo(inRun == null ? null : inRun.getDisplayNo())
                .viewEvalCaseId(inView == null ? null : inView.getId())
                .viewDisplayNo(inView == null ? null : inView.getDisplayNo())
                .baseDisplayNo(inBase == null ? null : inBase.getDisplayNo())
                .openEvalCaseId(opened == null ? null : opened.getId())
                .openVersionId(opened == null ? null : opened.getVersionId())
                .openDisplayNo(opened == null ? null : opened.getDisplayNo())
                .question(question)
                .questionFromCase(stored == null && caseQuestion != null)
                .now(side(now, nowText, true))
                .before(side(before, beforeText, now == null))
                .change(Change.of(now == null ? null : bucketOf(now), before == null ? null : bucketOf(before)))
                .recentBuckets(recent)
                .flips(changesIn(recent) >= 2)
                .build();
    }

    private static EvalRunCaseComparisonDto.Side side(EvalRunResult r, EvalRunService.ComparisonText text,
                                                      boolean withDetail) {
        if (r == null) return null;
        EvalRunService.ComparisonText t = text != null ? text
                : new EvalRunService.ComparisonText(null, null, null, null, null, null, null, null, null);
        return EvalRunCaseComparisonDto.Side.builder()
                .resultId(r.getId())
                .runId(r.getRunId())
                .workflowId(r.getWorkflowId())
                .evalProfile(r.getEvalProfile())
                .bucket(bucketOf(r))
                .overallPassed(r.getOverallPassed())
                .resultPassed(r.getResultPassed())
                .resultVerdict(r.getResultVerdict())
                .verdictDetail(t.verdictDetail())
                .matchedGoldVariant(t.matchedGoldVariant())
                .matchedGoldReason(t.matchedGoldReason())
                .timePassed(r.getTimePassed())
                .trajectoryPassed(r.getTrajectoryPassed())
                .nl2sqlTimeMs(r.getNl2sqlTimeMs())
                .sqlExecTimeMs(r.getSqlExecTimeMs())
                .totalTimeMs(r.getTotalTimeMs())
                .totalToolCalls(r.getTotalToolCalls())
                .errorMessage(t.errorMessage())
                .resultFailReason(withDetail ? t.resultFailReason() : null)
                .timeFailReason(withDetail ? t.timeFailReason() : null)
                .trajectoryFailReason(withDetail ? t.trajectoryFailReason() : null)
                .turnCount(withDetail ? t.turnCount() : null)
                .build();
    }

    // 한 번 바뀐 것은 회귀·개선 후보이고, 갔다가 돌아온 것(두 번 이상)이 run 마다의 흔들림이다.
    private static int changesIn(List<Bucket> buckets) {
        int changes = 0;
        for (int i = 1; i < buckets.size(); i++) {
            if (buckets.get(i) != buckets.get(i - 1)) changes++;
        }
        return changes;
    }

    /**
     * 한 Eval Case 의 뒤집힘 — 화면(run 비교)과 같은 창이다: 맨 끝 version 의 가장 최근 완료 run 다섯 안에서 이 케이스의 판정이
     * 두 번 이상 바뀐 경우. 그 케이스 결과만 모아 마지막 다섯을 잡으면 케이스를 건너뛴 run 이 창을 늘려 옛 결과까지 닿는다.
     * 끝나지 않은 run(진행 중·중단)은 창에 들지 않는다.
     */
    @Transactional(readOnly = true)
    public boolean flipsOf(Integer evalCaseId) {
        List<EvalCaseHistoryEntryDto> history = caseHistory(evalCaseId, HISTORY_MAX);
        if (history.isEmpty()) return false;
        EvalRun latest = evalRunService.getRun(history.get(history.size() - 1).getRunId());
        List<EvalRun> window = latest.getVersionId() == null
                ? evalRunRepository.findByUniverseIdAndVersionIdIsNullAndStatusOrderByIdDesc(
                        latest.getUniverseId(), EvalRunStatus.COMPLETED, Limit.of(FLIP_WINDOW))
                : evalRunRepository.findByUniverseIdAndVersionIdAndStatusOrderByIdDesc(
                        latest.getUniverseId(), latest.getVersionId(), EvalRunStatus.COMPLETED, Limit.of(FLIP_WINDOW));
        return flipsIn(history, window.stream().map(EvalRun::getId).collect(Collectors.toSet()));
    }

    /**
     * 계약: {@code history} 는 {@link #caseHistory} 의 결과, 곧 오래된 것부터다. 창에 든 run 의 판정만 보고, 판정 없는 결과는
     * 건너뛴다.
     */
    public static boolean flipsIn(List<EvalCaseHistoryEntryDto> history, Set<Long> windowRunIds) {
        List<Bucket> recent = history.stream()
                .filter(e -> windowRunIds.contains(e.getRunId()))
                .map(EvalCaseHistoryEntryDto::getBucket)
                .filter(b -> b != null && b != Bucket.NOT_JUDGED)
                .toList();
        return changesIn(recent) >= 2;
    }

    // Branch 는 제자리에서 고쳐지므로 같은 version 의 run 들이 "같은 Semantic Layer 로 돌았다" 의 유일한 근사다.
    private List<EvalRun> earlierOnSameVersion(EvalRun run) {
        return run.getVersionId() == null
                ? evalRunRepository.findByUniverseIdAndVersionIdIsNullAndStatusAndIdLessThanOrderByIdDesc(
                        run.getUniverseId(), EvalRunStatus.COMPLETED, run.getId(), Limit.of(FLIP_WINDOW - 1))
                : evalRunRepository.findByUniverseIdAndVersionIdAndStatusAndIdLessThanOrderByIdDesc(
                        run.getUniverseId(), run.getVersionId(), EvalRunStatus.COMPLETED, run.getId(),
                        Limit.of(FLIP_WINDOW - 1));
    }

    // ── 두 run 사이에 바뀐 설정 ──

    /**
     * 계약: 기준은 {@link #compareCases} 와 같은 순서 — {@code baseRunId} → {@code baseVersionId} → 직전 완료 run. 기준이
     * run 이면 그 run 이 돌던 때의 설정과, version 이면 그 version 의 지금 설정과 견준다. 설정이 남아 있지 않은 쪽이 있으면
     * 비교하지 않고 어느 쪽인지 밝힌다 — 비어 있다고 "바뀐 것 없음" 으로 읽히면 안 된다.
     */
    @Transactional(readOnly = true)
    public EvalRunSettingsDiffDto settingsDiff(Long runId, Long baseRunId, Long baseVersionId) {
        EvalRun run = evalRunService.getRun(runId);
        EvalRun baseRun = null;
        Long fromVersion = null;
        if (baseRunId != null) {
            baseRun = evalRunService.getRun(baseRunId);
        } else if (baseVersionId != null) {
            fromVersion = baseVersionId;
        } else {
            Long previous = evalRunService.findPreviousCompletedRunId(run.getUniverseId(), run.getVersionId(), run.getId());
            baseRun = previous == null ? null : evalRunService.getRun(previous);
        }
        Optional<Long> toVersion = runSettingsSnapshotService.settingsVersionOf(runId);
        // 어디서 돌았는지는 기록이 없는 run 에도 읽히는 만큼 싣는다 — 기록이 없다는 답이 어느 run 인지 말해 주게.
        EvalRunSettingsDiffDto.EvalRunSettingsDiffDtoBuilder out = EvalRunSettingsDiffDto.builder()
                .runId(runId).baseRunId(baseRun == null ? null : baseRun.getId())
                .baseVersionId(baseRunId == null ? baseVersionId : null)
                .runOrigin(runOriginService.originOfRun(run, toVersion));
        Optional<Long> baseSettings = baseRun == null ? Optional.empty()
                : runSettingsSnapshotService.settingsVersionOf(baseRun.getId());
        if (baseRun != null) {
            out.baseOrigin(runOriginService.originOfRun(baseRun, baseSettings));
        } else if (fromVersion != null) {
            out.baseOrigin(runOriginService.originOfVersion(fromVersion));
        }
        if (toVersion.isEmpty()) {
            return out.status(EvalRunSettingsDiffDto.Status.NO_RECORD_RUN).build();
        }
        if (baseRun != null) {
            if (baseSettings.isEmpty()) {
                return out.status(EvalRunSettingsDiffDto.Status.NO_RECORD_BASE).build();
            }
            fromVersion = baseSettings.get();
        }
        if (fromVersion == null) {
            return out.status(EvalRunSettingsDiffDto.Status.NO_BASE).build();
        }
        return out.status(EvalRunSettingsDiffDto.Status.AVAILABLE)
                .fromVersionId(fromVersion).toVersionId(toVersion.get())
                .diff(slVersionDiffService.diffVersions(fromVersion, toVersion.get())).build();
    }

    // ── 한 Eval Case 의 판정 이력 ──

    /** 오래된 것부터. 이 Eval Case 의 version 과 그 version 사슬의 run 만 — 형제 Branch 의 run 은 빠진다. */
    @Transactional(readOnly = true)
    public List<EvalCaseHistoryEntryDto> caseHistory(Integer evalCaseId, int limit) {
        EvalCase evalCase = evalCaseRepository.findById(evalCaseId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND, "Eval Case not found: " + evalCaseId));
        int n = Math.min(Math.max(limit, 1), HISTORY_MAX);
        Long version = evalCase.getVersionId();
        Set<Long> lineage = new HashSet<>();
        if (version != null) {
            lineage.add(version);
            lineage.addAll(evalRunService.ancestorsOf(evalCase.getUniverseId(), version));
        }

        List<Integer> rowIds = evalCaseVersionService.sameCaseRowIds(evalCaseId);
        List<EvalRunResult> results = new ArrayList<>();
        for (List<Integer> chunk : Lists.partition(rowIds, CHUNK)) {
            results.addAll(evalRunResultRepository.findByEvalCaseIdInOrderByIdAsc(chunk));
        }
        Map<Long, EvalRun> runs = runsById(results.stream().map(EvalRunResult::getRunId).collect(Collectors.toSet()));
        List<EvalRunResult> picked = results.stream()
                .filter(r -> {
                    EvalRun run = runs.get(r.getRunId());
                    if (run == null) return false;
                    return version == null ? run.getVersionId() == null : lineage.contains(run.getVersionId());
                })
                .sorted(Comparator.comparing(EvalRunResult::getId).reversed())
                .limit(n)
                .sorted(Comparator.comparing(EvalRunResult::getId))
                .toList();

        Map<Long, LayerVersion> versions = new HashMap<>();
        Set<Long> versionIds = picked.stream().map(r -> runs.get(r.getRunId()).getVersionId())
                .filter(Objects::nonNull).collect(Collectors.toSet());
        if (!versionIds.isEmpty()) {
            layerVersionRepository.findAllById(versionIds).forEach(v -> versions.put(v.getVersionId(), v));
        }
        Map<Long, EvalRunService.ComparisonText> texts = evalRunService.readComparisonTexts(picked, Set.of(), REASON_MAX);

        List<EvalCaseHistoryEntryDto> out = new ArrayList<>();
        for (EvalRunResult r : picked) {
            EvalRun run = runs.get(r.getRunId());
            LayerVersion v = run.getVersionId() == null ? null : versions.get(run.getVersionId());
            EvalRunService.ComparisonText t = texts.get(r.getId());
            out.add(EvalCaseHistoryEntryDto.builder()
                    .runId(run.getId())
                    .runStartedAt(run.getStartedAt())
                    .runStatus(run.getStatus())
                    .versionId(run.getVersionId())
                    // version 미지정 run 은 main 매핑 — 이력 목록과 같은 표기.
                    .branchName(run.getVersionId() == null ? LayerVersion.MAIN_BRANCH_NAME
                            : v == null ? null : v.getBranchName())
                    .versionNumber(v == null ? null : v.getVersion())
                    .resultId(r.getId())
                    .workflowId(r.getWorkflowId())
                    .bucket(bucketOf(r))
                    .overallPassed(r.getOverallPassed())
                    .resultVerdict(r.getResultVerdict())
                    .verdictDetail(t == null ? null : t.verdictDetail())
                    .timePassed(r.getTimePassed())
                    .trajectoryPassed(r.getTrajectoryPassed())
                    .build());
        }
        return out;
    }

    // ── 짝짓기 ──

    /** 한 쪽의 결과를 case 마다 하나로(둘이면 나중 것). 짝지을 Eval Case 행이 없는 결과는 {@code unpaired}. */
    private record Keyed(Map<String, EvalRunResult> byKey, List<EvalRunResult> unpaired) {}

    private static Keyed keyed(Collection<EvalRunResult> rows, Map<Integer, EvalCase> caseRows) {
        Map<String, EvalRunResult> byKey = new HashMap<>();
        List<EvalRunResult> unpaired = new ArrayList<>();
        for (EvalRunResult r : rows) {
            EvalCase caseRow = r.getEvalCaseId() == null ? null : caseRows.get(r.getEvalCaseId());
            if (caseRow == null) {
                unpaired.add(r);
                continue;
            }
            byKey.merge(keyOf(caseRow), r, (a, b) -> a.getId() >= b.getId() ? a : b);
        }
        return new Keyed(byKey, unpaired);
    }

    private static String keyOf(EvalCase row) {
        return row.getCaseKey() != null ? row.getCaseKey() : ROW_KEY + row.getId();
    }

    // keyed 와 같은 짝 — 같은 case 둘이면 나중 것. 짝지을 Eval Case 행이 없는 결과는 쿼리가 이미 뺐다.
    private static Map<String, RunCaseVerdict> verdictsByKey(Collection<RunCaseVerdict> rows) {
        Map<String, RunCaseVerdict> out = new HashMap<>();
        for (RunCaseVerdict v : rows) {
            String key = v.getCaseKey() != null ? v.getCaseKey() : ROW_KEY + v.getEvalCaseId();
            out.merge(key, v, (a, b) -> a.getId() >= b.getId() ? a : b);
        }
        return out;
    }

    private static String caseSetDigest(Collection<RunCaseVerdict> rows) {
        if (rows.isEmpty()) {
            return null;
        }
        return Hashes.sha256Hex(verdictsByKey(rows).keySet().stream().sorted().collect(Collectors.joining("\n")), 8);
    }

    private static Map<String, Bucket> bucketsByKey(Keyed keyed) {
        Map<String, Bucket> out = new HashMap<>();
        keyed.byKey().forEach((key, r) -> out.put(key, bucketOf(r)));
        return out;
    }

    private static Bucket bucketOf(EvalRunResult r) {
        return Bucket.of(r.getOverallPassed(), r.getResultVerdict(), r.getTimePassed(), r.getTrajectoryPassed());
    }

    private static Bucket bucketOf(RunCaseVerdict v) {
        return Bucket.of(v.getOverallPassed(), v.getResultVerdict(), v.getTimePassed(), v.getTrajectoryPassed());
    }

    /** {@code keys} 의 Eval Case 가 {@code versionId} 에 둔 행. 그 version 에 없으면 빠진다. */
    private Map<String, EvalCase> rowsInVersion(Long versionId, Collection<String> keys, Map<Integer, EvalCase> known) {
        Map<String, EvalCase> out = new HashMap<>();
        for (EvalCase t : known.values()) {
            String key = keyOf(t);
            if (Objects.equals(t.getVersionId(), versionId) && keys.contains(key)) out.put(key, t);
        }
        if (versionId == null) return out;
        List<String> missing = keys.stream().filter(k -> !out.containsKey(k) && !k.startsWith(ROW_KEY)).toList();
        Lists.partition(missing, CHUNK).forEach(chunk ->
                evalCaseRepository.findByVersionIdAndCaseKeyIn(versionId, chunk).forEach(t -> out.put(t.getCaseKey(), t)));
        return out;
    }

    private Map<Integer, EvalCase> caseRowsOf(Collection<EvalRunResult> rows) {
        List<Integer> ids = rows.stream().map(EvalRunResult::getEvalCaseId).filter(Objects::nonNull).distinct().toList();
        Map<Integer, EvalCase> out = new HashMap<>();
        Lists.partition(ids, CHUNK).forEach(chunk -> evalCaseRepository.findAllById(chunk)
                .forEach(t -> out.put(t.getId(), t)));
        return out;
    }

    private List<EvalRunResult> resultsOf(Collection<Long> runIds) {
        List<EvalRunResult> out = new ArrayList<>();
        for (List<Long> chunk : Lists.partition(new ArrayList<>(runIds), CHUNK)) {
            out.addAll(evalRunResultRepository.findByRunIdIn(chunk));
        }
        return out;
    }

    private Map<Long, EvalRun> runsById(Collection<Long> runIds) {
        Map<Long, EvalRun> out = new HashMap<>();
        Lists.partition(new ArrayList<>(runIds), CHUNK).forEach(chunk -> evalRunRepository.findAllById(chunk)
                .forEach(r -> out.put(r.getId(), r)));
        return out;
    }
}
