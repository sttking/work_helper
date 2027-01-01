package com.daquv.quvi.agent.tool.settings;

import com.daquv.quvi.agent.tool.dto.CardValue;
import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData.Change;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.entity.AnomalyRuleType;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.service.anomaly.AnomalyFloor;
import com.daquv.quvi.service.anomaly.DetectionService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * 배포 전체의 Anomaly Watch 하한 — Prospector 화면 Scope 탭의 것. 그 아래의 Universe 규칙을 고치는 Universe Admin 과 Auditor 도
 * 읽지만, 고치는 것은 System Admin 뿐이다.
 */
@Component
@RequiredArgsConstructor
public class AnomalyWatchFloorSettingArea implements SettingArea {

    static final String NAME = "anomalyWatchFloor";
    private static final Set<QuviRole> READERS = Collections.unmodifiableSet(
            EnumSet.of(QuviRole.UNIVERSE_ADMIN, QuviRole.SYSTEM_ADMIN, QuviRole.AUDITOR));
    private static final List<String> RULES = Arrays.stream(AnomalyRuleType.values()).map(Enum::name).toList();
    private static final List<String> CAPS = List.of("maxDailyLimit", "maxMinQueries", "maxMinRepeats", "maxMinTables");

    private final DetectionService service;

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public SettingBundle bundle() {
        return SettingBundle.PROSPECTOR;
    }

    @Override
    public String summary() {
        return "The deployment's floor under every Universe's Anomaly Watch rules: whether Detection reading may be "
                + "off, the rules that cannot be off, the caps on each threshold (0 is no cap) and whether excluded "
                + "accounts are allowed.";
    }

    @Override
    public String screen() {
        return "Prospector screen's Scope tab";
    }

    @Override
    public Set<QuviRole> readers() {
        return READERS;
    }

    @Override
    public Set<QuviRole> editors() {
        return SYSTEM_ADMINS;
    }

    @Override
    public Set<String> ops() {
        return Set.of(SettingEdit.SET);
    }

    @Override
    public List<SettingField> fields() {
        return List.of(
                SettingField.of("reviewRequired", "boolean").note("true: no Universe may turn Prospector's Detection "
                        + "reading off"),
                SettingField.of("requiredRules", "array").oneOf(RULES).note("the rules no Universe may turn off; the "
                        + "array replaces the stored one"),
                SettingField.of("maxDailyLimit", "integer").note("cap on the excessive-query daily limit; 0 is no cap"),
                SettingField.of("maxMinQueries", "integer").note("cap on the off-hours query count; 0 is no cap"),
                SettingField.of("maxMinRepeats", "integer").note("cap on the repeat count; 0 is no cap, otherwise 2 "
                        + "or more"),
                SettingField.of("maxMinTables", "integer").note("cap on the query-pattern table count; 0 is no cap, "
                        + "otherwise 2 or more"),
                SettingField.of("minWindowMinutes", "integer").note("the shortest query-pattern window, 0 to 1440 "
                        + "minutes; 0 is no floor"),
                SettingField.of("allowExclusions", "boolean").note("false: no Universe may exclude accounts from "
                        + "Anomaly Watch"));
    }

    @Override
    public Object read(SettingScope scope) {
        return service.floor();
    }

    @Override
    public SettingPlan plan(SettingScope scope, SettingEdit edit) {
        AnomalyFloor now = service.floor();
        AnomalyFloor next = merged(now, edit);
        List<Change> changes = new ArrayList<>();
        change(changes, "reviewRequired", now.isReviewRequired(), next.isReviewRequired(), CardValue::of);
        change(changes, "requiredRules", names(now.getRequiredRules()), names(next.getRequiredRules()),
                rules -> CardValue.of(rules.stream().map(r -> CardValue.code("requiredRules", r)).toList()));
        change(changes, "maxDailyLimit", now.getMaxDailyLimit(), next.getMaxDailyLimit(), cap("value.queriesPerDay"));
        change(changes, "maxMinQueries", now.getMaxMinQueries(), next.getMaxMinQueries(), cap("value.queriesPerDay"));
        change(changes, "maxMinRepeats", now.getMaxMinRepeats(), next.getMaxMinRepeats(), cap("value.timesPerDay"));
        change(changes, "maxMinTables", now.getMaxMinTables(), next.getMaxMinTables(), cap("value.tableCount"));
        change(changes, "minWindowMinutes", now.getMinWindowMinutes(), next.getMinWindowMinutes(),
                limit("value.noFloor", "value.minutes"));
        change(changes, "allowExclusions", now.isAllowExclusions(), next.isAllowExclusions(), CardValue::of);
        return SettingPlan.of(Said.of("value.anomalyWatchFloor"), changes)
                .effect(Said.of("effect.anomalyWatchFloor.set"));
    }

