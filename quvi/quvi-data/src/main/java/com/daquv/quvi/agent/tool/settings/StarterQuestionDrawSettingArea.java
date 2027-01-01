package com.daquv.quvi.agent.tool.settings;

import com.daquv.quvi.agent.tool.dto.CardValue;
import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.starterquestion.StarterQuestionBoardDto;
import com.daquv.quvi.entity.StarterQuestion;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.service.starterquestion.StarterQuestionAuthoringViewService;
import com.daquv.quvi.service.starterquestion.StarterQuestionService;
import com.daquv.quvi.service.starterquestion.UtteranceDrawStore;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.daquv.quvi.util.ProductZone;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.DayOfWeek;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Starter Question 뽑기의 설정 — Gold 칸 수, 발화 뽑기의 단순·복합 칸 수, 수확 시간·간격·확인 실행 상한, 좋은 질문 예시, 제외한 사용자.
 * 지금 수확과 결정한 후보를 다시 대기로 돌리기는 {@link StarterQuestionCandidatesSettingArea} 에 있다.
 */
@Component
@RequiredArgsConstructor
public class StarterQuestionDrawSettingArea implements SettingArea {

    private static final Set<QuviRole> EDITORS = Collections.unmodifiableSet(EnumSet.of(QuviRole.SL_EDITOR));
    private static final int MAX_INTERVAL_HOURS = 24 * 30;
    private static final int MAX_VERIFICATIONS = 100;
    private static final int MAX_EXAMPLES = 30;
    private static final int MAX_EXCLUDED = 200;
    // 서비스는 "9"·"9:5" 도 읽지만, 쓰는 쪽에는 화면이 보내는 꼴 하나만 받는다. 24:00 은 끝에만 뜻이 있어 서비스가 그 자리를 잰다.
    private static final Pattern HH_MM = Pattern.compile("([01]\\d|2[0-3]):[0-5]\\d|24:00");
    private static final List<String> SLOT_FIELDS = List.of("simpleSlots", "compoundSlots");
    private static final List<String> SCHEDULE_FIELDS = List.of("harvestWindows", "harvestIntervalHours",
            "maxVerifications");

    private final StarterQuestionService service;
    private final StarterQuestionAuthoringViewService viewService;
    private final UtteranceDrawStore drawStore;
    private final UniverseScopeGuard scopeGuard;

    @Override
    public String name() {
        return "starterQuestionDraw";
    }

    @Override
    public SettingBundle bundle() {
        return SettingBundle.STARTER_QUESTIONS;
    }

    @Override
    public String summary() {
        return "What is drawn below the Starter Questions: the Gold slot count, the utterance draw's slot counts, the "
                + "harvest window and limits, the examples of good questions and the people harvest leaves out.";
    }

    @Override
    public String screen() {
        return "Starter Questions screen";
    }

    @Override
    public Set<QuviRole> readers() {
        return QuviRole.CURATION_READERS;
    }

    @Override
    public Set<QuviRole> editors() {
        return EDITORS;
    }

    @Override
    public Set<String> ops() {
        return Set.of(SettingEdit.SET);
    }

    @Override
    public List<SettingField> fields() {
        return List.of(
                SettingField.of("goldDraw", "integer").note("Passed Gold cases drawn below the Starter Questions, 0 to "
                        + StarterQuestion.MAX_GOLD_DRAW + "; 0 turns the Gold draw off."),
                SettingField.of("simpleSlots", "integer").note("Approved simple candidates drawn, 0 to "
                        + UtteranceDrawStore.MAX_SLOTS + ". Saving either slot count makes the person who applies the "
                        + "card the harvest's Operator."),
                SettingField.of("compoundSlots", "integer").note("Approved compound candidates drawn, 0 to "
                        + UtteranceDrawStore.MAX_SLOTS + "; both 0 turns the utterance draw off."),
                SettingField.of("harvestWindows", "array").note("Replaces the whole list. Each item {\"days\": [1-7, "
                        + "1 = Monday], \"from\": \"HH:mm\", \"to\": \"HH:mm\"} in " + ProductZone.ZONE.getId()
                        + "; a to earlier than from runs past midnight. At most " + UtteranceDrawStore.MAX_WINDOWS
                        + " windows. An empty list stops scheduled harvests."),
                SettingField.of("harvestIntervalHours", "integer").note("Hours from a harvest's start before the next "
                        + "may start, 1 to " + MAX_INTERVAL_HOURS + "."),
                SettingField.of("maxVerifications", "integer").note("Verify runs one harvest may make, 1 to "
                        + MAX_VERIFICATIONS + "."),
                SettingField.of("examples", "array").note("Replaces the whole list of good-question examples the "
                        + "judgement reads; strings, at most " + MAX_EXAMPLES + "."),
                SettingField.of("excludedUsers", "array").note("Replaces the whole list of user ids whose chat turns "
                        + "harvest does not read; at most " + MAX_EXCLUDED + "."));
    }

