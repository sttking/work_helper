package com.daquv.quvi.service.eval;

import com.daquv.quvi.dto.eval.EvalRunCaseComparisonDto.Bucket;
import com.daquv.quvi.entity.EvalCase;
import com.daquv.quvi.entity.EvalRun;
import com.daquv.quvi.entity.EvalRunResult;
import com.daquv.quvi.entity.EvalRunStatus;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.repository.EvalRunRepository;
import com.daquv.quvi.repository.EvalRunResultRepository;
import com.daquv.quvi.service.agent.NodeOverrideChoices;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * 단계 판정 — 한 Effort Preset 으로 돈 run 이 그 단계와 그 아래 단계를 Pass 단계로 정한 Eval Case 를 모두 통과했는가.
 *
 * <p>판정은 누적이다: 보통 run 은 생각 안 함·낮음·보통 Eval Case 를 통과해야 하고, 높음 Eval Case 는 참고로만 센다. Pass 단계를
 * 정하지 않은 Eval Case 와 단계 없이 돈 run 은 판정에 들지 않는다. 케이스의 Pass 단계는 지금 저장된 값을 읽는다.
 */
@Service
@RequiredArgsConstructor
public class EffortPresetVerdictService {

    private final EvalRunRepository evalRunRepository;
    private final EvalRunResultRepository evalRunResultRepository;
    private final EvalCaseRepository evalCaseRepository;
    private final EvalRunService evalRunService;

    public enum Verdict {
        /** 판정에 드는 Eval Case 를 모두 통과했다. */
        PASS,
        /** 실패는 없지만 Grain·Range·Undecidable 처럼 사람이 볼 것이 남았다. */
        REVIEW,
        /** 판정에 드는 Eval Case 가 하나라도 Fail·판정 없음이다. */
        FAIL,
        /** 판정에 드는 Eval Case 가 이 run 에 없다. */
        NO_CASES
    }

    /** 한 Pass 단계의 Eval Case 들 — 번호는 그 run 이 돈 version 의 표시 번호다. */
    public record LevelCount(int total, int passed, List<Integer> notPassed, List<Integer> toReview) {
    }

    /**
     * @param byLevel Pass 단계마다의 집계 — run 의 단계보다 높은 단계도 실린다(참고). 판정에 드는 것은 {@code judged} 다
     * @param judged  판정에 드는 Pass 단계 — 생각 안 함부터 run 의 단계까지
     */
    public record PresetRow(String preset, Long runId, LocalDateTime startedAt, Map<String, LevelCount> byLevel,
                            List<String> judged, Long avgTimeMs, Verdict verdict) {
    }

    /** @param runPreset 기준 run 이 돈 단계. 단계 없이 돈 run 이면 null */
    public record Table(Long runId, String runPreset, List<PresetRow> rows) {
    }

    /** 한 run 의 단계 판정. 단계 없이 돈 run 이면 null. */
    @Transactional(readOnly = true)
    public PresetRow ofRun(Long runId, String preset) {
        if (preset == null || !NodeOverrideChoices.EFFORT_PRESETS.contains(preset)) {
            return null;
        }
        EvalRun run = evalRunRepository.findById(runId).orElse(null);
        if (run == null) {
            return null;
        }
        return row(run, preset);
    }

    /**
     * 기준 run 이 돈 version 에서 단계마다 가장 최근 완료 run 의 판정. 그 단계로 완료된 run 이 없으면 {@code runId} 가 null 인
     * 줄이다.
     */
    @Transactional(readOnly = true)
    public Table tableFor(Long runId) {
        EvalRun base = evalRunService.getRun(runId);
        String basePreset = evalRunService.effortPresetOf(runId);
        List<PresetRow> rows = new ArrayList<>();
        for (String preset : NodeOverrideChoices.EFFORT_PRESETS) {
            // 기준 run 도 자기 단계의 줄을 차지하지 않는다 — 돌고 있는·중단된 run 은 판정이 안 선 케이스를 Fail 로 세고,
            // 옛 run 이면 그 단계의 더 최근 완료 run 을 가린다.
            EvalRun latest = latestOn(base, preset);
            rows.add(latest == null
                    ? new PresetRow(preset, null, null, Map.of(), judgedUpTo(preset), null, null)
                    : row(latest, preset));
        }
        return new Table(runId, basePreset, rows);
    }

