package com.daquv.quvi.agent.tool.settings;

import com.daquv.quvi.agent.tool.dto.CardValue;
import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData.Change;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.entity.AnomalyRuleType;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.service.anomaly.AnomalyFloor;
import com.daquv.quvi.service.anomaly.AnomalyRules;
import com.daquv.quvi.service.anomaly.AnomalyRulesStore;
import com.daquv.quvi.service.anomaly.DetectionService;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.daquv.quvi.util.JsonMappers;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Universe 의 Anomaly Watch 규칙 — 전체 스위치, Detection 읽기, 네 규칙의 켬/끔과 기준값, 받는 곳, 제외 대상. Prospector 화면 Scope 탭의
 * 규칙 저장과 같다. 배포 하한은 읽기만 하는 울타리 영역(anomalyWatchFloor)이고, Detection 의 확인·오탐 처리는 설정이 아니라 일이라 여기 없다.
 */
@Component
@RequiredArgsConstructor
public class AnomalyWatchRulesSettingArea implements SettingArea {

    private static final Set<QuviRole> READERS = Collections.unmodifiableSet(
            EnumSet.of(QuviRole.UNIVERSE_ADMIN, QuviRole.SYSTEM_ADMIN, QuviRole.AUDITOR));
    // 화면 입력칸의 범위 — 서비스는 아래쪽을 조용히 접고 위쪽은 하한만 잰다. 카드가 접힌 값을 보이지 않도록 밖의 값은 거절한다.
    private static final int MAX_COUNT = 100_000;
    private static final int MAX_TABLES = 10_000;
    private static final int MAX_WINDOW = 1440;
    private static final int MAX_EXCLUSIONS = 200;
    private static final int MAX_REASON = 200;
    private static final String FLOOR_IS_READ = "The deployment floor is read in ReadProspector area anomalyWatchFloor; "
            + "only a System Admin changes it, on the Prospector screen's Scope tab.";

    private final DetectionService service;
    private final AnomalyRulesStore rulesStore;
    private final UniverseScopeGuard scopeGuard;

    @Override
    public String name() {
        return "anomalyWatchRules";
    }

    @Override
    public SettingBundle bundle() {
        return SettingBundle.PROSPECTOR;
    }

    @Override
    public String summary() {
        return "This Universe's Anomaly Watch rules: the switch, Prospector's Detection reading, each rule's switch and "
                + "threshold, the Notification recipient and the accounts left out. They cannot go below the "
                + "deployment floor, read in area anomalyWatchFloor.";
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
    public Set<String> ops() {
        return Set.of(SettingEdit.SET);
    }

    @Override
    public List<SettingField> fields() {
        String cap = " The deployment floor may cap it lower (area anomalyWatchFloor).";
        return List.of(
                SettingField.of("enabled", "boolean").note("Anomaly Watch's switch for this Universe. Off stops rule "
                        + "checks and Detection reading; turning it on reads only turns from then on."),
                SettingField.of("reviewEnabled", "boolean").note("Whether Prospector reads every person's turns for "
                        + "Detections."),
                SettingField.of("reviewModel", "string").note("Model Prospector's Detection reading uses; \"\" uses the "
                        + "Prospector node's model."),
                SettingField.of("excessiveEnabled", "boolean").note("The excessive-queries rule's switch."),
                SettingField.of("dailyLimit", "integer").note("Queries in one day (KST) that raise an excessive-queries "
                        + "Detection, 1 to " + MAX_COUNT + "." + cap),
                SettingField.of("offHoursEnabled", "boolean").note("The off-hours rule's switch."),
                SettingField.of("startHour", "integer").note("Off-hours start, hour 0 to 23 (KST), inclusive."),
                SettingField.of("endHour", "integer").note("Off-hours end, hour 0 to 23 (KST), exclusive; earlier than "
                        + "startHour runs past midnight. Equal to startHour catches nothing."),
                SettingField.of("minQueries", "integer").note("Off-hours queries in one day that raise a Detection, 1 "
                        + "to " + MAX_COUNT + "." + cap),
                SettingField.of("repeatEnabled", "boolean").note("The repeated-question rule's switch."),
                SettingField.of("minRepeats", "integer").note("Times the same question in one day raises a Detection, "
                        + "2 to " + MAX_COUNT + "." + cap),
                SettingField.of("patternEnabled", "boolean").note("The unusual-query-pattern rule's switch."),
                SettingField.of("minTables", "integer").note("Distinct tables within the window that raise a "
                        + "Detection, 2 to " + MAX_TABLES + "." + cap),
                SettingField.of("windowMinutes", "integer").note("The unusual-query-pattern window in minutes, 1 to "
                        + MAX_WINDOW + ". The deployment floor may set a longer minimum (area anomalyWatchFloor)."),
                SettingField.of("recipient", "string").note("Name of the Notification recipient Detections go to "
                        + "(area notificationRecipients); \"\" shows them on the screen only. Sent as the person who "
                        + "applies the card."),
                SettingField.of("exclusions", "array").note("Replaces the whole list of accounts Anomaly Watch leaves "
                        + "out: items {\"userId\": \"...\", \"reason\": \"...\"}, at most " + MAX_EXCLUSIONS
                        + ", reason up to " + MAX_REASON + " characters. The person who applies the card cannot add "
                        + "their own account. The deployment floor may forbid any."));
    }

    @Override
    public Object read(SettingScope scope) {
        AnomalyRules rules = rulesStore.loadEffective(scope.universeId());
        Map<String, Object> out = new LinkedHashMap<>(flat(rules));
        out.put("exclusions", rules.getExclusions().stream().map(e -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("userId", e.getUserId());
            row.put("reason", e.getReason());
            row.put("addedBy", e.getAddedBy());
            row.put("addedAt", e.getAddedAt());
            return row;
        }).toList());
        out.put("enabledAt", rules.getEnabledAt());
        out.put("savedBy", rules.getSavedBy());
        if (rules.isUnreadable()) {
            out.put("unreadable", "The stored rules could not be read: these are the defaults, not what is saved, and "
                    + "saving is refused until they read again.");
        }
        out.put("floor", "Values are shown lifted to the deployment floor. " + FLOOR_IS_READ);
        return out;
    }

