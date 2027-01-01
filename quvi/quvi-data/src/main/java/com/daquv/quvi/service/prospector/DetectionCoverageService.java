package com.daquv.quvi.service.prospector;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

import com.daquv.quvi.dto.prospector.ProspectorReads.Record;
import com.daquv.quvi.dto.prospector.ProspectorReads.Result;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowType;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.anomaly.AnomalyRules;
import com.daquv.quvi.service.anomaly.AnomalyRulesStore;
import com.daquv.quvi.service.anomaly.DetectionReadPlan;
import com.daquv.quvi.service.anomaly.DetectionReadProgress;

import lombok.RequiredArgsConstructor;

/**
 * Detection 읽기가 최근 하루 동안 사람 turn 을 얼마나 읽었는가 — "점검했다" 를 보이는 숫자로 만든다. 부르지 않은 읽기(신고 없음)도 읽은
 * 것으로 세므로, 읽기 기록이 없는 turn 만 '대기' 다. 읽기가 앞으로도 읽지 않을 turn(읽은 자리 앞, 읽기가 꺼진 동안)은 대기가 아니다.
 */
@Service
@RequiredArgsConstructor
public class DetectionCoverageService {

    static final int SCAN_CAP = 10_000;

    private final WorkflowRepository workflowRepository;
    private final ProspectorReadRecords readRecords;
    private final AnomalyRulesStore rulesStore;
    private final DetectionReadProgress detectionProgress;

    /**
     * @param turns    최근 하루에 끝난 사람 turn(제외 대상은 뺀다)
     * @param waiting  읽을 차례인데 아직 Detection 읽기 기록이 없는 turn
     * @param reported 그 읽기가 Detection 을 세운 수
     * @param capped   스캔 상한에 걸려 일부만 센 것이다
     */
    public record Coverage(boolean watchOn, boolean reviewOn, long turns, long read, long failed, long skipped, long waiting,
                           long reported, boolean capped) {}

    public Coverage coverage(Long universeId, LocalDateTime now) {
        AnomalyRules rules = rulesStore.loadEffective(universeId);
        LocalDateTime since = now.minusHours(24);
        // 제외 대상도 조회에서 뺀다 — 읽은 뒤에 거르면 제외된 계정의 turn 이 상한을 채운다.
        List<String> excluded = rules.excludedUserKeys();
        PageRequest page = PageRequest.of(0, SCAN_CAP + 1);
        List<Workflow> turns = excluded.isEmpty()
                ? workflowRepository.findRecentTopLevelUserTurnsEndedAfter(
                        universeId, WorkflowType.USER_QUESTION, DetectionReadPlan.READ_STATUSES, since, page)
                : workflowRepository.findRecentTopLevelUserTurnsEndedAfterExcluding(
                        universeId, WorkflowType.USER_QUESTION, DetectionReadPlan.READ_STATUSES, since, excluded, page);
        boolean capped = turns.size() > SCAN_CAP;
        if (capped) turns = turns.subList(0, SCAN_CAP);
        // 기록은 센 turn 의 실행 행에서 id 로 집는다 — Universe 의 실행 행 전체에서 상한까지 집으면 Suggestion 몫의 행이 상한을 채워
        // Detection 몫의 읽기가 세지 않은 채 빠진다.
        Map<String, Record> records = readRecords.detectionRecords(
                turns.stream().map(Workflow::getWorkflowId).collect(Collectors.toSet()));
        Set<String> done = records.keySet().stream().map(ProspectorReadRecords::sourceOf).collect(Collectors.toSet());
        long read = 0, failed = 0, skipped = 0, reported = 0;
        for (Record r : records.values()) {
            if (r.result() == Result.READ) read++;
            else if (r.result() == Result.FAILED) failed++;
            else if (r.result() == Result.SKIPPED) skipped++;
            if (r.anomalies() != null) reported += r.anomalies();
        }
        return new Coverage(rules.isEnabled(), rules.readsTurns(), turns.size(), read, failed, skipped,
                waiting(universeId, rules, turns, done), reported, capped);
    }

    // 읽기가 켜진 뒤 읽은 자리 뒤에 끝난 turn 만 읽을 차례다 — 그 앞의 turn 은 읽기 기록이 없어도 앞으로 읽지 않으므로 세면
    // 하루 동안 줄지 않는 대기가 된다. 읽은 자리는 읽지 못한 가장 이른 turn 바로 앞에 서므로 읽을 차례인 turn 은 빠지지 않는다.
    private long waiting(Long universeId, AnomalyRules rules, List<Workflow> turns, Set<String> done) {
        if (!rules.readsTurns()) return 0;
        LocalDateTime stored = detectionProgress.cursor(universeId);
        if (stored == null) return 0;
        LocalDateTime from = DetectionReadPlan.readFrom(stored, rules, ZoneId.systemDefault());
        return turns.stream()
                .filter(w -> !done.contains(w.getWorkflowId()))
                .filter(w -> w.getWorkflowEnd() != null && w.getWorkflowEnd().isAfter(from))
                .count();
    }
}