    @Override
    public Object read(SettingScope scope) {
        Long universeId = scope.universeId();
        StarterQuestionBoardDto board = viewService.board(universeId);
        StarterQuestionBoardDto.UtteranceDraw draw = board.utteranceDraw();
        UtteranceDrawStore.Schedule schedule = readable(() -> drawStore.scheduleOf(universeId));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("goldDraw", board.goldDraw());
        out.put("goldDrawable", board.drawCandidates());
        out.put("simpleSlots", draw.simple());
        out.put("compoundSlots", draw.compound());
        out.put("harvestOperator", draw.operatorUserId());
        if (draw.operatorRefusal() != null) {
            out.put("harvestOperatorCannotVerify", draw.operatorRefusal());
        }
        Map<String, Object> candidates = new LinkedHashMap<>();
        candidates.put("awaiting", draw.awaiting());
        candidates.put("approved", draw.approved());
        candidates.put("rejected", draw.rejected());
        out.put("candidates", candidates);
        out.put("harvestWindows", schedule == null ? null : schedule.windows().stream().map(w -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("days", new ArrayList<>(w.days()));
            m.put("from", w.from());
            m.put("to", w.to());
            return m;
        }).toList());
        out.put("harvestIntervalHours", schedule == null ? null : schedule.intervalHours());
        out.put("maxVerifications", schedule == null ? null : schedule.maxVerifications());
        out.put("examples", readable(() -> drawStore.examplesOf(universeId)));
        out.put("excludedUsers", readable(() -> drawStore.excludedUsersOf(universeId)));
        out.put("unreadableIsNull", "A null value could not be read: it is unknown, not empty.");
        return out;
    }

    @Override
    public SettingPlan plan(SettingScope scope, SettingEdit edit) {
        Long universeId = scope.universeId();
        Next next = resolve(universeId, edit);
        List<ConfirmRequiredData.Change> changes = new ArrayList<>();
        if (next.goldDraw != null) {
            int current = service.goldDrawOf(universeId);
            if (current != next.goldDraw) {
                changes.add(ConfirmRequiredData.Change.of("goldDraw", current, next.goldDraw));
            }
        }
        boolean operatorMoves = false;
        if (next.slots != null) {
            UtteranceDrawStore.Slots cur = readable(() -> drawStore.slotsOf(universeId));
            if (cur == null || cur.simple() != next.slots.simple()) {
                changes.add(ConfirmRequiredData.Change.of("simpleSlots", cur == null ? unreadable() : cur.simple(),
                        next.slots.simple()));
            }
            if (cur == null || cur.compound() != next.slots.compound()) {
                changes.add(ConfirmRequiredData.Change.of("compoundSlots", cur == null ? unreadable() : cur.compound(),
                        next.slots.compound()));
            }
            // 칸을 다시 저장한 사람이 확인 실행의 Operator 가 된다(SQ-I28) — 같은 칸 수라도 사람이 바뀌는 것은 바뀜이다.
            String operator = cur == null ? null : cur.operatorUserId();
            if (next.slots.any() && !scope.userId().equals(operator)) {
                operatorMoves = true;
                changes.add(ConfirmRequiredData.Change.of("harvestOperator", cur == null ? unreadable() : operator,
                        CardValue.word("value.whoeverApplies")));
            }
        }
        if (next.schedule != null) {
            UtteranceDrawStore.Schedule cur = readable(() -> drawStore.scheduleOf(universeId));
            CardValue from = cur == null ? unreadable() : windowsShown(cur.windows());
            CardValue to = windowsShown(next.schedule.windows());
            if (cur == null || !to.raw().equals(from.raw())) {
                changes.add(ConfirmRequiredData.Change.of("harvestWindows", from, to));
            }
            if (cur == null || cur.intervalHours() != next.schedule.intervalHours()) {
                changes.add(ConfirmRequiredData.Change.of("harvestIntervalHours",
                        cur == null ? unreadable() : CardValue.word("value.hours", "n", cur.intervalHours()),
                        CardValue.word("value.hours", "n", next.schedule.intervalHours())));
            }
            if (cur == null || cur.maxVerifications() != next.schedule.maxVerifications()) {
                changes.add(ConfirmRequiredData.Change.of("maxVerifications",
                        cur == null ? unreadable() : cur.maxVerifications(), next.schedule.maxVerifications()));
            }
        }
        listChange(changes, "examples", next.examples, () -> drawStore.examplesOf(universeId));
        listChange(changes, "excludedUsers", next.excludedUsers, () -> drawStore.excludedUsersOf(universeId));
        return SettingPlan.of(Said.of("target.starterQuestionDraw"), changes)
                .effect(Said.all(Said.of("effect.universeAtOnce"),
                        operatorMoves ? Said.of("effect.starterQuestionDraw.operatorMoves") : null));
    }

    @Override
    public Object apply(SettingScope scope, SettingEdit edit, Map<String, String> secrets) {
        Long universeId = scope.universeId();
        scopeGuard.requireUniverse(universeId);
        Next next = resolve(universeId, edit);
        if (next.goldDraw != null) {
            service.saveGoldDraw(universeId, next.goldDraw);
        }
        if (next.slots != null) {
            service.saveUtteranceDraw(universeId, next.slots.simple(), next.slots.compound());
        }
        if (next.schedule != null) {
            service.saveSchedule(universeId, next.schedule);
        }
        if (next.examples != null) {
            service.saveExamples(universeId, next.examples);
        }
        if (next.excludedUsers != null) {
            service.saveExcludedUsers(universeId, next.excludedUsers);
        }
        return read(scope);
    }

    /** 저장할 값 — 준 칸만 채운다. 칸 수와 수확 시간은 저장이 한 덩어리라, 주지 않은 짝은 저장된 값으로 채운다. */
    private record Next(Integer goldDraw, UtteranceDrawStore.Slots slots, UtteranceDrawStore.Schedule schedule,
                        List<String> examples, List<String> excludedUsers) {
    }

    private Next resolve(Long universeId, SettingEdit edit) {
        if (edit.id() != null) {
            throw SettingRefusal.invalid("starterQuestionDraw is one settings block; set takes no id.");
        }
        Integer goldDraw = edit.has("goldDraw") ? whole(edit, "goldDraw", 0, StarterQuestion.MAX_GOLD_DRAW) : null;

        UtteranceDrawStore.Slots slots = null;
        if (SLOT_FIELDS.stream().anyMatch(edit::has)) {
            UtteranceDrawStore.Slots cur = SLOT_FIELDS.stream().allMatch(edit::has) ? null
                    : stored(() -> drawStore.slotsOf(universeId), "the slot counts", SLOT_FIELDS);
            int simple = edit.has("simpleSlots") ? whole(edit, "simpleSlots", 0, UtteranceDrawStore.MAX_SLOTS)
                    : cur.simple();
            int compound = edit.has("compoundSlots") ? whole(edit, "compoundSlots", 0, UtteranceDrawStore.MAX_SLOTS)
                    : cur.compound();
            slots = new UtteranceDrawStore.Slots(simple, compound);
        }

        UtteranceDrawStore.Schedule schedule = null;
        if (SCHEDULE_FIELDS.stream().anyMatch(edit::has)) {
            UtteranceDrawStore.Schedule cur = SCHEDULE_FIELDS.stream().allMatch(edit::has) ? null
                    : stored(() -> drawStore.scheduleOf(universeId), "the harvest schedule", SCHEDULE_FIELDS);
            schedule = new UtteranceDrawStore.Schedule(
                    edit.has("harvestWindows") ? windows(edit.value("harvestWindows")) : cur.windows(),
                    edit.has("harvestIntervalHours") ? whole(edit, "harvestIntervalHours", 1, MAX_INTERVAL_HOURS)
                            : cur.intervalHours(),
                    edit.has("maxVerifications") ? whole(edit, "maxVerifications", 1, MAX_VERIFICATIONS)
                            : cur.maxVerifications());
        }
        List<String> examples = edit.has("examples") ? strings(edit, "examples", MAX_EXAMPLES) : null;
        List<String> excluded = edit.has("excludedUsers") ? strings(edit, "excludedUsers", MAX_EXCLUDED) : null;
        return new Next(goldDraw, slots, schedule, examples, excluded);
    }

    private static <T> T stored(Supplier<T> read, String what, List<String> fields) {
        T v = readable(read);
        if (v == null) {
            throw SettingRefusal.invalid("The stored value of " + what + " cannot be read, so the fields not given "
                    + "cannot keep it. Give all of " + fields + ".");
        }
        return v;
    }

    private static <T> T readable(Supplier<T> read) {
        try {
            return read.get();
        } catch (UtteranceDrawStore.Unreadable e) {
            return null;
        }
    }

    private static int whole(SettingEdit edit, String field, int min, int max) {
        Object v = edit.value(field);
        if (!(v instanceof Number n) || n.doubleValue() != Math.rint(n.doubleValue()) || n.intValue() < min
                || n.intValue() > max) {
            throw SettingRefusal.invalid(field + " is a whole number from " + min + " to " + max + ".");
        }
        return n.intValue();
    }

    // 저장소의 정리(앞뒤 공백·빈 값·중복을 뺀다)와 같게 줄여 둔다 — 그래야 카드의 바뀜이 저장될 목록과 같다.
    private static List<String> strings(SettingEdit edit, String field, int max) {
        Object v = edit.value(field);
        if (!(v instanceof Collection<?> list) || list.stream().anyMatch(o -> !(o instanceof String))) {
            throw SettingRefusal.invalid(field + " is an array of strings (the whole list; [] empties it).");
        }
        List<String> out = list.stream().map(o -> ((String) o).trim()).filter(s -> !s.isEmpty()).distinct().toList();
        if (out.size() > max) {
            throw SettingRefusal.invalid(field + " holds at most " + max + " entries; got " + out.size() + ".");
        }
        return out;
    }

    private static List<UtteranceDrawStore.Window> windows(Object value) {
        if (!(value instanceof Collection<?> list)) {
            throw SettingRefusal.invalid("harvestWindows is an array of {\"days\": [1-7], \"from\": \"HH:mm\", "
                    + "\"to\": \"HH:mm\"} ([] stops scheduled harvests).");
        }
        if (list.size() > UtteranceDrawStore.MAX_WINDOWS) {
            throw SettingRefusal.invalid("harvestWindows holds at most " + UtteranceDrawStore.MAX_WINDOWS
                    + " windows; got " + list.size() + ".");
        }
        List<UtteranceDrawStore.Window> out = new ArrayList<>();
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> m) || !(m.get("days") instanceof Collection<?> days) || days.isEmpty()
                    || !(m.get("from") instanceof String from) || !(m.get("to") instanceof String to)) {
                throw SettingRefusal.invalid("Each harvest window is {\"days\": [1-7, 1 = Monday], \"from\": "
                        + "\"HH:mm\", \"to\": \"HH:mm\"}, with at least one day.");
            }
            Set<Integer> daySet = new TreeSet<>();
            for (Object d : days) {
                if (!(d instanceof Number n) || n.doubleValue() != Math.rint(n.doubleValue()) || n.intValue() < 1
                        || n.intValue() > 7) {
                    throw SettingRefusal.invalid("A harvest window's days are 1 (Monday) to 7 (Sunday); got " + d + ".");
                }
                daySet.add(n.intValue());
            }
            if (!HH_MM.matcher(from.trim()).matches() || !HH_MM.matcher(to.trim()).matches()
                    || from.trim().equals(to.trim()) || "24:00".equals(from.trim())) {
                throw SettingRefusal.invalid("A harvest window's from and to are HH:mm (00:00 to 23:59, to may be "
                        + "24:00) and differ; got " + from + "–" + to + ".");
            }
            out.add(new UtteranceDrawStore.Window(daySet, from.trim(), to.trim()));
        }
        return out;
    }

    // 읽지 못한 값을 「(없음)」으로 보이면 비어 있던 것으로 읽힌다.
    private static CardValue unreadable() {
        return CardValue.word("value.unreadable");
    }

    private static CardValue windowsShown(List<UtteranceDrawStore.Window> windows) {
        if (windows.isEmpty()) {
            return CardValue.word("value.harvestWindows.none");
        }
        return new CardValue(windowsText(windows), Said.list(windows.stream()
                .map(w -> Said.of("value.harvestWindow", "from", w.from(), "to", w.to(), "days",
                        Said.list(w.days().stream().sorted().map(d -> Said.of("cron.day." + shortName(d))).toList())))
                .toList()), false);
    }

    private static String shortName(int day) {
        return DayOfWeek.of(day).name().substring(0, 3);
    }

    private static String windowsText(List<UtteranceDrawStore.Window> windows) {
        return windows.stream().map(w -> w.days().stream().sorted().map(StarterQuestionDrawSettingArea::shortName)
                        .collect(Collectors.joining(",")) + " " + w.from() + "–" + w.to())
                .collect(Collectors.joining("; "));
    }

    private static void listChange(List<ConfirmRequiredData.Change> changes, String field, List<String> next,
                                   Supplier<List<String>> current) {
        if (next == null) {
            return;
        }
        List<String> cur = readable(current);
        if (!Objects.equals(cur, next)) {
            changes.add(ConfirmRequiredData.Change.of(field, cur == null ? unreadable() : listShown(cur),
                    listShown(next)));
        }
    }

    // 질문에는 쉼표가 든다 — 하나씩 따옴표로 갈라야 몇 개인지 읽힌다.
    private static CardValue listShown(List<String> list) {
        return list.isEmpty() ? CardValue.NONE : new CardValue(String.join(" | ", list),
                Said.list(list.stream().map(s -> Said.data("\"" + s + "\"")).toList()), false);
    }
}