    @Override
    public SettingPlan plan(SettingScope scope, SettingEdit edit) {
        Next next = resolve(scope, edit);
        Map<String, Object> from = flat(next.current);
        Map<String, Object> to = flat(next.rules);
        List<Change> changes = new ArrayList<>();
        for (Map.Entry<String, Object> e : to.entrySet()) {
            Object was = from.get(e.getKey());
            if (!Objects.equals(was, e.getValue())) {
                changes.add(Change.named(e.getKey(), itemName(e.getKey()), shown(e.getKey(), was),
                        shown(e.getKey(), e.getValue())));
            }
        }
        String exFrom = exclusionsText(next.current.getExclusions());
        String exTo = exclusionsText(next.rules.getExclusions());
        if (!exFrom.equals(exTo)) {
            changes.addAll(exclusionRows(next.current.getExclusions(), next.rules.getExclusions()));
        }
        // 받는 곳으로는 마지막에 저장한 사람의 신원으로 보낸다 — 같은 값이라도 보내는 사람이 바뀌는 것은 바뀜이다.
        boolean senderMoves = next.rules.getRecipient() != null && !changes.isEmpty()
                && !scope.userId().equals(next.current.getSavedBy());
        if (senderMoves) {
            changes.add(Change.of("savedBy", next.current.getSavedBy(), CardValue.word("value.whoApplies")));
        }
        Said switched = next.rules.isEnabled() == next.current.isEnabled() ? null
                : Said.of(next.rules.isEnabled() ? "effect.anomalyWatchRules.on" : "effect.anomalyWatchRules.off");
        return SettingPlan.of(Said.of("value.anomalyWatchRules"), changes).effect(Said.all(
                Said.of("effect.universeNow"), switched,
                senderMoves ? Said.of("effect.anomalyWatchRules.sender") : null));
    }

    @Override
    public Object apply(SettingScope scope, SettingEdit edit, Map<String, String> secrets) {
        scopeGuard.requireUniverse(scope.universeId());
        Next next = resolve(scope, edit);
        AnomalyRules saved = service.saveRules(scope.userId(), next.rules);
        Map<String, Object> out = new LinkedHashMap<>(flat(saved));
        out.put("exclusions", exclusionsText(saved.getExclusions()));
        return out;
    }

    /**
     * @param current 화면이 보이는 지금 값(하한을 건)
     * @param rules   저장할 값 — 서비스가 접을 것은 미리 접어 카드의 바뀜이 저장될 값과 같다
     */
    private record Next(AnomalyRules current, AnomalyRules rules) {
    }

