package com.daquv.quvi.agent.tool;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.RecentNotificationsArgs;
import com.daquv.quvi.agent.tool.settings.SettingAction;
import com.daquv.quvi.agent.tool.settings.SettingField;
import com.daquv.quvi.service.notification.NotificationLedger;
import com.daquv.quvi.service.notification.NotificationOutcome;
import com.daquv.quvi.service.notification.NotificationSettingsService;

/**
 * ReadQuFeed area notificationRecipients view recent — Notifications 화면의 최근 알림 탭을, 그 화면을 여는 사람에게 같은 service 로.
 * 화면이 그리는 칸만 옮긴다 — 받는 곳의 고정 id 는 화면에 없다.
 */
public class RecentNotificationsView implements SettingAreaPart {

    static final String VIEW = "recent";
    private static final List<String> OUTCOMES = Arrays.stream(NotificationOutcome.Status.values()).map(Enum::name).toList();
    private static final int DEFAULT_LIMIT = 50;
    private static final int MAX_LIMIT = 200;

    private final NotificationSettingsService notificationSettings;

    public RecentNotificationsView(NotificationSettingsService notificationSettings) {
        this.notificationSettings = notificationSettings;
    }

    @Override
    public String area() {
        return "notificationRecipients";
    }

    @Override
    public List<SettingAction> views() {
        return List.of(new SettingAction(VIEW, "This Universe's recent Notifications — each time this server sent, held or "
                + "refused one for a recipient, with why — newest first, as the Notifications screen's Recent tab shows "
                + "them. Only the last 200 attempts are kept. For \"was it sent\" and \"why did that recipient get "
                + "nothing\". No title, body or evidence rows are kept, so none is returned; what a delivered "
                + "Notification said is in the QuFeed Issue of its recipient (ReadIssues). Returns total (matching "
                + "attempts), shownCount, truncated and items with at, outcome (SENT, HELD or REFUSED), reason (null "
                + "when sent; held: conditionAwaitingApproval, conditionNotMet, conditionCheckFailed, duplicate, "
                + "dailyCap — counted and reported on that recipient's next Notification; refused: unknownRecipient, "
                + "callerOutsideUniverse, noEvidence, channelNotReady, addressNotAllowed, deliveryFailed), detail (the "
                + "relay's or the check's own words, when there are any), recipient (its name), caller (the user it was "
                + "sent as), source (what called it), reference (where its evidence can be found again) and rows "
                + "(evidence rows sent).",
                List.of(SettingField.of("outcome", "string").oneOf(OUTCOMES).note("Omit for every outcome"),
                        SettingField.of("limit", "integer").note("Default " + DEFAULT_LIMIT + ", 1 to " + MAX_LIMIT),
                        SettingField.of("skip", "integer").note("The previous call's skip + that response's "
                                + "shownCount; default 0"))));
    }

    @Override
    public String view(ToolState state, Long universeId, String view, Map<String, Object> filters,
                       Integer offset) {
        RecentNotificationsArgs args = ReadToolResponse.bind(filters, RecentNotificationsArgs.class);
        String outcome = null;
        if (args.outcome() != null && !args.outcome().isBlank()) {
            outcome = args.outcome().trim().toUpperCase(Locale.ROOT);
            if (!OUTCOMES.contains(outcome)) {
                return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "outcome `" + args.outcome()
                        + "` is not one of " + OUTCOMES + "; omit it for every outcome");
            }
        }
        int limit = args.limit() == null ? DEFAULT_LIMIT : Math.max(1, Math.min(args.limit(), MAX_LIMIT));
        int skip = args.skip() == null ? 0 : Math.max(0, args.skip());
        String wanted = outcome;
        return ReadToolResponse.read(VIEW, offset, () -> read(state.getUserId(), wanted, limit, skip));
    }

    private Map<String, Object> read(String userId, String outcome, int limit, int skip) {
        List<NotificationLedger.RecentEntry> matched = new ArrayList<>();
        for (NotificationLedger.RecentEntry e : notificationSettings.recent(userId)) {
            if (outcome == null || outcome.equals(e.outcome())) {
                matched.add(e);
            }
        }
        int from = Math.min(skip, matched.size());
        List<NotificationLedger.RecentEntry> slice = matched.subList(from, Math.min(from + limit, matched.size()));
        List<Map<String, Object>> items = new ArrayList<>(slice.size());
        for (NotificationLedger.RecentEntry e : slice) {
            items.add(row(e));
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("total", matched.size());
        data.put("shownCount", items.size());
        data.put("truncated", from + items.size() < matched.size());
        data.put("items", items);
        return data;
    }

    private static Map<String, Object> row(NotificationLedger.RecentEntry e) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("at", e.at());
        row.put("outcome", e.outcome());
        row.put("reason", e.reason());
        row.put("detail", e.detail());
        row.put("recipient", e.recipient());
        row.put("caller", e.caller());
        row.put("source", e.source());
        row.put("reference", e.reference());
        row.put("rows", e.rows());
        return row;
    }
}