    private EvalRun latestOn(EvalRun base, String preset) {
        return (base.getVersionId() == null
                ? evalRunRepository.findFirstByUniverseIdAndVersionIdIsNullAndStatusAndEffortPresetOrderByIdDesc(
                        base.getUniverseId(), EvalRunStatus.COMPLETED, preset)
                : evalRunRepository.findFirstByUniverseIdAndVersionIdAndStatusAndEffortPresetOrderByIdDesc(
                        base.getUniverseId(), base.getVersionId(), EvalRunStatus.COMPLETED, preset))
                .orElse(null);
    }

    private PresetRow row(EvalRun run, String preset) {
        List<EvalRunResult> results = evalRunResultRepository.findByRunIdOrderByIdAsc(run.getId());
        List<Integer> ids = results.stream().map(EvalRunResult::getEvalCaseId).filter(Objects::nonNull).distinct().toList();
        List<EvalCase> cases = evalCaseRepository.findAllById(ids);
        Map<Integer, String> levels = new HashMap<>();
        cases.forEach(t -> levels.put(t.getId(), EvalCrudService.passLevelOf(t.getPassLevel())));
        Map<Integer, Integer> displayNo = cases.stream()
                .filter(t -> t.getDisplayNo() != null)
                .collect(Collectors.toMap(EvalCase::getId, EvalCase::getDisplayNo, (a, b) -> a));

        Map<String, int[]> counts = new LinkedHashMap<>();
        Map<String, List<Integer>> notPassed = new LinkedHashMap<>();
        Map<String, List<Integer>> toReview = new LinkedHashMap<>();
        long timeSum = 0;
        int timed = 0;
        for (EvalRunResult r : results) {
            if (r.getTotalTimeMs() != null) {
                timeSum += r.getTotalTimeMs();
                timed++;
            }
            String level = r.getEvalCaseId() == null ? null : levels.get(r.getEvalCaseId());
            if (level == null) {
                continue;
            }
            int[] c = counts.computeIfAbsent(level, k -> new int[2]);
            c[0]++;
            Integer no = displayNo.getOrDefault(r.getEvalCaseId(), r.getEvalCaseId());
            Bucket bucket = Bucket.of(r.getOverallPassed(), r.getResultVerdict(), r.getTimePassed(), r.getTrajectoryPassed());
            switch (bucket) {
                case PASS -> c[1]++;
                case GRAIN, RANGE, UNDECIDABLE -> toReview.computeIfAbsent(level, k -> new ArrayList<>()).add(no);
                default -> notPassed.computeIfAbsent(level, k -> new ArrayList<>()).add(no);
            }
        }
        Map<String, LevelCount> byLevel = new LinkedHashMap<>();
        for (String level : NodeOverrideChoices.EFFORT_PRESETS) {
            int[] c = counts.get(level);
            if (c != null) {
                byLevel.put(level, new LevelCount(c[0], c[1], notPassed.getOrDefault(level, List.of()),
                        toReview.getOrDefault(level, List.of())));
            }
        }
        List<String> judged = judgedUpTo(preset);
        return new PresetRow(preset, run.getId(), run.getStartedAt(), byLevel, judged,
                timed == 0 ? null : timeSum / timed, verdictOf(byLevel, judged));
    }

    static Verdict verdictOf(Map<String, LevelCount> byLevel, List<String> judged) {
        boolean any = false;
        boolean review = false;
        for (String level : judged) {
            LevelCount c = byLevel.get(level);
            if (c == null || c.total() == 0) continue;
            any = true;
            if (!c.notPassed().isEmpty()) return Verdict.FAIL;
            if (!c.toReview().isEmpty()) review = true;
        }
        if (!any) return Verdict.NO_CASES;
        return review ? Verdict.REVIEW : Verdict.PASS;
    }

    /** 그 단계 run 이 판정하는 Pass 단계 — 생각 안 함부터 그 단계까지. */
    static List<String> judgedUpTo(String preset) {
        List<String> all = NodeOverrideChoices.EFFORT_PRESETS;
        int i = all.indexOf(preset);
        return i < 0 ? List.of() : all.subList(0, i + 1);
    }
}