    private Next resolve(SettingScope scope, SettingEdit edit) {
        if (edit.id() != null) {
            throw SettingRefusal.invalid("anomalyWatchRules is one settings block; set takes no id.");
        }
        AnomalyRules current = rulesStore.loadEffective(scope.universeId());
        // 화면은 지금 값 위에 고친 칸을 얹어 통째로 보낸다 — 주지 않은 칸은 지금 값으로 남는다. 읽지 못한 값 위에 얹으면 저장된 것을 지운다.
        if (current.isUnreadable()) {
            throw SettingRefusal.invalid("The stored Anomaly Watch rules cannot be read right now, so a save would be "
                    + "refused. Nothing was changed; try again later.");
        }
        AnomalyRules rules = JsonMappers.DATE_AS_STRING.convertValue(current, AnomalyRules.class);
        if (edit.has("enabled")) rules.setEnabled(bool(edit, "enabled"));
        if (edit.has("reviewEnabled")) rules.getReview().setEnabled(bool(edit, "reviewEnabled"));
        if (edit.has("reviewModel")) rules.getReview().setModelName(string(edit, "reviewModel"));
        if (edit.has("excessiveEnabled")) rules.getExcessive().setEnabled(bool(edit, "excessiveEnabled"));
        if (edit.has("dailyLimit")) rules.getExcessive().setDailyLimit(whole(edit, "dailyLimit", 1, MAX_COUNT));
        if (edit.has("offHoursEnabled")) rules.getOffHours().setEnabled(bool(edit, "offHoursEnabled"));
        if (edit.has("startHour")) rules.getOffHours().setStartHour(whole(edit, "startHour", 0, 23));
        if (edit.has("endHour")) rules.getOffHours().setEndHour(whole(edit, "endHour", 0, 23));
        if (edit.has("minQueries")) rules.getOffHours().setMinQueries(whole(edit, "minQueries", 1, MAX_COUNT));
        if (edit.has("repeatEnabled")) rules.getRepeat().setEnabled(bool(edit, "repeatEnabled"));
        if (edit.has("minRepeats")) rules.getRepeat().setMinRepeats(whole(edit, "minRepeats", 2, MAX_COUNT));
        if (edit.has("patternEnabled")) rules.getPattern().setEnabled(bool(edit, "patternEnabled"));
        if (edit.has("minTables")) rules.getPattern().setMinTables(whole(edit, "minTables", 2, MAX_TABLES));
        if (edit.has("windowMinutes")) rules.getPattern().setWindowMinutes(whole(edit, "windowMinutes", 1, MAX_WINDOW));
        if (edit.has("recipient")) rules.setRecipient(string(edit, "recipient"));
        if (edit.has("exclusions")) rules.setExclusions(exclusions(edit.value("exclusions")));
        rules.normalize();
        refuseSelfExclusion(scope.userId(), current, rules);
        List<String> below = belowFloor(service.floor(), rules);
        if (!below.isEmpty()) {
            throw SettingRefusal.invalid("Below the deployment floor: " + String.join(" ", below) + " "
                    + FLOOR_IS_READ);
        }
        return new Next(current, rules);
    }

    // 서비스는 등록한 사람을 저장된 사본에서 이어받는다 — 다른 운영자가 올려 둔 자기 항목은 남기고, 새로 올리는 자기 항목만 거절한다.
    private static void refuseSelfExclusion(String userId, AnomalyRules current, AnomalyRules rules) {
        if (!rules.excludes(userId)) {
            return;
        }
        String addedBy = current.getExclusions().stream().filter(e -> AnomalyRules.sameAccount(userId, e.getUserId()))
                .map(AnomalyRules.Exclusion::getAddedBy).findFirst().orElse(userId);
        if (AnomalyRules.sameAccount(userId, addedBy)) {
            throw SettingRefusal.invalid("The person who applies the card cannot exclude their own account (" + userId
                    + ") from Anomaly Watch; another operator adds it.");
        }
    }

