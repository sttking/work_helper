package com.daquv.quvi.service.anomaly;

import com.daquv.quvi.entity.AnomalyDetectedBy;
import com.daquv.quvi.entity.AnomalyReviewReason;
import com.daquv.quvi.entity.AnomalyRuleType;
import com.daquv.quvi.entity.AnomalySeverity;
import com.daquv.quvi.entity.Detection;
import com.daquv.quvi.entity.DetectionStatus;
import com.daquv.quvi.entity.WorkflowType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.DetectionRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.prospector.DetectionCoverageService;
import com.daquv.quvi.util.ProductZone;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 비정상 조회 대시보드의 읽기와 Detection 상태·규칙 저장 — 전부 호출자가 선 Universe 안에서만. */
@Service
public class DetectionService {

    public static final int MAX_RANGE_DAYS = 92;
    public static final int MAX_DETECTION_ROWS = 500;
    static final int TOP_USERS = 15;

    private final DetectionRepository detectionRepository;
    private final WorkflowRepository workflowRepository;
    private final AnomalyRulesStore rulesStore;
    private final AnomalyFloorStore floorStore;
    private final SettingService settingService;
    private final DetectionCoverageService coverageService;
    private final ExecuteSqlReads executeSqlReads;
    private final Clock clock;

    @Autowired
    public DetectionService(DetectionRepository detectionRepository, WorkflowRepository workflowRepository,
                            AnomalyRulesStore rulesStore, AnomalyFloorStore floorStore, SettingService settingService,
                            DetectionCoverageService coverageService, ExecuteSqlReads executeSqlReads) {
        this(detectionRepository, workflowRepository, rulesStore, floorStore, settingService, coverageService,
                executeSqlReads, Clock.system(ProductZone.ZONE));
    }

    DetectionService(DetectionRepository detectionRepository, WorkflowRepository workflowRepository,
                     AnomalyRulesStore rulesStore, AnomalyFloorStore floorStore, SettingService settingService,
                     DetectionCoverageService coverageService, ExecuteSqlReads executeSqlReads, Clock clock) {
        this.detectionRepository = detectionRepository;
        this.workflowRepository = workflowRepository;
        this.rulesStore = rulesStore;
        this.floorStore = floorStore;
        this.settingService = settingService;
        this.coverageService = coverageService;
        this.executeSqlReads = executeSqlReads;
        this.clock = clock;
    }

    /**
     * @param perUser 질의 수 내림차순 상위 — {@code flagged} 는 그 기간에 과도한 조회로 걸린 사용자
     * @param detectionTotal 조건에 든 Detection 의 전체 수 — {@code detections} 는 그 가운데 가장 최근 일부(상한 MAX_DETECTION_ROWS)
     */
    public record Dashboard(Summary summary, int[][] heatmap, List<UserCount> perUser, List<DetectionRow> detections,
                            long detectionTotal, AnomalyRules rules, AnomalyFloor floor) {
    }

    /** @param detected 오탐 처리한 것을 뺀 탐지 수 */
    public record Summary(long detected, long open, long totalQueries, long targetUsers, long falsePositive) {
    }

    public record UserCount(String userId, long queries, boolean flagged) {
    }

    public record DetectionRow(Long id, LocalDateTime occurredAt, String userId, AnomalyRuleType type, String reason,
                               AnomalySeverity severity, DetectionStatus status, String reviewedBy,
                               LocalDateTime reviewedAt, String workflowId, String sessionId, AnomalyDetectedBy detectedBy,
                               AnomalyReviewReason reasonCode) {
        static DetectionRow of(Detection a) {
            return new DetectionRow(a.getDetectionId(), a.getOccurredAt(), a.getUserId(), a.getRuleType(), a.getReason(),
                    a.getSeverity(), a.getStatus(), a.getReviewedBy(), a.getReviewedAt(), a.getWorkflowId(), a.getSessionId(),
                    a.getDetectedBy(), a.getReasonCode());
        }
    }

    public Dashboard dashboard(String operatorId, LocalDate from, LocalDate to, String userFilter, AnomalyRuleType type) {
        Long universeId = universeOf(operatorId);
        LocalDate end = to == null ? LocalDate.now(clock) : to;
        LocalDate start = from == null ? end.minusDays(6) : from;
        if (start.isAfter(end) || start.plusDays(MAX_RANGE_DAYS).isBefore(end)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "기간은 " + MAX_RANGE_DAYS + "일 이내여야 합니다.");
        }
        String user = userFilter == null || userFilter.isBlank() ? null : userFilter.strip();
        LocalDateTime rangeStart = start.atStartOfDay();
        LocalDateTime rangeEnd = end.plusDays(1).atStartOfDay();

