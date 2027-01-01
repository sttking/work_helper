package com.daquv.quvi.service.report;

import com.daquv.quvi.dto.report.ReportRefreshPolicy;
import com.daquv.quvi.dto.report.WatermarkTarget;
import com.daquv.quvi.entity.ReportAutoRefresh;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.ReportAutoRefreshRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.core.type.TypeReference;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 보고서별 자동 갱신 정책의 저장소이자, 그 위에 걸리는 <b>배포 단위 상한</b>의 단일 출처.
 *
 * <p>정책은 보고서 하나에만 붙고(소유자가 정한다), 상한은 배포 전체에 하나다(운영자가 정한다).
 * 상한을 소스별로 두던 표면은 없앴다 — 폭주하는 보고서는 개별로 멈출 수 있어서다: 운영자는 운영 설정의
 * 자동 갱신 목록에서 범위 안 남의 것을 멈추거나 보고서 목록을 "전체" 로 바꿔 그 보고서의 자동 갱신 창에서
 * 고치고, dispatcher 는 probe 가 예산을 넘거나 설정이 깨진 보고서를 스스로 멈춘다.
 * 소스마다 상한이 갈려야 할 실물 요구가 나오면 그때 되살린다.
 *
 * <p>보여 주는 읽기는 절대 실패하지 않는다 — 깨진 JSON 이면 "정책 없음"(자동 갱신 off)으로 접는다. 이 store 의
 * 부재/파손이 보고서 조회나 수동 갱신을 막으면 안 된다. 단 설정 창을 여는 읽기와 읽어 고쳐 쓰는 경로는 조회 실패를 던진다.
 */
@Slf4j
@Service
public class RefreshPolicyStore {

    private static final TypeReference<List<WatermarkTarget>> PROBE_LIST = new TypeReference<>() {
    };

    private final ReportAutoRefreshRepository repository;

    /**
     * 확인 주기의 바닥. <b>tick 주기에서 온 값이다</b> — due 판정이 1분에 한 번이라 그보다 짧은
     * 하한은 실현되지 않는다. 더 크게 잡는 것은 "이 배포는 그보다 자주 묻지 않는다"는 별개의
     * 결정이므로, 근거 없이 보수적으로 키워 두지 않는다.
     */
    private final int minPollIntervalSec;

    /** 한 소스에 동시에 나가는 refresh 수. dispatcher 가 실행 좌표별로 센다. */
    private final int maxConcurrent;

    /**
     * 워터마크 쿼리 1회에 허용하는 시간(ms). <b>사후 판정이다</b> — 넘긴 probe 는 이미 값을 치른
     * 뒤이고, 그 보고서를 멈춰 다음 tick 부터 안 돌게 한다. 감시 컬럼에 인덱스가 없으면 이 쿼리가
     * 풀스캔이 되는데, 그건 폴링이 아니라 매 tick 반복되는 부하다.
     */
    private final int probeBudgetMs;

    /** {@code "22:00-06:00"} — null·공백이면 24시간. 자정을 넘는 창도 허용한다. */
    private final String allowedWindow;

    public RefreshPolicyStore(
            ReportAutoRefreshRepository repository,
            @Value("${quvi.report.auto-refresh.min-poll-interval-sec:${quvi.custom-report.auto-refresh.min-poll-interval-sec:60}}") int minPollIntervalSec,
            @Value("${quvi.report.auto-refresh.max-concurrent:${quvi.custom-report.auto-refresh.max-concurrent:1}}") int maxConcurrent,
            @Value("${quvi.report.auto-refresh.probe-budget-ms:${quvi.custom-report.auto-refresh.probe-budget-ms:3000}}") int probeBudgetMs,
            @Value("${quvi.report.auto-refresh.allowed-window:${quvi.custom-report.auto-refresh.allowed-window:}}") String allowedWindow) {
        this.repository = repository;
        this.minPollIntervalSec = minPollIntervalSec;
        this.maxConcurrent = maxConcurrent;
        this.probeBudgetMs = probeBudgetMs;
        this.allowedWindow = allowedWindow;
    }