    @Override
    public Object apply(SettingScope scope, SettingEdit edit, Map<String, String> secrets) {
        return service.saveFloor(scope.userId(), merged(service.floor(), edit));
    }

    // 화면처럼 하한 한 벌을 통째로 보낸다 — 주지 않은 칸은 지금 값이다. 범위 밖 값은 저장이 접기 전에 미리 거절한다.
    private static AnomalyFloor merged(AnomalyFloor now, SettingEdit edit) {
        AnomalyFloor next = new AnomalyFloor();
        next.setReviewRequired(flag(edit, "reviewRequired", now.isReviewRequired()));
        next.setRequiredRules(edit.has("requiredRules") ? rules(edit) : EnumSet.copyOf(nonEmpty(now.getRequiredRules())));
        next.setMaxDailyLimit(whole(edit, "maxDailyLimit", now.getMaxDailyLimit(), Integer.MAX_VALUE));
        next.setMaxMinQueries(whole(edit, "maxMinQueries", now.getMaxMinQueries(), Integer.MAX_VALUE));
        next.setMaxMinRepeats(whole(edit, "maxMinRepeats", now.getMaxMinRepeats(), Integer.MAX_VALUE));
        next.setMaxMinTables(whole(edit, "maxMinTables", now.getMaxMinTables(), Integer.MAX_VALUE));
        next.setMinWindowMinutes(whole(edit, "minWindowMinutes", now.getMinWindowMinutes(), 1440));
        next.setAllowExclusions(flag(edit, "allowExclusions", now.isAllowExclusions()));
        for (String field : List.of("maxMinRepeats", "maxMinTables")) {
            if (edit.has(field) && NotificationAreaValues.number(edit, field) == 1) {
                throw SettingRefusal.invalid(field + " is 0 (no cap) or 2 or more. Nothing was changed.");
            }
        }
        return next;
    }

    private static boolean flag(SettingEdit edit, String field, boolean current) {
        if (!edit.has(field)) {
            return current;
        }
        Boolean v = NotificationAreaValues.bool(edit, field);
        if (v == null) {
            throw SettingRefusal.invalid(field + " is true or false. Nothing was changed.");
        }
        return v;
    }

    private static int whole(SettingEdit edit, String field, int current, int max) {
        if (!edit.has(field)) {
            return current;
        }
        Long v = NotificationAreaValues.number(edit, field);
        if (v == null || v < 0 || v > max) {
            throw SettingRefusal.invalid(field + " is a whole number from 0 to " + max + ". Nothing was changed.");
        }
        return v.intValue();
    }

    private static Set<AnomalyRuleType> rules(SettingEdit edit) {
        Set<AnomalyRuleType> out = EnumSet.noneOf(AnomalyRuleType.class);
        for (String s : NotificationAreaValues.strings(edit, "requiredRules")) {
            String name = s.toUpperCase(Locale.ROOT);
            if (!RULES.contains(name)) {
                throw SettingRefusal.invalid("requiredRules: " + s + " is not a rule. Rules: " + RULES
                        + ". Nothing was changed.");
            }
            out.add(AnomalyRuleType.valueOf(name));
        }
        return out;
    }

    private static Set<AnomalyRuleType> nonEmpty(Set<AnomalyRuleType> rules) {
        return rules == null || rules.isEmpty() ? EnumSet.noneOf(AnomalyRuleType.class) : rules;
    }

    private static List<String> names(Set<AnomalyRuleType> rules) {
        return rules == null ? List.of() : rules.stream().sorted().map(Enum::name).toList();
    }

    private static <T> void change(List<Change> out, String field, T from, T to, Function<T, CardValue> shown) {
        if (!from.equals(to)) {
            out.add(Change.of(field, shown.apply(from), shown.apply(to)));
        }
    }

    private static Function<Integer, CardValue> cap(String unit) {
        return limit("value.noCap", unit);
    }

    // 0 은 한도가 없다는 값이다. agent 는 저장된 수를 읽는다.
    private static Function<Integer, CardValue> limit(String none, String unit) {
        return v -> new CardValue(String.valueOf(v), Said.of(v == 0 ? none : unit, "n", v), false);
    }
}