        // 사용자·유형은 조회 안에서 거른다 — 쪽(상한)을 자른 뒤에 거르면 기간이 길 때 오래된 일치가 조용히 빠진다.
        PageRequest page = PageRequest.of(0, MAX_DETECTION_ROWS);
        List<Detection> detections = user != null && type != null
                ? detectionRepository.inRangeByUserAndType(universeId, rangeStart, rangeEnd, user, type, page)
                : user != null ? detectionRepository.inRangeByUser(universeId, rangeStart, rangeEnd, user, page)
                : type != null ? detectionRepository.inRangeByType(universeId, rangeStart, rangeEnd, type, page)
                : detectionRepository.inRange(universeId, rangeStart, rangeEnd, page);
        // 요약은 표의 상한과 무관하게 DB 에서 센다 — 표에 실린 행으로 세면 상한에 닿은 기간의 요약이 전체인 양 낮게 나온다.
        List<Object[]> counts = user != null && type != null
                ? detectionRepository.countInRangeByUserAndType(universeId, rangeStart, rangeEnd, user, type)
                : user != null ? detectionRepository.countInRangeByUser(universeId, rangeStart, rangeEnd, user)
                : type != null ? detectionRepository.countInRangeByType(universeId, rangeStart, rangeEnd, type)
                : detectionRepository.countInRange(universeId, rangeStart, rangeEnd);

        // 질의 수는 DB 에서 센다 — turn 행을 읽어 세면 상한에 닿은 기간의 가장 최근 turn 이 조용히 빠지고, 사용자 거름도 잘린 목록에 걸린다.
        ZoneId serverZone = ZoneId.systemDefault();
        LocalDateTime since = ProductZone.toServerClock(rangeStart, serverZone);
        LocalDateTime until = ProductZone.toServerClock(rangeEnd, serverZone);
        // 규칙 점검처럼 두 입력을 더한다 — turn 과, 데이터 표면이 받은 읽기 ExecuteSql. 둘은 겹치지 않는다.
        List<Object[]> byHour = new ArrayList<>(workflowRepository.countUserTurnsByHour(universeId, since, until,
                WorkflowType.USER_QUESTION, user));
        byHour.addAll(executeSqlReads.countByHour(universeId, since, until, user));
        int[][] heatmap = new int[7][24];
        for (Object[] r : byHour) {
            // 묶음의 년·월·일·시는 이미 KST 다(DB 에 KST 벽시계로 적힌다). 행은 월요일부터.
            DayOfWeek day = LocalDate.of(intOf(r[0]), intOf(r[1]), intOf(r[2])).getDayOfWeek();
            heatmap[day.getValue() - DayOfWeek.MONDAY.getValue()][intOf(r[3])] += intOf(r[4]);
        }
        List<Object[]> byUser = new ArrayList<>(workflowRepository.countUserTurnsByUser(universeId, since, until,
                WorkflowType.USER_QUESTION, user));
        byUser.addAll(executeSqlReads.countByUser(universeId, since, until, user));
        Map<String, Long> perUser = new LinkedHashMap<>();
        long total = 0;
        for (Object[] r : byUser) {
            long n = ((Number) r[1]).longValue();
            perUser.merge((String) r[0], n, Long::sum);
            total += n;
        }
        Set<String> flagged = new HashSet<>();
        Set<String> detectedUsers = new HashSet<>();
        long detectionTotal = 0;
        long falsePositive = 0;
        long open = 0;
        for (Object[] r : counts) {
            String userId = (String) r[0];
            DetectionStatus status = (DetectionStatus) r[2];
            long n = ((Number) r[3]).longValue();
            detectionTotal += n;
            detectedUsers.add(userId);
            if (status == DetectionStatus.FALSE_POSITIVE) falsePositive += n;
            if (status == DetectionStatus.OPEN) open += n;
            if (r[1] == AnomalyRuleType.EXCESSIVE && status != DetectionStatus.FALSE_POSITIVE) flagged.add(userId);
        }
        List<UserCount> users = new ArrayList<>();
        perUser.forEach((id, n) -> users.add(new UserCount(id, n, flagged.contains(id))));
        users.sort(Comparator.comparingLong(UserCount::queries).reversed());