    public ReportRefreshPolicy readReportPolicy(Long reportId) {
        try {
            return readReportPolicyForUpdate(reportId);
        } catch (Exception e) {
            log.warn("[auto-refresh] 정책 조회 실패 (reportId={}): {}", reportId, e.toString());
            return new ReportRefreshPolicy();
        }
    }

    /**
     * 읽어 고쳐 쓰는 경로의 바탕. 조회 실패(DB·커넥션)는 던진다 — {@link #readReportPolicy} 처럼 빈 정책으로
     * 접으면 그 위에 쓴 저장이 켬/끔·주기·cron·감시 목록을 기본값으로 덮어 자동 갱신이 조용히 꺼진다.
     * 빈 정책은 행이 정말 없을 때뿐이다.
     */
    public ReportRefreshPolicy readReportPolicyForUpdate(Long reportId) {
        return repository.findByReportId(reportId).map(RefreshPolicyStore::toPolicy)
                .orElseGet(ReportRefreshPolicy::new);
    }

    private ReportRefreshPolicy readLockedPolicy(Long reportId) {
        return repository.lockByReportId(reportId).map(RefreshPolicyStore::toPolicy)
                .orElseGet(ReportRefreshPolicy::new);
    }

    /**
     * 여러 보고서의 정책을 한 번에. dispatcher 가 매 tick 정책 있는 보고서 전부를 훑으므로 건당 조회를 두면
     * tick 하나가 그 수만큼의 왕복이 된다. 정책이 없는 보고서는 결과에서 빠진다(= off).
     */
    public Map<Long, ReportRefreshPolicy> readReportPolicies(List<Long> reportIds) {
        if (reportIds == null || reportIds.isEmpty()) return Map.of();
        Map<Long, ReportRefreshPolicy> out = new LinkedHashMap<>();
        try {
            for (int from = 0; from < reportIds.size(); from += TextStoreService.IN_CHUNK) {
                List<Long> chunk = reportIds.subList(from, Math.min(reportIds.size(), from + TextStoreService.IN_CHUNK));
                for (ReportAutoRefresh row : repository.findByReportIdIn(chunk)) {
                    out.put(row.getReportId(), toPolicy(row));
                }
            }
        } catch (Exception e) {
            log.warn("[auto-refresh] 정책 일괄 조회 실패 — 이번 tick 은 대상 없음: {}", e.toString());
            return Map.of();
        }
        return out;
    }

    /** 켜진 보고서 ID 를 {@code after}(null 이면 처음) 다음부터 오름차순으로 최대 {@code limit} 개. */
    public List<Long> enabledReportIdsAfter(Long after, int limit) {
        // 보고서 ID 는 양수라 0 이 어떤 ID 보다 앞선다.
        return repository.findEnabledReportIdsAfter(after == null ? 0L : after, PageRequest.of(0, limit));
    }

    public void writeReportPolicy(Long reportId, ReportRefreshPolicy policy) {
        String probes = probesJson(policy);
        ReportAutoRefresh row = repository.findByReportId(reportId)
                .orElseGet(() -> ReportAutoRefresh.builder().reportId(reportId).build());
        row.setEnabled(policy.isEnabled());
        row.setIntervalSec(policy.getIntervalSec());
        row.setCron(policy.getCron());
        row.setProbes(probes);
        row.setLastProbeValue(fitProbeValue(reportId, policy.getLastProbeValue()));
        row.setLastCheckedAt(policy.getLastCheckedAt());
        row.setLastRefreshedAt(policy.getLastRefreshedAt());
        row.setConsecutiveFailures(policy.getConsecutiveFailures());
        row.setLastErrorReason(fit(policy.getLastErrorReason(), ReportAutoRefresh.REASON_LENGTH));
        row.setSuspendedReason(fit(policy.getSuspendedReason(), ReportAutoRefresh.REASON_LENGTH));
        repository.save(row);
    }

