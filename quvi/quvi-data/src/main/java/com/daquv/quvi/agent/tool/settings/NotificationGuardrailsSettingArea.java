package com.daquv.quvi.agent.tool.settings;

import com.daquv.quvi.agent.tool.dto.CardValue;
import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData;
import com.daquv.quvi.dto.notification.NotificationGuardrailsRequest;
import com.daquv.quvi.dto.notification.NotificationSettingsView;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.service.notification.NotificationSettingsService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Notifications 화면의 보내기 전 조건 — 이 Universe 의 중복 억제 시간, 받는 곳마다의 하루 상한, 근거 표 최대 행. */
@Component
@RequiredArgsConstructor
public class NotificationGuardrailsSettingArea implements SettingArea {

    static final String NAME = "notificationGuardrails";
    static final String WINDOW = "duplicateWindowMinutes";
    static final String CAP = "dailyCapPerRecipient";
    static final String ROWS = "maxEvidenceRows";

    private final NotificationSettingsService service;

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public SettingBundle bundle() {
        return SettingBundle.QU_FEED;
    }

    @Override
    public String summary() {
        return "This Universe's Notification guardrails: the duplicate window, the daily cap per recipient and the "
                + "evidence rows a Notification carries.";
    }

    @Override
    public String screen() {
        return "Notifications screen";
    }

    @Override
    public Set<String> ops() {
        return Set.of(SettingEdit.SET);
    }

    @Override
    public List<SettingField> fields() {
        return List.of(
                SettingField.of(WINDOW, "integer").note("minutes, 0 to " + NotificationSettingsService.MAX_WINDOW_MINUTES
                        + "; the same Notification to the same recipient within it is not sent again; null is the "
                        + "deployment default"),
                SettingField.of(CAP, "integer").note("0 to " + NotificationSettingsService.MAX_DAILY_CAP
                        + " Notifications per recipient a day; null is the deployment default"),
                SettingField.of(ROWS, "integer").note("1 to " + NotificationSettingsService.MAX_EVIDENCE_ROWS
                        + " evidence rows a Notification carries; null is the deployment default"));
    }

    @Override
    public Object read(SettingScope scope) {
        NotificationSettingsView v = service.view(scope.userId());
        Map<String, Object> m = new LinkedHashMap<>();
        m.put(WINDOW, v.duplicateWindowMinutes());
        m.put(CAP, v.dailyCapPerRecipient());
        m.put(ROWS, v.maxEvidenceRows());
        return m;
    }

    @Override
    public SettingPlan plan(SettingScope scope, SettingEdit edit) {
        NotificationSettingsView v = service.view(scope.userId());
        NotificationGuardrailsRequest next = merged(v, edit);
        List<ConfirmRequiredData.Change> changes = new ArrayList<>();
        change(changes, WINDOW, v.duplicateWindowMinutes(), next.duplicateWindowMinutes());
        change(changes, CAP, v.dailyCapPerRecipient(), next.dailyCapPerRecipient());
        change(changes, ROWS, v.maxEvidenceRows(), next.maxEvidenceRows());
        return SettingPlan.of(Said.of("target.notificationGuardrails"), changes)
                .effect(Said.of("effect.notificationGuardrails"));
    }

    @Override
    public Object apply(SettingScope scope, SettingEdit edit, Map<String, String> secrets) {
        service.saveGuardrails(scope.userId(), merged(service.view(scope.userId()), edit));
        return read(scope);
    }

    // 화면처럼 세 칸을 한 벌로 보낸다 — 주지 않은 칸은 지금 서는 값, null 은 배포 기본값이다.
    private static NotificationGuardrailsRequest merged(NotificationSettingsView v, SettingEdit edit) {
        return new NotificationGuardrailsRequest(
                within(edit, WINDOW, (int) v.duplicateWindowMinutes(), 0, NotificationSettingsService.MAX_WINDOW_MINUTES),
                within(edit, CAP, v.dailyCapPerRecipient(), 0, NotificationSettingsService.MAX_DAILY_CAP),
                within(edit, ROWS, v.maxEvidenceRows(), 1, NotificationSettingsService.MAX_EVIDENCE_ROWS));
    }

    private static Integer within(SettingEdit edit, String field, int current, int min, int max) {
        if (!edit.has(field)) {
            return current;
        }
        Long v = NotificationAreaValues.number(edit, field);
        if (v != null && (v < min || v > max)) {
            throw SettingRefusal.invalid(field + " is a whole number from " + min + " to " + max + ", or null for the "
                    + "deployment default. Nothing was changed.");
        }
        return v == null ? null : v.intValue();
    }

    private static void change(List<ConfirmRequiredData.Change> out, String field, long from, Integer to) {
        if (to == null) {
            out.add(ConfirmRequiredData.Change.of(field, shown(field, from),
                    CardValue.word("value.deploymentDefault")));
        } else if (from != to) {
            out.add(ConfirmRequiredData.Change.of(field, shown(field, from), shown(field, to)));
        }
    }

    private static CardValue shown(String field, long value) {
        String key = "value." + field;
        // 0 은 "없음" 이라는 뜻이 따로 있다 — 하루 상한 0 은 한 건도 안 보낸다가 아니라 상한이 없다는 것이다.
        return NotificationAreaValues.counted(value, value == 0 && !ROWS.equals(field) ? key + ".0" : key);
    }
}