        Summary summary = new Summary(detectionTotal - falsePositive, open, total, detectedUsers.size(), falsePositive);
        List<DetectionRow> rows = detections.stream().map(DetectionRow::of).toList();
        return new Dashboard(summary, heatmap, users.stream().limit(TOP_USERS).toList(), rows, detectionTotal,
                rulesStore.loadEffective(universeId), floorStore.load());
    }

    public record OpenCount(boolean enabled, long open) {
    }

    /**
     * 화면 배지 — 이 운영자가 처리할 수 있는, 아직 아무도 보지 않은 탐지 수. 자기 조회에 걸린 것은 세지 않는다(처리하지 못하는 것을 세면
     * 끌 수 없는 신호가 된다). Anomaly Watch 가 꺼진 Universe 는 남아 있는 탐지가 있어도 0 이다 — 꺼 둔 기능에서 신호가 나오면 고장으로 읽힌다.
     */
    public OpenCount openCount(String operatorId) {
        Long universeId = universeOf(operatorId);
        AnomalyRules stored = rulesStore.load(universeId);
        // 읽지 못한 규칙은 끈 것이 아니다 — 기다리는 OPEN Detection 을 0 으로 감추지 않는다.
        if (!stored.isEnabled() && !stored.isUnreadable()) return new OpenCount(false, 0);
        return new OpenCount(true,
                detectionRepository.countByUniverseIdAndStatusAndUserIdNot(universeId, DetectionStatus.OPEN, operatorId));
    }

    /** 호출자가 선 Universe 의 Detection 하나 — 없거나 다른 Universe 의 것이면 NOT_FOUND. */
    public DetectionRow detection(String operatorId, Long detectionId) {
        return DetectionRow.of(owned(universeOf(operatorId), detectionId));
    }

    public DetectionRow review(String operatorId, Long detectionId, DetectionStatus status) {
        Detection detection = owned(universeOf(operatorId), detectionId);
        // 자기 조회에 걸린 탐지는 자기가 처리하지 못한다 — 감시받는 사람이 자기 탐지를 오탐으로 지우는 길을 막는다.
        if (operatorId.equals(detection.getUserId())) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED, "자기 조회에 걸린 Detection 은 다른 운영자가 처리해야 합니다.");
        }
        detection.setStatus(status);
        if (status == DetectionStatus.OPEN) {
            // 되돌리면 본 사람의 흔적도 거둔다 — 아무도 안 본 상태와 같아야 한다.
            detection.setReviewedBy(null);
            detection.setReviewedAt(null);
        } else {
            detection.setReviewedBy(operatorId);
            detection.setReviewedAt(LocalDateTime.now(clock));
        }
        return DetectionRow.of(detectionRepository.save(detection));
    }

    public AnomalyRules saveRules(String operatorId, AnomalyRules request) {
        Long universeId = universeOf(operatorId);
        // normalize 는 상한을 넘는 제외 대상을 말없이 자르므로 접기 전에 센다 — 저장이 성공한 것처럼 보이고 계정이 빠지면 안 된다.
        if (request.distinctExclusionCount() > AnomalyRules.MAX_EXCLUSIONS) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "제외 대상은 최대 " + AnomalyRules.MAX_EXCLUSIONS + "개입니다.");
        }
        if (request.longestExclusionReason() > AnomalyRules.MAX_EXCLUSION_REASON) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "제외 사유는 최대 " + AnomalyRules.MAX_EXCLUSION_REASON + "자입니다.");
        }
        request.normalize();
        AnomalyRules previous = rulesStore.load(universeId);
        // 읽지 못한 값을 화면이 보여 준 기본값으로 덮어쓰면 저장돼 있던 기준값·제외 대상·등록자 기록이 사라진다.
        if (previous.isUnreadable()) {
            throw new BusinessException(HttpStatus.CONFLICT,
                    "저장된 Anomaly Watch 규칙을 읽지 못해 아무것도 저장하지 않았습니다. 잠시 뒤 다시 시도해 주세요.");
        }
        LocalDateTime now = LocalDateTime.now(clock);
        request.stampExclusions(previous, operatorId, now);
        // 자기 계정을 스스로 제외 대상에 올리지 못한다 — 자기 탐지를 처리하지 못하게 한 것(review)을 탐지가 아예 서지 않게 하는 길로
        // 비켜 간다. 다른 운영자가 올린 자기 항목은 stamp 가 그 사람을 남기므로 그대로 저장된다.
        boolean selfExcluded = request.getExclusions().stream()
                .anyMatch(e -> AnomalyRules.sameAccount(operatorId, e.getUserId())
                        && AnomalyRules.sameAccount(operatorId, e.getAddedBy()));
        if (selfExcluded) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED, "자기 계정은 제외 대상에 올릴 수 없습니다. 다른 운영자가 등록해야 합니다.");
        }
        request.stampEnabledAt(previous, now);
        // 하한 아래로는 저장하지 않는다 — 화면이 잠가 둔 값을 직접 호출로 풀 수 없게.
        AnomalyFloor floor = floorStore.load();
        List<String> violations = floor.violations(request);
        if (!violations.isEmpty()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, String.join(" ", violations));
        }
        floor.keepStored(request, previous);
        request.setSavedBy(operatorId);
        rulesStore.save(universeId, request);
        return rulesStore.loadEffective(universeId);
    }

    /** 최근 하루의 Detection 읽기 현황 — 읽은 turn 수와 실패·대기. */
    public DetectionCoverageService.Coverage coverage(String operatorId) {
        return coverageService.coverage(universeOf(operatorId), LocalDateTime.now());
    }

    public AnomalyFloor floor() {
        return floorStore.load();
    }

    /** 배포 하한 저장 — 호출 전에 System Admin 인지 컨트롤러가 가른다. */
    public AnomalyFloor saveFloor(String operatorId, AnomalyFloor request) {
        request.setSavedBy(operatorId);
        floorStore.save(request);
        return floorStore.load();
    }

    private Detection owned(Long universeId, Long detectionId) {
        return detectionRepository.findByDetectionIdAndUniverseId(detectionId, universeId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
    }

    private Long universeOf(String operatorId) {
        Long universeId = settingService.universeIdOf(operatorId);
        if (universeId == null) throw new BusinessException(ExceptionMessage.NOT_FOUND);
        return universeId;
    }

    private static int intOf(Object n) {
        return ((Number) n).intValue();
    }
}
