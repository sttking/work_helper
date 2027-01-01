package com.daquv.quvi.agent.tool.settings;

import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.CardValue;
import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData;
import com.daquv.quvi.dto.prospector.ProspectorSettings.Overlay;
import com.daquv.quvi.dto.prospector.ProspectorSettings.ReadScope;
import com.daquv.quvi.dto.prospector.ProspectorSettings.Resolved;
import com.daquv.quvi.dto.prospector.ProspectorSettings.Schedule;
import com.daquv.quvi.dto.prospector.ProspectorSettings.UniverseDefault;
import com.daquv.quvi.dto.suggestion.Suggestion;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.service.prospector.ProspectorSettingsService;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.daquv.quvi.util.Strings;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Universe Admin 이 자기 turn 에 채운 Prospector 항목 — 끔, 읽을 범위, 주기, LLM, Suggestion 종류. Prospector 화면의 자기 항목
 * 저장과 같고, 쓰는 것은 언제나 카드를 누른 사람의 항목이다.
 */
@Component
@RequiredArgsConstructor
public class ProspectorOverlaySettingArea implements SettingArea {

    private final ProspectorSettingsService service;
    private final UniverseScopeGuard scopeGuard;

    @Override
    public String name() {
        return "prospectorOverlay";
    }

    @Override
    public SettingBundle bundle() {
        return SettingBundle.PROSPECTOR;
    }

    @Override
    public String summary() {
        return "The Prospector items a Universe Admin fills for their own turns on top of the Universe default: "
                + "off, which turns are read and when, the LLM (from the default's choices) and the Suggestion kinds.";
    }

    @Override
    public String screen() {
        return "Prospector screen";
    }

    @Override
    public Set<String> ops() {
        return Set.of(SettingEdit.SET, SettingEdit.DELETE);
    }

    @Override
    public List<SettingField> fields() {
        String clears = " null clears the item, so the default answers.";
        return List.of(
                SettingField.of("off", "boolean").note("true turns Prospector off for your own turns;" + clears),
                ProspectorSettingArea.scopeField().note("Which of your turns are read: ALL stands alone; SIGNALLED, "
                        + "EDITED and VOC combine;" + clears),
                SettingField.of("schedule", "object").note(ProspectorSettingArea.scheduleField().note() + clears),
                SettingField.of("modelName", "string").note("One of the default's modelChoices (ReadProspector area "
                        + "prospectorOverlay lists them);" + clears),
                ProspectorSettingArea.kindsField().note("The Suggestion kinds raised from your turns;" + clears));
    }

    // 읽는 것도 쓰는 것도 부르는 사람 자기의 항목이다 — 남의 항목을 고르는 인자가 없다(화면과 같다).
    @Override
    public Object read(SettingScope scope) {
        UniverseDefault d = service.readDefault(scope.universeId());
        Overlay o = service.readOverlay(scope.userId());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("off", o.off());
        out.put("scope", o.scope());
        out.put("schedule", o.schedule());
        out.put("modelName", o.modelName());
        out.put("kinds", o.kinds());
        out.put("modelChoices", d.modelChoices());
        out.put("defaultEnabled", d.enabled());
        Resolved r = service.resolve(scope.userId(), d);
        Map<String, Object> resolved = new LinkedHashMap<>();
        resolved.put("on", r.on());
        resolved.put("scope", r.scope());
        resolved.put("schedule", r.schedule());
        resolved.put("modelName", r.modelName());
        resolved.put("kinds", r.kinds());
        out.put("resolved", resolved);
        out.put("emptyIsDefault", "A null item follows the Universe default; resolved is what reaches your turns.");
        return out;
    }

    @Override
    public SettingPlan plan(SettingScope scope, SettingEdit edit) {
        UniverseDefault d = service.readDefault(scope.universeId());
        Overlay cur = service.readOverlay(scope.userId());
        Overlay next = resolve(d, cur, edit);
        List<ConfirmRequiredData.Change> changes = new ArrayList<>();
        change(changes, "off", off(cur), off(next));
        change(changes, "scope", ProspectorSettingArea.codes("scope", cur.scope()),
                ProspectorSettingArea.codes("scope", next.scope()));
        change(changes, "schedule", ProspectorSettingArea.shown(cur.schedule()),
                ProspectorSettingArea.shown(next.schedule()));
        change(changes, "modelName", model(cur), model(next));
        change(changes, "kinds", ProspectorSettingArea.codes("kinds", cur.kinds()),
                ProspectorSettingArea.codes("kinds", next.kinds()));
        return SettingPlan.of(Said.of("target.prospectorOverlay"), changes)
                .effect(Said.all(Said.of("effect.prospectorOverlay.mineAtOnce"),
                        SettingEdit.DELETE.equals(edit.op()) ? Said.of("effect.prospectorOverlay.delete") : null,
                        d.enabled() ? null : Said.of("effect.prospectorOverlay.defaultOff")));
    }