    // AnomalyFloor#violations 와 같은 순서·같은 조건 — 서비스의 거절 문장은 영어가 아니고 하한 값을 싣지 않는다.
    private static List<String> belowFloor(AnomalyFloor floor, AnomalyRules rules) {
        List<String> out = new ArrayList<>();
        Set<AnomalyRuleType> required = floor.getRequiredRules();
        if (floor.isReviewRequired() && !rules.getReview().isEnabled()) {
            out.add("reviewEnabled cannot be false (the floor requires Detection reading).");
        }
        if (required.contains(AnomalyRuleType.EXCESSIVE) && !rules.getExcessive().isEnabled()) {
            out.add("excessiveEnabled cannot be false (the floor requires the excessive-queries rule).");
        }
        if (required.contains(AnomalyRuleType.OFF_HOURS) && !rules.getOffHours().isEnabled()) {
            out.add("offHoursEnabled cannot be false (the floor requires the off-hours rule).");
        }
        if (required.contains(AnomalyRuleType.OFF_HOURS)
                && rules.getOffHours().getStartHour() == rules.getOffHours().getEndHour()) {
            out.add("startHour and endHour cannot be equal (" + rules.getOffHours().getStartHour() + "): an empty "
                    + "off-hours window catches nothing, and the floor requires the off-hours rule.");
        }
        if (required.contains(AnomalyRuleType.REPEAT) && !rules.getRepeat().isEnabled()) {
            out.add("repeatEnabled cannot be false (the floor requires the repeated-question rule).");
        }
        if (required.contains(AnomalyRuleType.PATTERN) && !rules.getPattern().isEnabled()) {
            out.add("patternEnabled cannot be false (the floor requires the unusual-query-pattern rule).");
        }
        if (floor.getMaxDailyLimit() > 0 && rules.getExcessive().getDailyLimit() > floor.getMaxDailyLimit()) {
            out.add("dailyLimit is at most " + floor.getMaxDailyLimit() + "; got "
                    + rules.getExcessive().getDailyLimit() + ".");
        }
        if (floor.getMaxMinQueries() > 0 && rules.getOffHours().getMinQueries() > floor.getMaxMinQueries()) {
            out.add("minQueries is at most " + floor.getMaxMinQueries() + "; got "
                    + rules.getOffHours().getMinQueries() + ".");
        }
        if (floor.getMaxMinRepeats() > 0 && rules.getRepeat().getMinRepeats() > floor.getMaxMinRepeats()) {
            out.add("minRepeats is at most " + floor.getMaxMinRepeats() + "; got "
                    + rules.getRepeat().getMinRepeats() + ".");
        }
        if (floor.getMaxMinTables() > 0 && rules.getPattern().getMinTables() > floor.getMaxMinTables()) {
            out.add("minTables is at most " + floor.getMaxMinTables() + "; got "
                    + rules.getPattern().getMinTables() + ".");
        }
        if (floor.getMinWindowMinutes() > 0 && rules.getPattern().getWindowMinutes() < floor.getMinWindowMinutes()) {
            out.add("windowMinutes is at least " + floor.getMinWindowMinutes() + "; got "
                    + rules.getPattern().getWindowMinutes() + ".");
        }
        if (!floor.isAllowExclusions() && !rules.getExclusions().isEmpty()) {
            out.add("exclusions must be [] (this deployment allows no excluded accounts).");
        }
        return out;
    }

