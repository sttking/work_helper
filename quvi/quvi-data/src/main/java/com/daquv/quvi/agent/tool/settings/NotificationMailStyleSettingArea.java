package com.daquv.quvi.agent.tool.settings;

import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData;
import com.daquv.quvi.dto.notification.NotificationMailStyleRequest;
import com.daquv.quvi.dto.notification.NotificationSettingsView;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.service.notification.NotificationMailStyle;
import com.daquv.quvi.service.notification.NotificationSettingsService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/** Notifications 화면의 메일 서식 — Universe 의 자리 다섯. 허용 목록 판정은 저장하는 service 가 한다. */
@Component
@RequiredArgsConstructor
public class NotificationMailStyleSettingArea implements SettingArea {

    static final String NAME = "notificationMailStyle";
    private static final int MAX_SLOT = 500;
    private static final Map<String, Function<NotificationMailStyle, String>> SLOTS = slots();

    private final NotificationSettingsService service;

    private static Map<String, Function<NotificationMailStyle, String>> slots() {
        Map<String, Function<NotificationMailStyle, String>> m = new LinkedHashMap<>();
        m.put("table", NotificationMailStyle::getTable);
        m.put("header", NotificationMailStyle::getHeader);
        m.put("cell", NotificationMailStyle::getCell);
        m.put("text", NotificationMailStyle::getText);
        m.put("title", NotificationMailStyle::getTitle);
        return m;
    }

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
        return "The mail style of this Universe: inline CSS for the table, column-name cells, cells, text and table "
                + "title of every mail Notification";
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
        String note = "inline CSS declarations `property:value; ...` using only properties from this area's read, at "
                + "most " + MAX_SLOT + " characters; they go after the slot's default and override the same "
                + "properties. Empty or null returns the slot to its default";
        List<SettingField> out = new ArrayList<>();
        SLOTS.keySet().forEach(slot -> out.add(SettingField.of(slot, "string").note(note)));
        return out;
    }

    @Override
    public Object read(SettingScope scope) {
        NotificationSettingsView v = service.view(scope.userId());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("saved", slotsOf(v.mailStyle()));
        out.put("defaults", slotsOf(v.mailStyleDefaults()));
        out.put("properties", v.mailStyleProperties());
        return out;
    }

    @Override
    public SettingPlan plan(SettingScope scope, SettingEdit edit) {
        NotificationSettingsView v = service.view(scope.userId());
        Map<String, String> before = slotsOf(v.mailStyle());
        Map<String, String> next = merged(before, edit);
        List<ConfirmRequiredData.Change> changes = new ArrayList<>();
        for (String slot : SLOTS.keySet()) {
            NotificationAreaValues.change(changes, slot, NotificationAreaValues.item(NAME + "." + slot),
                    NotificationAreaValues.orWord(before.get(slot), "value.mailStyle.default"),
                    NotificationAreaValues.orWord(next.get(slot), "value.mailStyle.default"));
        }
        return SettingPlan.of(Said.of("target.notificationMailStyle"), changes)
                .effect(Said.of("effect.notificationMailStyle"));
    }

    @Override
    public Object apply(SettingScope scope, SettingEdit edit, Map<String, String> secrets) {
        Map<String, String> next = merged(slotsOf(service.view(scope.userId()).mailStyle()), edit);
        NotificationSettingsView saved = service.saveMailStyle(scope.userId(), new NotificationMailStyleRequest(
                next.get("table"), next.get("header"), next.get("cell"), next.get("text"), next.get("title")));
        return Map.of("saved", slotsOf(saved.mailStyle()));
    }

    // 주지 않은 자리는 저장된 값을 잇는다 — 화면은 다섯 자리를 한 번에 저장하므로 비운 자리는 기본 서식으로 돌아간다.
    private static Map<String, String> merged(Map<String, String> before, SettingEdit edit) {
        Map<String, String> next = new LinkedHashMap<>(before);
        for (String slot : SLOTS.keySet()) {
            if (!edit.has(slot)) {
                continue;
            }
            String value = NotificationAreaValues.blankToNull(NotificationAreaValues.text(edit, slot));
            if (value != null && value.length() > MAX_SLOT) {
                throw SettingRefusal.invalid(slot + " is at most " + MAX_SLOT + " characters.");
            }
            next.put(slot, value);
        }
        return next;
    }

    private static Map<String, String> slotsOf(NotificationMailStyle style) {
        Map<String, String> out = new LinkedHashMap<>();
        SLOTS.forEach((slot, get) -> out.put(slot, style == null ? null : get.apply(style)));
        return out;
    }
}