    // 목록이 칸에 안 들어가면 잘라 쓰지 않는다 — 잘린 JSON 은 다음 읽기에서 감시 대상이 조용히 사라진다.
    private static String probesJson(ReportRefreshPolicy policy) {
        List<WatermarkTarget> usable = policy.usableProbes();
        if (usable.isEmpty()) return null;
        String json;
        try {
            json = JsonMappers.DATE_AS_STRING.writeValueAsString(usable);
        } catch (Exception e) {
            throw new IllegalStateException("could not store the auto-refresh policy: " + e.getMessage(), e);
        }
        if (json.length() > ReportAutoRefresh.PROBES_LENGTH) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "감시할 테이블이 너무 많습니다. 일부만 골라 주세요.");
        }
        return json;
    }

    // 지문은 비교에만 쓰는 값이라 잘라 둘 수 없다 — 칸을 넘으면 기준을 남기지 않고, 다음 확인이 갱신으로 읽는다.
    private static String fitProbeValue(Long reportId, String value) {
        if (value == null || value.length() <= ReportAutoRefresh.PROBE_VALUE_LENGTH) return value;
        log.warn("[auto-refresh] 워터마크 기준값이 저장 칸을 넘어 남기지 않음 (reportId={}, length={})",
                reportId, value.length());
        return null;
    }

    private static String fit(String value, int length) {
        return value == null || value.length() <= length ? value : value.substring(0, length);
    }

    private static ReportRefreshPolicy toPolicy(ReportAutoRefresh row) {
        ReportRefreshPolicy policy = new ReportRefreshPolicy();
        policy.setEnabled(row.isEnabled());
        policy.setIntervalSec(row.getIntervalSec());
        policy.setCron(row.getCron());
        policy.setProbes(probesOf(row));
        policy.setLastProbeValue(row.getLastProbeValue());
        policy.setLastCheckedAt(row.getLastCheckedAt());
        policy.setLastRefreshedAt(row.getLastRefreshedAt());
        policy.setConsecutiveFailures(row.getConsecutiveFailures());
        policy.setLastErrorReason(row.getLastErrorReason());
        policy.setSuspendedReason(row.getSuspendedReason());
        return policy;
    }

    private static List<WatermarkTarget> probesOf(ReportAutoRefresh row) {
        if (row.getProbes() == null || row.getProbes().isBlank()) return new ArrayList<>();
        try {
            return JsonMappers.DATE_AS_STRING.readValue(row.getProbes(), PROBE_LIST);
        } catch (Exception e) {
            log.warn("[auto-refresh] 감시 대상 파싱 실패 — 없는 것으로 간주 (reportId={}): {}",
                    row.getReportId(), e.toString());
            return new ArrayList<>();
        }
    }

    /**
     * 사용자가 고른 것만 저장한다 — 켬/끔·주기·cron·감시 목록, 그리고 {@code resume}.
     *
     * <p>{@code writeReportPolicy} 로 편집본을 통째로 쓰면 편집하는 동안 dispatcher 가 남긴 실행 상태
     * (마지막 확인·지문·실패 횟수)가 사라진다. TUI 는 사람이 picker 앞에 앉아 있는 동안이라 그 창이
     * 분 단위로 길다. 그래서 방향이 반대인 {@link #applyRunState} 와 짝으로, 여기서는 <b>설정만</b>
     * 최신본에 얹는다.
     *
     * <p>지문을 감시 목록과 함께 여기서 버리는 것도 같은 이유다 — 규칙이 표면마다 복제되면 한쪽만
     * 고쳐져 "저장할 때마다 한 번 헛돈다"가 그 표면에서만 되살아난다.
     *
     * @return 저장된 정책 (화면이 그대로 그린다)
     */
    @Transactional
    public ReportRefreshPolicy writeUserSettings(Long reportId, ReportRefreshPolicy edited, boolean resume) {
        ReportRefreshPolicy current = readLockedPolicy(reportId);
        current.setEnabled(edited.isEnabled());
        current.setIntervalSec(edited.getIntervalSec());
        current.setCron(edited.getCron());
        if (!current.probeTables().equals(edited.probeTables())) {
            // 지문은 대상 전부를 이어 붙인 값이라 목록이 바뀌면 비교 대상이 아니다. 반대로 안
            // 바뀌었는데 지우면 다음 확인이 무조건 "변경됨"으로 떠서 저장할 때마다 한 번 헛돈다.
            current.setLastProbeValue(null);
        }
        current.setProbes(edited.getProbes());
        if (resume) {
            current.setSuspendedReason(null);
            // 실패 카운터도 같이 푼다 — 안 그러면 다음 실패 한 번에 다시 멈춘다.
            current.setConsecutiveFailures(0);
            current.setLastErrorReason(null);
        }
        writeReportPolicy(reportId, current);
        return current;
    }

    // ===================== 확인 1회의 결과 =====================

    /**
     * 이 횟수만큼 연속 실패하면 멈춘다. 일시적 장애(네트워크·일시 잠금)는 몇 번 안에 회복되고,
     * 그보다 오래 가는 것은 사람이 고쳐야 하는 문제라 계속 두드릴 이유가 없다.
     */
    static final int MAX_CONSECUTIVE_FAILURES = 5;

    /**
     * 확인 1회가 남기는 것. <b>사용자 설정(켬/끔·주기·cron·감시 목록)이 여기 없는 것이 요점이다</b> —
     * dispatcher 는 자기가 만든 값만 말하고, 설정을 되돌려 쓸 방법 자체를 갖지 않는다.
     *
     * @param probeValue    새 기준 지문 — 갱신이 필요 없었거나 성공한 회차만, 아니면 null(이전 기준이 남는다)
     * @param probeTables   그 지문을 잰 감시 목록 (실행 중 목록이 바뀌었는지 판정용)
     * @param failure       실패 사유, 성공이면 null
     * @param suspendReason 재시도해도 소용없어 즉시 멈춰야 하는 사유, 아니면 null
     */
    public record RunState(LocalDateTime checkedAt, LocalDateTime refreshedAt, String probeValue,
                           List<String> probeTables, String failure, String suspendReason) {
    }

    /**
     * 확인 결과만 정책에 얹는다.
     *
     * <p><b>왜 정책 전체를 안 쓰나</b>: refresh 는 보고서 SQL 재실행이라 분 단위로 길고, 그 사이 사용자가
     * 같은 정책을 저장할 수 있다. tick 시작 시점의 스냅샷을 통째로 쓰면 그 저장이 되돌아간다 — 껐는데
     * 다시 켜지고, 바꾼 주기·감시 목록이 옛 값으로 돌아간다. 행을 통째로 쓰므로, 쓰기 직전에
     * 최신본을 다시 읽어 실행 상태 필드만 얹는다.
     *
     * <p>읽기→쓰기는 행 잠금 아래의 한 트랜잭션이다 — {@link #writeUserSettings} 와 서로 기다리므로
     * 어느 쪽도 상대의 저장을 옛 값으로 덮지 못한다.
     */
    @Transactional
    public void applyRunState(Long reportId, RunState state) {
        // 행이 없으면 버린다 — 확인은 행이 있는 보고서만 도니, 도는 사이에 보고서가 지워져 행도 같이 지워진
        // 것이다. 빈 정책에 얹어 쓰면 주인 없는 행이 새로 생기고, 그 행을 지울 경로는 없다.
        Optional<ReportAutoRefresh> row = repository.lockByReportId(reportId);
        if (row.isEmpty()) {
            log.info("[auto-refresh] 정책 행이 없어 확인 결과를 버림 — 보고서가 지워짐 (reportId={})", reportId);
            return;
        }
        ReportRefreshPolicy current = toPolicy(row.get());
        current.setLastCheckedAt(state.checkedAt());
        if (state.refreshedAt() != null) current.setLastRefreshedAt(state.refreshedAt());

        // 지문은 잰 목록에 대해서만 유효하다 — 도는 사이에 목록이 바뀌었으면 비교 대상이 아니라
        // 버린다(그 저장이 이미 null 로 비워 뒀고, 다음 확인이 새 목록으로 다시 잰다).
        if (state.probeValue() != null && state.probeTables().equals(current.probeTables())) {
            current.setLastProbeValue(state.probeValue());
        }

        if (state.failure() == null) {
            current.setConsecutiveFailures(0);
            current.setLastErrorReason(null);
        } else {
            // 카운터는 값이 아니라 증감으로 옮긴다 — 도는 사이에 사용자가 '다시 시작'으로 풀었으면
            // 그 전 회차의 누계로 되돌리지 않는다(풀자마자 다시 멈추는 것으로 보인다).
            int failures = current.getConsecutiveFailures() + 1;
            current.setConsecutiveFailures(failures);
            current.setLastErrorReason(state.failure());
            if (failures >= MAX_CONSECUTIVE_FAILURES && !current.isSuspended()) {
                current.setSuspendedReason(String.format(
                        "failed %d times in a row — last error: %s", failures, state.failure()));
            }
        }
        if (state.suspendReason() != null && !current.isSuspended()) {
            current.setSuspendedReason(state.suspendReason());
        }
        writeReportPolicy(reportId, current);
    }

    // ===================== 배포 상한 =====================

    /** 소스가 강제하는 최소 확인 간격. cron 위에도 걸리므로 주기 계산과 별개로 쓰인다. */
    public int floorSec() {
        return Math.max(1, minPollIntervalSec);
    }

    public int maxConcurrent() {
        return Math.max(1, maxConcurrent);
    }

    public int probeBudgetMs() {
        return Math.max(1, probeBudgetMs);
    }

    public String allowedWindow() {
        return allowedWindow;
    }

    /** 실제로 갱신을 막는 창 — {@code HH:MM-HH:MM}. 창이 없거나 읽지 못하거나 하루 전체면 null. */
    public String windowInEffect() {
        if (allowedWindow == null || allowedWindow.isBlank()) return null;
        LocalTime[] window = parseWindow();
        if (window == null || window[0].equals(window[1])) return null;
        return window[0] + "-" + window[1];
    }

    /**
     * 실제로 적용되는 확인 주기. 사용자가 고른 값은 하한 아래로 못 내려간다 — 화면이 보여주는
     * 값과 dispatcher 가 쓰는 값이 갈리지 않도록 양쪽 다 이 메서드를 통과시킨다.
     */
    public int effectiveIntervalSec(ReportRefreshPolicy report) {
        int floor = floorSec();
        Integer chosen = report == null ? null : report.getIntervalSec();
        return chosen == null ? floor : Math.max(floor, chosen);
    }

    // 창을 못 읽으면 withinWindow 가 24시간으로 흘려 보내고 화면도 "창 안" 으로 그린다 — 그 반대쪽 실패
    // (밤에만 돌 줄 알았던 갱신이 낮에도 고객 DB 를 두드린다)를 운영자가 알 길은 이 한 줄뿐이다.
    // 값은 기동 때 고정되므로 매 tick 이 아니라 한 번만 남긴다.
    @PostConstruct
    void warnIfWindowUnreadable() {
        if (allowedWindow == null || allowedWindow.isBlank()) return;
        if (parseWindow() == null) {
            log.warn("[auto-refresh] allowed-window '{}' 를 읽지 못해 24시간 허용으로 동작한다 — "
                    + "HH:MM-HH:MM 형식이어야 한다 (예: 22:00-06:00)", allowedWindow);
        }
    }

    /**
     * 허용 창 안인가. 창이 없거나 파싱되지 않으면 true — 창을 못 읽었다고 자동 갱신을 통째로
     * 멈추면 오타 하나가 조용한 전면 정지가 된다(그 상태는 화면에도 안 보인다).
     */
    public boolean withinWindow(LocalTime now) {
        if (allowedWindow == null || allowedWindow.isBlank()) return true;
        LocalTime[] window = parseWindow();
        if (window == null) return true;
        LocalTime start = window[0];
        LocalTime end = window[1];
        if (start.equals(end)) return true;
        if (start.isBefore(end)) {
            return !now.isBefore(start) && now.isBefore(end);
        }
        // 자정을 넘는 창 — [start, 24:00) ∪ [00:00, end)
        return !now.isBefore(start) || now.isBefore(end);
    }

    /** {@code [start, end]}, 읽지 못하면 null. */
    private LocalTime[] parseWindow() {
        int dash = allowedWindow.indexOf('-');
        if (dash < 0) return null;
        try {
            return new LocalTime[] {
                    LocalTime.parse(allowedWindow.substring(0, dash).trim()),
                    LocalTime.parse(allowedWindow.substring(dash + 1).trim())};
        } catch (DateTimeParseException e) {
            return null;
        }
    }
}
