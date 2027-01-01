package com.daquv.quvi.agent.tool.settings;

import com.daquv.quvi.agent.tool.dto.CardValue;
import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData;
import com.daquv.quvi.dto.prospector.ProspectorSettings.Mode;
import com.daquv.quvi.dto.prospector.ProspectorSettings.ReadScope;
import com.daquv.quvi.dto.prospector.ProspectorSettings.Schedule;
import com.daquv.quvi.dto.prospector.ProspectorSettings.UniverseDefault;
import com.daquv.quvi.dto.suggestion.Suggestion;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.service.prospector.ProspectorReadsService;
import com.daquv.quvi.service.prospector.ProspectorSettingsService;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.daquv.quvi.util.ProductZone;
import com.daquv.quvi.util.Strings;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Prospector 의 Universe 기본값 — 켬/끔, 읽을 turn 의 범위, 주기, LLM, Universe Admin 이 자기 turn 에 고를 LLM 목록, Suggestion
 * 종류. Prospector 화면의 기본값 저장과 같다. 자기 turn 의 항목은 {@link ProspectorOverlaySettingArea} 다.
 */
@Component
@RequiredArgsConstructor
public class ProspectorSettingArea implements SettingArea {

    static final Pattern HH_MM = Pattern.compile("([01]\\d|2[0-3]):[0-5]\\d");

    private final ProspectorSettingsService service;
    private final ProspectorReadsService readsService;
    private final UniverseScopeGuard scopeGuard;

    @Override
    public String name() {
        return "prospector";
    }

    @Override
    public SettingBundle bundle() {
        return SettingBundle.PROSPECTOR;
    }

    @Override
    public String summary() {
        return "Prospector's default for this Universe: whether it is on, which turns it reads and when, its LLM, the "
                + "Suggestion kinds it raises, and the LLM choices a Universe Admin may pick for their own turns.";
    }

    @Override
    public String screen() {
        return "Prospector screen";
    }

    @Override
    public Set<String> ops() {
        return Set.of(SettingEdit.SET);
    }

    @Override
    public List<SettingField> fields() {
        return List.of(
                SettingField.of("enabled", "boolean").note("Prospector's switch for this Universe. Off wins over "
                        + "every Universe Admin's overlay."),
                scopeField(),
                scheduleField(),
                SettingField.of("modelName", "string").note("A model name on this Universe's LLM provider, from "
                        + "providerModels in this area's value when listable; null or empty means the Prospector "
                        + "node's model."),
                SettingField.of("modelChoices", "array").note("Replaces the whole list of model names a Universe Admin "
                        + "may pick for their own turns (area prospectorOverlay), from providerModels when listable; "
                        + "[] opens none."),
                kindsField());
    }

    static SettingField scopeField() {
        return SettingField.of("scope", "array").oneOf(names(ReadScope.values())).note("Which turns are read: ALL "
                + "stands alone; SIGNALLED, EDITED and VOC combine. At least one.");
    }

    static SettingField scheduleField() {
        return SettingField.of("schedule", "object").note("{\"mode\": \"AT_TIME\", \"at\": \"HH:mm\"} reads, at that "
                + "time (" + ProductZone.ZONE.getId() + "), the turns that came into scope until then; {\"mode\": "
                + "\"ON_ENTRY\"} reads turns as they come into scope.");
    }

    static SettingField kindsField() {
        return SettingField.of("kinds", "array").oneOf(names(Suggestion.Kind.values())).note("The Suggestion kinds "
                + "raised. At least one.");
    }

    @Override
    public Object read(SettingScope scope) {
        UniverseDefault d = service.readDefault(scope.universeId());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("enabled", d.enabled());
        out.put("scope", d.scope());
        out.put("schedule", d.schedule());
        out.put("modelName", d.modelName());
        out.put("modelChoices", d.modelChoices());
        out.put("kinds", d.kinds());
        out.put("enabledAt", d.enabledAt());
        return out;
    }

