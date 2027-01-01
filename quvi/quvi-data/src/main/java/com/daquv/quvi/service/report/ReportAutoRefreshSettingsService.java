package com.daquv.quvi.service.report;

import com.daquv.quvi.dto.report.ReportAutoRefreshEntry;
import com.daquv.quvi.dto.report.ReportAutoRefreshRequest;
import com.daquv.quvi.dto.report.ReportAutoRefreshView;
import com.daquv.quvi.dto.report.ReportRefreshPolicy;
import com.daquv.quvi.dto.report.WatermarkTarget;
import com.daquv.quvi.dto.report.ScheduleKind;
import com.daquv.quvi.entity.Report;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.util.ProductZone;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 보고서 화면의 자동 갱신 설정 창구 — 읽기 한 번에 화면 한 벌, 쓰기 한 번에 정책 한 벌.
 *
 * <p>창구는 이 하나다 — 소유자가 자기 보고서를 켜는 자리이자 운영자가 <b>남의 보고서까지</b> 열어
 * 주기를 바꾸고 멈추는 자리다. 운영자에게는 그 옆에 범위 안 전 소유자의 켜진 것을 훑고 멈추는 목록이
 * 하나 더 있고({@link #listEnabled}·{@link #stop}), 같은 정책·상한·화면 모양을 쓴다. 누구 것을 열 수
 * 있는지는 여기서 묻지 않는다:
 * {@link ReportAccessPolicy} 가 목록과 <b>같은 판정</b>으로 답하고, 정책·상한·cron 조립은
 * {@link RefreshPolicyStore}·{@link ReportRefreshSchedule} 이 한다. 이 클래스는 화면 모양만 만든다.
 *
 * <p><b>워터마크 식은 요청에서 받지 않는다.</b> 화면은 테이블 이름만 보내고 식은 후보 목록에서 다시
 * 찾아 붙인다 — 받으면 이 창구가 배경 스레드에서 도는 임의 SQL 의 통로가 된다.
 */
@Slf4j
@Service
public class ReportAutoRefreshSettingsService {

    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    // 1년. 위를 막지 않으면 분 × 60 이 int 를 넘쳐 음수로 저장되고, 읽는 쪽 clamp 가 그것을 배포 하한으로
    // 올려 "아주 드물게" 를 고른 사람이 가장 잦은 갱신을 받는다.
    private static final int MAX_INTERVAL_MINUTES = 525_600;

    private final ReportAccessPolicy accessPolicy;
    private final RefreshPolicyStore policyStore;
    private final ReportWatermarkSuggester watermarkSuggester;
    private final UserRepository userRepository;
    private final Clock clock;

    @Autowired
    public ReportAutoRefreshSettingsService(ReportAccessPolicy accessPolicy, RefreshPolicyStore policyStore,
                                            ReportWatermarkSuggester watermarkSuggester,
                                            UserRepository userRepository) {
        // dispatcher 가 창을 재는 존과 같아야 화면의 "대기 중" 이 실제 대기와 맞는다. 둘 다 호스트가 아니라 제품 존으로 창을 잰다.
        this(accessPolicy, policyStore, watermarkSuggester, userRepository, Clock.system(ProductZone.ZONE));
    }

    ReportAutoRefreshSettingsService(ReportAccessPolicy accessPolicy, RefreshPolicyStore policyStore,
                                     ReportWatermarkSuggester watermarkSuggester, UserRepository userRepository,
                                     Clock clock) {
        this.accessPolicy = accessPolicy;
        this.policyStore = policyStore;
        this.watermarkSuggester = watermarkSuggester;
        this.userRepository = userRepository;
        this.clock = clock;
    }

    /** @param canManageAll Universe Admin·System Admin 인가 — 범위 안 남의 보고서까지 연다 */
    public ReportAutoRefreshView view(Long reportId, String userId, boolean canManageAll) {
        Report report = manageableReport(reportId, userId, canManageAll);
        // 조회 실패를 빈 정책으로 접지 않는다 — 빈 정책을 "저장된 상태" 로 보여 주면 사람이 그 위에서
        // 저장해 못 본 cron·감시 목록을 덮어쓴다. 던져서 창이 열리지 않게 한다.
        return toView(report, policyStore.readReportPolicyForUpdate(reportId), suggestions(report));
    }

    public ReportAutoRefreshView save(Long reportId, String userId, boolean canManageAll,
                                      ReportAutoRefreshRequest request) {
        Report report = manageableReport(reportId, userId, canManageAll);
        List<ReportWatermarkSuggester.Candidate> candidates = suggestions(report);

        // 화면이 보내는 것만 담아 넘긴다 — 실행 상태(마지막 확인·지문·실패 횟수)를 이어받는 것은
        // store 가 한다. 여기서 읽어 고쳐 쓰면 저장 한 번이 곧 "처음부터 다시"가 된다.
        ReportRefreshPolicy edited = new ReportRefreshPolicy();
        applySchedule(edited, request);
        applyProbes(edited, request, candidates);
        edited.setEnabled(request.isEnabled());

        return toView(report, policyStore.writeUserSettings(reportId, edited, request.isResume()),
                candidates);
    }

    /**
     * 범위 안 전 소유자의 보고서 가운데 자동 갱신이 켜진 것. 자동 정지된 것도 켜진 채라 함께 온다.
     * 운영자인지는 호출자가 가른다 — 여기서는 언제나 범위 전체를 읽는다.
     */
    public List<ReportAutoRefreshEntry> listEnabled(String userId) {
        List<Report> reports = accessPolicy.listWritable(userId, true);
        // 보고서마다 정책을 읽으면 목록 하나가 보고서 수만큼의 왕복이 된다 — dispatcher 와 같은 일괄 읽기다.
        Map<Long, ReportRefreshPolicy> policies = policyStore.readReportPolicies(
                reports.stream().map(Report::getReportId).toList());
        List<Report> enabled = reports.stream()
                .filter(r -> policies.containsKey(r.getReportId()) && policies.get(r.getReportId()).isEnabled())
                .toList();
        Map<String, String> names = ownerNames(enabled);
        List<ReportAutoRefreshEntry> out = new ArrayList<>();
        for (Report r : enabled) {
            out.add(new ReportAutoRefreshEntry(r.getUserId(), names.getOrDefault(r.getUserId(), r.getUserId()),
                    toView(r, policies.get(r.getReportId()), List.of())));
        }
        return out;
    }

    /**
     * 끄기만 한다 — 주기·cron·감시 목록은 남겨, 소유자가 다시 켜면 고른 그대로 돈다. 쓰기는 보고서 화면의
     * 저장과 같은 {@link RefreshPolicyStore#writeUserSettings} 를 지나므로 실행 상태도 그대로 이어진다.
     */
    public ReportAutoRefreshView stop(Long reportId, String userId, boolean canManageAll) {
        Report report = manageableReport(reportId, userId, canManageAll);
        ReportRefreshPolicy current = policyStore.readReportPolicyForUpdate(reportId);
        ReportRefreshPolicy edited = new ReportRefreshPolicy();
        edited.setIntervalSec(current.getIntervalSec());
        edited.setCron(current.getCron());
        edited.setProbes(current.getProbes());
        edited.setEnabled(false);
        return toView(report, policyStore.writeUserSettings(reportId, edited, false), List.of());
    }

    private Map<String, String> ownerNames(List<Report> reports) {
        List<String> owners = reports.stream().map(Report::getUserId).distinct().toList();
        if (owners.isEmpty()) return Map.of();
        return userRepository.findAllLiveById(owners).stream()
                .filter(u -> u.getUserNm() != null && !u.getUserNm().isBlank())
                .collect(Collectors.toMap(User::getUserId, User::getUserNm, (a, b) -> a));
    }

    private Report manageableReport(Long reportId, String userId, boolean canManageAll) {
        return accessPolicy.writable(reportId, userId, canManageAll)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
    }

    /**
     * 후보 뽑기는 외부 홉(SQL 분석·Semantic Layer)이라 실패가 정상 범주다. 실패를 던지면 설정 화면이
     * 통째로 안 열리는데, 감시 대상 없이도 이 화면의 나머지(켬/끔·주기)는 성립한다.
     */
    private List<ReportWatermarkSuggester.Candidate> suggestions(Report report) {
        try {
            return watermarkSuggester.candidates(report);
        } catch (Exception e) {
            log.warn("[auto-refresh] 감시 후보 조회 실패 — 빈 목록으로 연다 (reportId={}): {}",
                    report.getReportId(), e.toString());
            return List.of();
        }
    }

    // ===================== 요청 → 정책 =====================

    private void applySchedule(ReportRefreshPolicy policy, ReportAutoRefreshRequest request) {
        ScheduleKind kind = ScheduleKind.of(request.getScheduleKind());
        if (kind == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "알 수 없는 스케줄 종류입니다: " + request.getScheduleKind().trim().toUpperCase(Locale.ROOT));
        }
        if (kind == ScheduleKind.INTERVAL) {
            policy.setCron(null);
            policy.setIntervalSec(intervalSecOf(request));
            return;
        }
        // cron 과 주기는 같은 축의 두 표현이라 서로를 지운다 — 둘 다 남으면 화면과 동작이 갈린다.
        policy.setIntervalSec(null);
        policy.setCron(cronOf(kind, request));
    }

    private Integer intervalSecOf(ReportAutoRefreshRequest request) {
        Integer minutes = request.getIntervalMinutes();
        // null = "배포 하한을 그대로 쓴다". 하한보다 작은 값도 그대로 저장한다 — clamp 는 읽는 쪽
        // (effectiveIntervalSec)이 하고, 여기서 올려 저장하면 하한이 내려갔을 때 사용자가 고른 값이
        // 이미 사라지고 없다.
        if (minutes == null) return null;
        if (minutes <= 0) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "확인 주기는 1분 이상이어야 합니다.");
        }
        if (minutes > MAX_INTERVAL_MINUTES) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "확인 주기는 525,600분(1년) 이하여야 합니다.");
        }
        return minutes * 60;
    }

    private String cronOf(ScheduleKind kind, ReportAutoRefreshRequest request) {
        return switch (kind) {
            case DAILY -> ReportRefreshSchedule.dailyCron(timeOf(request));
            case WEEKLY -> ReportRefreshSchedule.weeklyCron(dayOfWeekOf(request), timeOf(request));
            case MONTHLY -> ReportRefreshSchedule.monthlyCron(dayOfMonthOf(request), timeOf(request));
            case CRON -> customCronOf(request);
            case INTERVAL -> throw new IllegalStateException("주기는 cron 으로 만들지 않는다");
        };
    }

    private String customCronOf(ReportAutoRefreshRequest request) {
        String cron = request.getCron() == null ? "" : request.getCron().trim();
        if (!ReportRefreshSchedule.isValidCron(cron)) {
            // 저장하면 dispatcher 가 영영 안 돈다 — 여기서 막는 편이 조용한 미갱신보다 낫다.
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "cron 이 올바르지 않습니다. 6칸(초 분 시 일 월 요일)으로 적어 주세요.");
        }
        return cron;
    }

    private LocalTime timeOf(ReportAutoRefreshRequest request) {
        try {
            return LocalTime.parse(request.getTime() == null ? "" : request.getTime().trim());
        } catch (DateTimeParseException e) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "시각은 HH:MM 으로 적어 주세요.");
        }
    }

    private DayOfWeek dayOfWeekOf(ReportAutoRefreshRequest request) {
        try {
            return DayOfWeek.valueOf(
                    String.valueOf(request.getDayOfWeek()).trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "요일을 골라 주세요.");
        }
    }

    /**
     * 29~31 일을 막는다 — 그 날이 없는 달에는 조용히 안 돈다. "말일" 을 원하는 사용자가 실제로
     * 만나는 것은 2월의 침묵이라, 그 요구는 직접 cron({@code L})으로 보낸다.
     */
    private int dayOfMonthOf(ReportAutoRefreshRequest request) {
        Integer day = request.getDayOfMonth();
        if (day == null || day < 1 || day > 28) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "날짜는 1~28 중에서 골라 주세요. 29~31 일은 없는 달이 있어 그 달에는 갱신되지 않습니다.");
        }
        return day;
    }

    private void applyProbes(ReportRefreshPolicy policy, ReportAutoRefreshRequest request,
                             List<ReportWatermarkSuggester.Candidate> candidates) {
        Map<String, ReportWatermarkSuggester.Candidate> byTable = new LinkedHashMap<>();
        for (ReportWatermarkSuggester.Candidate c : candidates) {
            byTable.put(c.qualifiedTable(), c);
        }

        List<WatermarkTarget> targets = new ArrayList<>();
        Set<String> selected = new LinkedHashSet<>();
        for (String raw : request.getWatchTables() == null ? List.<String>of() : request.getWatchTables()) {
            if (raw == null || raw.isBlank()) continue;
            ReportWatermarkSuggester.Candidate c = byTable.get(raw.trim());
            if (c == null) {
                // 후보에 없는 이름은 이 보고서가 읽는 테이블이 아니다. 조용히 버리면 "골랐는데 안
                // 걸린다" 가 되므로 거절한다.
                throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                        "이 보고서가 읽지 않는 테이블입니다: " + raw);
            }
            if (selected.add(c.qualifiedTable())) {
                targets.add(new WatermarkTarget(c.qualifiedTable(), c.expression(), c.sourceId()));
            }
        }

        policy.setProbes(targets);
    }

    // ===================== 정책 → 화면 =====================

    // PresetKind 에 값이 생기면 여기서 컴파일이 멈춘다 — 이름이 같다는 이유로 문자열을 건너뛰지 않는다.
    private static ScheduleKind kindOf(ReportRefreshSchedule.PresetKind preset) {
        return switch (preset) {
            case DAILY -> ScheduleKind.DAILY;
            case WEEKLY -> ScheduleKind.WEEKLY;
            case MONTHLY -> ScheduleKind.MONTHLY;
        };
    }

    private ReportAutoRefreshView toView(Report report, ReportRefreshPolicy policy,
                                         List<ReportWatermarkSuggester.Candidate> candidates) {
        ReportRefreshSchedule.Preset preset = ReportRefreshSchedule.parsePreset(policy.getCron());
        boolean hasCron = policy.getCron() != null && !policy.getCron().isBlank();

        ScheduleKind kind = ScheduleKind.INTERVAL;
        String time = null;
        String dayOfWeek = null;
        Integer dayOfMonth = null;
        if (preset != null) {
            kind = kindOf(preset.kind());
            time = preset.at().toString();
            dayOfWeek = preset.dayOfWeek() == null ? null : preset.dayOfWeek().name();
            dayOfMonth = preset.dayOfMonth();
        } else if (hasCron) {
            kind = ScheduleKind.CRON;
        }
        // 한 번만 읽는다 — 창 경계에서 두 번 읽으면 "창 안" 플래그와 "창 밖이라 대기" 사유가 한 화면에 같이 뜬다.
        boolean withinWindow = policyStore.withinWindow(LocalTime.now(clock));

        List<ReportAutoRefreshView.Candidate> options = new ArrayList<>();
        for (ReportWatermarkSuggester.Candidate c : candidates) {
            options.add(new ReportAutoRefreshView.Candidate(
                    c.qualifiedTable(), c.label(), c.note(), c.expression() != null));
        }

        return new ReportAutoRefreshView(
                report.getReportId(),
                report.getTitle(),
                policy.isEnabled(),
                kind.name(),
                policy.getIntervalSec() == null ? null : policy.getIntervalSec() / 60,
                time,
                dayOfWeek,
                dayOfMonth,
                policy.getCron(),
                policyStore.effectiveIntervalSec(policy),
                policyStore.floorSec(),
                policy.probeTables(),
                options,
                stamp(policy.getLastCheckedAt()),
                stamp(policy.getLastRefreshedAt()),
                policy.getSuspendedReason(),
                policyStore.allowedWindow(),
                withinWindow,
                blockedReason(policy, withinWindow));
    }

    /**
     * 켜져 있다는 것과 실제로 돈다는 것은 다르다 — 허용 창과 자동 정지가 위에 있고 둘 다 <b>이 화면
     * 밖</b>에 산다. 여기 안 실으면 "on 인데 아무 일도 안 일어난다" 의 답이 없다.
     */
    private String blockedReason(ReportRefreshPolicy policy, boolean withinWindow) {
        if (policy.isSuspended()) {
            return "연속 실패로 자동 정지되었습니다 — " + policy.getSuspendedReason();
        }
        if (!policy.isEnabled()) return null;
        if (!withinWindow) {
            return "허용 시간대(" + policyStore.allowedWindow() + ") 밖이라 지금은 대기 중입니다.";
        }
        if (policy.getConsecutiveFailures() > 0) {
            // 자동 정지는 다섯 번째 실패에야 붙는다 — 그때까지 아무 말도 안 하면 사용자는 정지된
            // 뒤에야 문제를 알고, 그 사이 회차는 조용히 사라진 것으로 보인다.
            String reason = policy.getLastErrorReason();
            return "최근 확인이 " + policy.getConsecutiveFailures() + "회 연속 실패했습니다 — "
                    + (reason == null || reason.isBlank() ? "사유가 기록되지 않았습니다." : reason);
        }
        return null;
    }

    private static String stamp(LocalDateTime at) {
        return at == null ? null : STAMP.format(at);
    }
}
