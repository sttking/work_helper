package com.daquv.quvi.agent.tool.settings;

import com.daquv.quvi.agent.tool.dto.CardValue;
import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData;
import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.dto.report.ReportAutoRefreshEntry;
import com.daquv.quvi.dto.report.ReportAutoRefreshView;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.service.report.ReportAutoRefreshSettingsService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Settings 화면 자동 갱신 탭의 목록 — 범위 안 모든 소유자의 보고서 가운데 자동 갱신이 켜진 것과, 줄마다의 멈추기.
 * 주기·cron·감시 테이블을 고치는 것은 그 보고서를 연 소유자의 자동 갱신 창이라 여기 없다.
 */
@Component
public class ReportAutoRefreshSettingArea implements SettingArea {

    private final ReportAutoRefreshSettingsService service;
    private final boolean enabled;

    public ReportAutoRefreshSettingArea(ReportAutoRefreshSettingsService service,
                                        @Value("${quvi.chat.enabled:true}") boolean enabled) {
        this.service = service;
        this.enabled = enabled;
    }

    @Override
    public String name() {
        return "reportAutoRefresh";
    }

    @Override
    public String summary() {
        return "Reports of every owner in this Universe whose auto-refresh is on, with their schedule and last run; "
                + "stop one (disable). Changing a schedule is the owner's, on the report they have open.";
    }

    @Override
    public String screen() {
        return "Settings screen's Auto refresh tab";
    }

    // 탭은 Report 가 사는 브라우저 채널이 켜진 배포에만 선다.
    @Override
    public boolean enabled() {
        return enabled;
    }

    @Override
    public Set<String> ops() {
        return Set.of(SettingEdit.DISABLE);
    }

    @Override
    public List<SettingField> fields() {
        return List.of();
    }

    @Override
    public Object read(SettingScope scope) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (ReportAutoRefreshEntry e : service.listEnabled(scope.userId())) {
            rows.add(row(e.ownerUserId(), e.ownerName(), e.settings()));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("reports", rows);
        return out;
    }

    @Override
    public SettingPlan plan(SettingScope scope, SettingEdit edit) {
        if (!edit.values().isEmpty()) {
            throw SettingRefusal.invalid("disable takes only the id (a reportId ReadResources returned for this area); "
                    + "the schedule is changed by the owner on the report.");
        }
        ReportAutoRefreshEntry target = find(scope, edit.id());
        ReportAutoRefreshView view = target.settings();
        return SettingPlan.of(Said.of("target.reportAutoRefresh", "title", view.title(), "owner", target.ownerName()),
                        List.of(ConfirmRequiredData.Change.of("autoRefresh",
                                new CardValue("on (" + schedule(view) + ")",
                                        Said.of("value.autoRefresh.on", "schedule", spoken(view)), false), false)))
                .effect(Said.of("effect.reportAutoRefresh.disable"));
    }

    @Override
    public Object apply(SettingScope scope, SettingEdit edit, Map<String, String> secrets) {
        Long reportId = Long.valueOf(edit.id().strip());
        ReportAutoRefreshView view = service.stop(reportId, scope.userId(), AuthContext.hasUniverseAdminAccess());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", String.valueOf(view.reportId()));
        out.put("report", view.title());
        out.put("autoRefresh", view.enabled() ? "on" : "off");
        out.put("schedule", schedule(view));
        return out;
    }

    // 멈출 수 있는 것은 목록의 줄이다 — 이미 꺼졌거나 범위 밖인 보고서는 카드를 세우지 않는다.
    private ReportAutoRefreshEntry find(SettingScope scope, String id) {
        for (ReportAutoRefreshEntry e : service.listEnabled(scope.userId())) {
            if (id != null && String.valueOf(e.settings().reportId()).equals(id.strip())) {
                return e;
            }
        }
        throw SettingRefusal.notFound("report with auto-refresh on in this Universe", id);
    }

    private static Map<String, Object> row(String ownerUserId, String ownerName, ReportAutoRefreshView view) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", String.valueOf(view.reportId()));
        row.put("report", view.title());
        row.put("owner", ownerName);
        row.put("ownerUserId", ownerUserId);
        row.put("scheduleKind", view.scheduleKind());
        row.put("schedule", schedule(view));
        if ("CRON".equals(view.scheduleKind())) {
            row.put("cron", view.cron());
        }
        row.put("lastCheckedAt", view.lastCheckedAt());
        row.put("lastRefreshedAt", view.lastRefreshedAt());
        row.put("status", status(view));
        if (view.blockedReason() != null) {
            row.put("reason", view.blockedReason());
        }
        return row;
    }

    // 화면과 같이 고른 값이 아니라 실제로 도는 값을 적는다 — 주기는 배포 하한이 걸린 뒤의 것이다.
    private static String schedule(ReportAutoRefreshView view) {
        String at = view.time() == null ? "" : " at " + view.time();
        return switch (String.valueOf(view.scheduleKind())) {
            case "DAILY" -> "daily" + at;
            case "WEEKLY" -> "weekly on " + view.dayOfWeek() + at;
            case "MONTHLY" -> "monthly on day " + view.dayOfMonth() + at;
            case "CRON" -> "cron " + view.cron();
            default -> "every " + Math.max(1, Math.round(view.effectiveIntervalSec() / 60.0)) + " minutes";
        };
    }

    /** {@link #schedule} 과 같은 때를 사람의 말로. */
    private static Said spoken(ReportAutoRefreshView view) {
        Said days = switch (String.valueOf(view.scheduleKind())) {
            case "DAILY" -> Said.of("cron.everyDay");
            case "WEEKLY" -> Said.of("cron.weekly", "days", view.dayOfWeek() == null ? ""
                    : Said.of("cron.day." + view.dayOfWeek().substring(0, 3)));
            case "MONTHLY" -> Said.of("cron.monthly", "days", view.dayOfMonth());
            default -> null;
        };
        if (days != null) {
            return view.time() == null ? days : Said.of("cron.at", "days", days, "time", view.time());
        }
        return "CRON".equals(view.scheduleKind()) ? CardValue.cron(view.cron()).said()
                : Said.of("cron.everyMinutes", "n", Math.max(1, Math.round(view.effectiveIntervalSec() / 60.0)));
    }

    private static String status(ReportAutoRefreshView view) {
        if (view.suspendedReason() != null) {
            return "suspended";
        }
        return view.blockedReason() != null ? "blocked" : "running";
    }
}