    private static Map<String, Object> flat(AnomalyRules r) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("enabled", r.isEnabled());
        out.put("reviewEnabled", r.getReview().isEnabled());
        out.put("reviewModel", r.getReview().getModelName());
        out.put("excessiveEnabled", r.getExcessive().isEnabled());
        out.put("dailyLimit", r.getExcessive().getDailyLimit());
        out.put("offHoursEnabled", r.getOffHours().isEnabled());
        out.put("startHour", r.getOffHours().getStartHour());
        out.put("endHour", r.getOffHours().getEndHour());
        out.put("minQueries", r.getOffHours().getMinQueries());
        out.put("repeatEnabled", r.getRepeat().isEnabled());
        out.put("minRepeats", r.getRepeat().getMinRepeats());
        out.put("patternEnabled", r.getPattern().isEnabled());
        out.put("minTables", r.getPattern().getMinTables());
        out.put("windowMinutes", r.getPattern().getWindowMinutes());
        out.put("recipient", r.getRecipient());
        return out;
    }

    private static boolean bool(SettingEdit edit, String field) {
        if (!(edit.value(field) instanceof Boolean b)) {
            throw SettingRefusal.invalid(field + " is true or false.");
        }
        return b;
    }

    private static String string(SettingEdit edit, String field) {
        Object v = edit.value(field);
        if (v != null && !(v instanceof String)) {
            throw SettingRefusal.invalid(field + " is a string (\"\" clears it).");
        }
        return v == null || ((String) v).isBlank() ? null : ((String) v).strip();
    }

    private static int whole(SettingEdit edit, String field, int min, int max) {
        Object v = edit.value(field);
        if (!(v instanceof Number n) || n.doubleValue() != Math.rint(n.doubleValue()) || n.doubleValue() < min
                || n.doubleValue() > max) {
            throw SettingRefusal.invalid(field + " is a whole number from " + min + " to " + max + "; got " + v + ".");
        }
        return n.intValue();
    }

    private static List<AnomalyRules.Exclusion> exclusions(Object value) {
        if (!(value instanceof Collection<?> list)) {
            throw SettingRefusal.invalid("exclusions is an array of {\"userId\": \"...\", \"reason\": \"...\"} (the "
                    + "whole list; [] empties it).");
        }
        List<AnomalyRules.Exclusion> out = new ArrayList<>();
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> m) || !(m.get("userId") instanceof String userId) || userId.isBlank()
                    || (m.get("reason") != null && !(m.get("reason") instanceof String))) {
                throw SettingRefusal.invalid("Each exclusion is {\"userId\": \"...\", \"reason\": \"...\"} with a "
                        + "non-blank userId; got " + item + ".");
            }
            String reason = m.get("reason") == null ? "" : ((String) m.get("reason")).strip();
            if (reason.length() > MAX_REASON) {
                throw SettingRefusal.invalid("An exclusion's reason is at most " + MAX_REASON + " characters; "
                        + userId.strip() + "'s has " + reason.length() + ".");
            }
            AnomalyRules.Exclusion e = new AnomalyRules.Exclusion();
            e.setUserId(userId.strip());
            e.setReason(reason);
            out.add(e);
        }
        long distinct = out.stream().map(AnomalyRules.Exclusion::getUserId).distinct().count();
        if (distinct > MAX_EXCLUSIONS) {
            throw SettingRefusal.invalid("exclusions holds at most " + MAX_EXCLUSIONS + " accounts; got " + distinct
                    + ".");
        }
        return out;
    }

    private static String exclusionsText(List<AnomalyRules.Exclusion> exclusions) {
        return exclusions.isEmpty() ? "(none)" : exclusions.stream()
                .map(e -> e.getReason() == null || e.getReason().isEmpty() ? e.getUserId()
                        : e.getUserId() + " (" + e.getReason() + ")")
                .collect(Collectors.joining(" | "));
    }

    private static Said itemName(String field) {
        return Said.of(Set.of("enabled", "recipient").contains(field) ? "item.anomalyWatchRules." + field
                : "item." + field);
    }

    private static CardValue shown(String field, Object value) {
        return switch (field) {
            case "reviewModel" -> value == null ? CardValue.word("value.prospectorModel") : CardValue.of(value);
            case "recipient" -> value == null ? CardValue.word("value.screenOnly") : CardValue.of(value);
            case "dailyLimit", "minQueries" -> counted("value.queriesPerDay", value);
            case "minRepeats" -> counted("value.timesPerDay", value);
            case "minTables" -> counted("value.tableCount", value);
            case "windowMinutes" -> counted("value.minutes", value);
            case "startHour", "endHour" -> counted("value.hour", value);
            default -> CardValue.of(value);
        };
    }

    // 단위는 사람에게만 붙는다 — agent 는 저장된 수를 읽는다.
    private static CardValue counted(String unit, Object n) {
        return new CardValue(String.valueOf(n), Said.of(unit, "n", n), false);
    }

    // 계정마다 한 줄 — 누구를 새로 빼고 누구를 되돌리는지가 이 칸의 전부다. 차례만 바뀐 목록은 그 줄들이 말하지 못해 목록째 보인다.
    private static List<Change> exclusionRows(List<AnomalyRules.Exclusion> from, List<AnomalyRules.Exclusion> to) {
        Map<String, String> was = reasons(from);
        Map<String, String> will = reasons(to);
        if (was.equals(will)) {
            return List.of(Change.of("exclusions", List.copyOf(was.keySet()), List.copyOf(will.keySet())));
        }
        Set<String> accounts = new LinkedHashSet<>(will.keySet());
        accounts.addAll(was.keySet());
        List<Change> out = new ArrayList<>();
        for (String account : accounts) {
            Change row = Change.named("exclusions " + account, Said.of("item.exclusion", "account", account),
                    excluded(was.get(account)), excluded(will.get(account)));
            out.add(Objects.equals(was.get(account), will.get(account)) ? row.unchanged() : row);
        }
        out.sort(Comparator.comparing(c -> Boolean.TRUE.equals(c.kept())));
        return out;
    }

    private static Map<String, String> reasons(List<AnomalyRules.Exclusion> exclusions) {
        Map<String, String> out = new LinkedHashMap<>();
        exclusions.forEach(e -> out.put(e.getUserId(), e.getReason() == null ? "" : e.getReason()));
        return out;
    }

    /** @param reason 목록에 없으면 null */
    private static CardValue excluded(String reason) {
        return reason == null ? CardValue.word("value.watched") : reason.isEmpty() ? CardValue.word("value.leftOut")
                : CardValue.word("value.leftOutFor", "reason", reason);
    }
}