    @Override
    public SettingPlan plan(SettingScope scope, SettingEdit edit) {
        UniverseDefault cur = service.readDefault(scope.universeId());
        UniverseDefault next = resolve(cur, edit);
        List<ConfirmRequiredData.Change> changes = new ArrayList<>();
        if (cur.enabled() != next.enabled()) {
            changes.add(ConfirmRequiredData.Change.of("enabled", cur.enabled(), next.enabled()));
        }
        change(changes, "scope", codes("scope", cur.scope()), codes("scope", next.scope()));
        change(changes, "schedule", shown(cur.schedule()), shown(next.schedule()));
        change(changes, "modelName", model(cur.modelName()), model(next.modelName()));
        change(changes, "modelChoices", CardValue.of(cur.modelChoices()), CardValue.of(next.modelChoices()));
        change(changes, "kinds", codes("kinds", cur.kinds()), codes("kinds", next.kinds()));
        Said switched = null;
        // 서비스가 꺼짐→켬에서 enabledAt 을 지금으로 두고 훑은 자리를 지운다 — 켜기 전에 끝난 turn 은 읽지 않는다.
        if (next.enabled() && (!cur.enabled() || cur.enabledAt() == null)) {
            switched = Said.of("effect.prospector.turnsOn");
        } else if (!next.enabled()) {
            switched = Said.of("effect.prospector.off");
        }
        return SettingPlan.of(Said.of("target.prospector"), changes)
                .effect(Said.all(Said.of("effect.universeAtOnce"), switched));
    }

    @Override
    public Object apply(SettingScope scope, SettingEdit edit, Map<String, String> secrets) {
        Long universeId = scope.universeId();
        scopeGuard.requireUniverse(universeId);
        service.saveDefault(universeId, resolve(service.readDefault(universeId), edit));
        return read(scope);
    }

    // 저장은 기본값을 통째로 쓴다 — 주지 않은 항목은 지금 값으로 채워야 지워지지 않는다.
    private static UniverseDefault resolve(UniverseDefault cur, SettingEdit edit) {
        if (edit.id() != null) {
            throw SettingRefusal.invalid("prospector is one settings block; set takes no id.");
        }
        boolean enabled = cur.enabled();
        if (edit.has("enabled")) {
            if (!(edit.value("enabled") instanceof Boolean b)) {
                throw SettingRefusal.invalid("enabled is true or false.");
            }
            enabled = b;
        }
        Set<ReadScope> readScope = edit.has("scope") ? readScope(edit.value("scope")) : cur.scope();
        Schedule schedule = edit.has("schedule") ? schedule(edit.value("schedule")) : cur.schedule();
        String modelName = edit.has("modelName") ? modelName(edit.value("modelName")) : cur.modelName();
        List<String> choices = edit.has("modelChoices") ? choices(edit.value("modelChoices")) : cur.modelChoices();
        Set<Suggestion.Kind> kinds = edit.has("kinds") ? kinds(edit.value("kinds")) : cur.kinds();
        return new UniverseDefault(enabled, readScope, schedule, modelName, choices, kinds, cur.enabledAt());
    }

    static Set<ReadScope> readScope(Object value) {
        Set<ReadScope> out = EnumSet.noneOf(ReadScope.class);
        for (String s : strings(value, "scope")) {
            out.add(constant(ReadScope.class, s, "scope"));
        }
        if (out.isEmpty()) {
            throw SettingRefusal.invalid("scope needs at least one of " + names(ReadScope.values()) + ".");
        }
        if (out.contains(ReadScope.ALL) && out.size() > 1) {
            throw SettingRefusal.invalid("scope ALL stands alone; SIGNALLED, EDITED and VOC combine with each other.");
        }
        return out;
    }