    @Override
    public Object apply(SettingScope scope, SettingEdit edit, Map<String, String> secrets) {
        Long universeId = scope.universeId();
        scopeGuard.requireUniverse(universeId);
        Overlay next = resolve(service.readDefault(universeId), service.readOverlay(scope.userId()), edit);
        service.saveOverlay(scope.userId(), universeId, next);
        return read(scope);
    }

    private static Overlay resolve(UniverseDefault d, Overlay cur, SettingEdit edit) {
        if (edit.id() != null) {
            throw SettingRefusal.invalid("prospectorOverlay is the overlay of the person who applies the card; "
                    + edit.op() + " takes no id.");
        }
        if (SettingEdit.DELETE.equals(edit.op())) {
            if (!edit.values().isEmpty()) {
                throw SettingRefusal.invalid("delete removes the whole overlay and takes no values.");
            }
            if (cur.isEmpty()) {
                throw new SettingRefusal(ToolResponse.NO_OP_EDIT, "There is no Prospector overlay to delete; every "
                        + "item already follows the default.");
            }
            return Overlay.EMPTY;
        }
        Boolean off = edit.has("off") ? off(edit.value("off")) : cur.off();
        Set<ReadScope> scope = edit.has("scope") ? (empty(edit.value("scope")) ? null
                : ProspectorSettingArea.readScope(edit.value("scope"))) : cur.scope();
        Schedule schedule = edit.has("schedule") ? (edit.value("schedule") == null ? null
                : ProspectorSettingArea.schedule(edit.value("schedule"))) : cur.schedule();
        String modelName = edit.has("modelName") ? modelName(edit.value("modelName"), d) : cur.modelName();
        Set<Suggestion.Kind> kinds = edit.has("kinds") ? (empty(edit.value("kinds")) ? null
                : ProspectorSettingArea.kinds(edit.value("kinds"))) : cur.kinds();
        return new Overlay(off, scope, schedule, modelName, kinds);
    }

    // false 와 null 은 겹치기에서 같다 — 빈 항목으로 두어야 다른 칸을 다 비운 항목이 지워진다.
    private static Boolean off(Object value) {
        if (value != null && !(value instanceof Boolean)) {
            throw SettingRefusal.invalid("off is true, or null to follow the default.");
        }
        return Boolean.TRUE.equals(value) ? Boolean.TRUE : null;
    }

    // 서비스도 열린 목록 밖의 모델을 거절하지만 그 문장은 허용값을 싣지 않는다 — 여기서 먼저, 고를 값과 함께 거절한다.
    private static String modelName(Object value, UniverseDefault d) {
        if (value != null && !(value instanceof String)) {
            throw SettingRefusal.invalid("modelName is a model name, or null to follow the default.");
        }
        String name = Strings.stripToNull((String) value);
        if (name != null && !d.modelChoices().contains(name)) {
            throw SettingRefusal.invalid(d.modelChoices().isEmpty()
                    ? "The Universe's Prospector default opens no model choices, so modelName can only be null. A "
                    + "Universe Admin opens choices in area prospector, field modelChoices."
                    : "modelName " + name + " is not among the model choices the Universe default opens: "
                    + d.modelChoices() + ".");
        }
        return name;
    }

    private static boolean empty(Object value) {
        return value == null || value instanceof Collection<?> c && c.isEmpty();
    }

    private static CardValue off(Overlay o) {
        return Boolean.TRUE.equals(o.off()) ? CardValue.on(false) : null;
    }

    private static CardValue model(Overlay o) {
        return o.modelName() == null ? null : CardValue.of(o.modelName());
    }

    // 비운 항목은 Universe 기본값을 따른다.
    private static void change(List<ConfirmRequiredData.Change> changes, String field, CardValue from, CardValue to) {
        ProspectorSettingArea.change(changes, field, followed(from), followed(to));
    }

    private static CardValue followed(CardValue value) {
        return value == null ? CardValue.word("value.followsUniverseDefault") : value;
    }
}