    static Schedule schedule(Object value) {
        if (!(value instanceof Map<?, ?> m) || !(m.get("mode") instanceof String mode)) {
            throw SettingRefusal.invalid("schedule is {\"mode\": \"AT_TIME\", \"at\": \"HH:mm\"} or {\"mode\": "
                    + "\"ON_ENTRY\"}.");
        }
        Mode parsed = constant(Mode.class, mode, "schedule.mode");
        if (parsed == Mode.ON_ENTRY) {
            return new Schedule(parsed, null);
        }
        if (!(m.get("at") instanceof String at) || !HH_MM.matcher(at.trim()).matches()) {
            throw SettingRefusal.invalid("schedule AT_TIME needs \"at\" as HH:mm, 00:00 to 23:59 ("
                    + ProductZone.ZONE.getId() + "); got " + m.get("at") + ".");
        }
        return new Schedule(parsed, at.trim());
    }

    static Set<Suggestion.Kind> kinds(Object value) {
        Set<Suggestion.Kind> out = EnumSet.noneOf(Suggestion.Kind.class);
        for (String s : strings(value, "kinds")) {
            out.add(constant(Suggestion.Kind.class, s, "kinds"));
        }
        if (out.isEmpty()) {
            throw SettingRefusal.invalid("kinds needs at least one of " + names(Suggestion.Kind.values()) + ".");
        }
        return out;
    }

    private static String modelName(Object value) {
        if (value != null && !(value instanceof String)) {
            throw SettingRefusal.invalid("modelName is a model name, or null for the Prospector node's model.");
        }
        return Strings.stripToNull((String) value);
    }

    // 서비스의 정리(앞뒤 공백·빈 값·중복을 뺀다)와 같게 줄여 둔다 — 그래야 카드의 바뀜이 저장될 목록과 같다.
    private static List<String> choices(Object value) {
        Set<String> out = new LinkedHashSet<>();
        for (String s : strings(value, "modelChoices")) {
            String v = Strings.stripToNull(s);
            if (v != null) {
                out.add(v);
            }
        }
        return new ArrayList<>(out);
    }

    private static List<String> strings(Object value, String field) {
        if (!(value instanceof Collection<?> list) || list.stream().anyMatch(o -> !(o instanceof String))) {
            throw SettingRefusal.invalid(field + " is an array of strings.");
        }
        return list.stream().map(String.class::cast).toList();
    }

    private static <E extends Enum<E>> E constant(Class<E> type, String value, String field) {
        try {
            return Enum.valueOf(type, value.trim());
        } catch (IllegalArgumentException e) {
            throw SettingRefusal.invalid(field + " takes " + names(type.getEnumConstants()) + "; got " + value + ".");
        }
    }

    private static List<String> names(Enum<?>[] values) {
        return Arrays.stream(values).map(Enum::name).toList();
    }

    static void change(List<ConfirmRequiredData.Change> changes, String field, CardValue from, CardValue to) {
        if (!Objects.equals(from.raw(), to.raw())) {
            changes.add(ConfirmRequiredData.Change.named(field, Said.of("item.prospector." + field), from, to));
        }
    }

    /** @return 고른 값들의 말. 고르지 않았으면 null */
    static CardValue codes(String field, Collection<? extends Enum<?>> values) {
        return values == null ? null : CardValue.of(values.stream().sorted(Comparator.comparingInt(Enum::ordinal))
                .map(v -> CardValue.code("prospector." + field, v.name())).toList());
    }

    /** @return 읽는 때의 말. 정하지 않았으면 null */
    static CardValue shown(Schedule schedule) {
        if (schedule == null) {
            return null;
        }
        return schedule.mode() == Mode.AT_TIME
                ? CardValue.coded("AT_TIME " + schedule.at() + " (" + ProductZone.ZONE.getId() + ")",
                        Said.of("value.prospector.schedule.AT_TIME", "at", schedule.at()))
                : CardValue.code("prospector.schedule", schedule.mode());
    }

    private static CardValue model(String modelName) {
        return modelName == null ? CardValue.word("value.prospector.nodeModel") : CardValue.of(modelName);
    }
}
