package com.daquv.quviagent.areas.settings;

import static com.daquv.quviagent.areas.AreaSupport.changeNamed;
import static com.daquv.quviagent.areas.AreaSupport.has;
import static com.daquv.quviagent.areas.AreaSupport.list;
import static com.daquv.quviagent.areas.AreaSupport.longOf;
import static com.daquv.quviagent.areas.AreaSupport.requireId;
import static com.daquv.quviagent.areas.AreaSupport.text;

import java.time.DayOfWeek;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.account.Account;
import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.areas.SettingArea;
import com.daquv.quviagent.areas.SettingBundle;
import com.daquv.quviagent.areas.SettingEdit;
import com.daquv.quviagent.areas.SettingField;
import com.daquv.quviagent.areas.SettingPlan;
import com.daquv.quviagent.areas.SettingRefusal;
import com.daquv.quviagent.askorder.AskOrder;
import com.daquv.quviagent.askorder.AskOrders;
import com.daquv.quviagent.askorder.WaitCounts;
import com.daquv.quviagent.askorder.WorkDays;
import com.daquv.quviagent.group.Groups;
import com.daquv.quviagent.group.QuringGroup;
import com.daquv.quviagent.identity.PersonKey;
import com.daquv.quviagent.relay.CardSecrets;
import com.daquv.quviagent.relay.CardValue;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.settings.UserSettingService;
import com.daquv.quviagent.words.Words;

/** Ask Order — 누구에게 어떤 순서로 묻고 얼마나 기다리는가. 카드를 누르는 것이 그 순서로 묻는 일 전부의 승인이다. */
@Component
class AskOrdersArea implements SettingArea {

    private static final String EVERYONE = "everyone";
    private static final Pattern TIME = Pattern.compile("(\\d{1,2}):(\\d{2})");

    private final AskOrders orders;
    private final Accounts accounts;
    private final Groups groups;
    private final UserSettingService userSettings;

    AskOrdersArea(AskOrders orders, Accounts accounts, Groups groups, UserSettingService userSettings) {
        this.orders = orders;
        this.accounts = accounts;
        this.groups = groups;
        this.userSettings = userSettings;
    }

    @Override
    public String name() {
        return "ask-orders";
    }

    @Override
    public SettingBundle bundle() {
        return SettingBundle.SETTINGS;
    }

    @Override
    public String summary() {
        return "Ask Orders: whom agents ask about a kind of work, in which order, and how long each is waited for before "
                + "the next is asked too. How long, and whether only working hours count, differ by work and have no "
                + "default: ask the person for each step, never fill them in. An agent asks by an Ask Order with AskInOrder";
    }

    @Override
    public String screen() {
        return "Ask Orders";
    }

    @Override
    public boolean mayRead(String person) {
        return orders.mayManage(person);
    }

    @Override
    public boolean mayEdit(String person) {
        return orders.mayManage(person);
    }

    @Override
    public Set<String> ops() {
        return Set.of("add", "update", "delete");
    }

    @Override
    public List<SettingField> fields() {
        return List.of(
                SettingField.of("base", "number", "update and delete need it: the revision you read. Refused when the Ask "
                        + "Order was saved or deleted since"),
                SettingField.of("name", "string", "add needs it. One of a kind; agents choose an Ask Order by it"),
                SettingField.of("description", "string", "add needs it. What kind of work it is for"),
                SettingField.of("askers", "string", "add needs it. Whose agents may ask by it: \"everyone\" or one Group's "
                        + "id"),
                SettingField.of("steps", "array", "add needs it. In full and in order, each {people: [account ids]} or "
                        + "{groupId}, with waitMinutes (a whole number) and counts (\"work\": working hours only, "
                        + "\"always\": day and night). The people of one step are asked together and the first answer "
                        + "ends it. waitMinutes and counts are the person's to say"),
                SettingField.of("workDays", "array", "MON to SUN. With workFrom and workTo, needed when a step counts work; "
                        + "the person's to say"),
                SettingField.of("workFrom", "string", "HH:MM"),
                SettingField.of("workTo", "string", "HH:MM, after workFrom; 24:00 is the day's end"),
                SettingField.of("workZone", "string", "Time zone of the working hours, such as Asia/Seoul. Left out, the "
                        + "person's own"),
                SettingField.of("tools", "array", "In full. The tools an answer may carry out, each {server, tool}: a "
                        + "registered MCP Server's name and that server's own name for the tool. The person asked runs it "
                        + "with their own rights, after the server's own question, so a server called with a shared "
                        + "credential or none is refused. Left out, only questions are asked. Which "
                        + "tools is the person's to say"),
                SettingField.of("openLimit", "number", "At most this many of its asks at a time; null or left out: no limit. "
                        + "Set it only when the person says so"),
                SettingField.of("dayLimit", "number", "One person is asked by it at most this many times in 24 hours and is "
                        + "passed over beyond that; null or left out: no limit. Set it only when the person says so"),
                SettingField.of("universeId", "string", "Only conversations of this Universe ask by it, and only people who "
                        + "reach it are asked. null for none"));
    }

    @Override
    public Object read(String person) {
        return guard(() -> orders.list(person)).stream().map(this::shown).toList();
    }

    @Override
    public SettingPlan plan(String person, SettingEdit edit) {
        AskOrder now = "add".equals(edit.op()) ? null : find(person, edit);
        List<ConfirmCard.Change> changes = list();
        if ("delete".equals(edit.op())) {
            changes.add(changeNamed("Ask Order", Words.say("card.item.ask-orders.askOrder"), now.definition().name(),
                    CardValue.word("deleted")));
            return SettingPlan.of(now.definition().name(), changes);
        }
        AskOrder.Definition wanted = definition(person, edit, now);
        guard(() -> {
            orders.check(now, wanted);
            return null;
        });
        AskOrder.Definition from = now == null ? null : now.definition();
        if (wanted.equals(from)) {
            return SettingPlan.of(wanted.name(), changes);
        }
        row(changes, "name", Words.say("card.item.name"), from == null ? null : from.name(), wanted.name());
        row(changes, "description", Words.say("card.item.description"), from == null ? null : from.description(),
                wanted.description());
        row(changes, "whose agents may ask", Words.say("card.item.askers"), from == null ? null : askers(from),
                askers(wanted));
        row(changes, "universeId", Words.say("card.item.universeId"), from == null ? null : from.universeId(),
                wanted.universeId());
        row(changes, "working hours", Words.say("card.item.ask-orders.workHours"),
                from == null ? null : hoursSaid(from.workHours()),
                hoursSaid(wanted.workHours()));
        int steps = Math.max(from == null ? 0 : from.steps().size(), wanted.steps().size());
        for (int i = 0; i < steps; i++) {
            AskOrder.Step was = from == null || i >= from.steps().size() ? null : from.steps().get(i);
            AskOrder.Step will = i >= wanted.steps().size() ? null : wanted.steps().get(i);
            row(changes, "step " + (i + 1) + " asks", Words.say("card.item.ask-orders.stepAsks", "step", i + 1),
                    asked(was), asked(will));
            row(changes, "step " + (i + 1) + " waits", Words.say("card.item.ask-orders.stepWaits", "step", i + 1),
                    waits(was), waits(will));
        }
        row(changes, "decisions they may be asked to carry out", Words.say("card.item.tools"),
                from == null ? List.of() : tools(from), tools(wanted));
        row(changes, "openLimit", Words.say("card.item.openLimit"), from == null ? null : from.openLimit(),
                wanted.openLimit());
        row(changes, "dayLimit", Words.say("card.item.dayLimit"), from == null ? null : from.dayLimit(), wanted.dayLimit());
        return new SettingPlan(wanted.name(), changes, Words.say("card.effect.ask-orders.save"), null);
    }

    @Override
    public Object apply(String person, SettingEdit edit, CardSecrets secrets) {
        return guard(() -> switch (edit.op()) {
            case "add" -> shown(orders.create(person, definition(person, edit, null)));
            case "update" -> {
                AskOrder now = find(person, edit);
                yield shown(orders.update(person, now, definition(person, edit, now)));
            }
            case "delete" -> {
                orders.delete(person, find(person, edit));
                yield "deleted";
            }
            default -> throw SettingRefusal.invalid("not a write of this area");
        });
    }

    // 카드를 만들 때와 누른 뒤에 같은 편집으로 불린다 — base 가 그 사이의 저장을 가려낸다.
    private AskOrder find(String person, SettingEdit edit) {
        String id = requireId(edit);
        Long base = longOf(edit, "base");
        if (base == null) {
            throw SettingRefusal.missing("'base' is needed: the revision you read");
        }
        return guard(() -> orders.list(person)).stream()
                .filter(o -> String.valueOf(o.id()).equals(id) && o.revision() == base).findFirst()
                .orElseThrow(() -> SettingRefusal.precondition("This Ask Order was changed or deleted since revision " + base
                        + ". Read it again."));
    }

    /** 바뀌지 않는 것도 싣는다 — 이 카드 하나가 그 순서로 묻는 일 전부의 승인이라, 누르는 사람이 누구에게 닿는지 다 보아야 한다. */
    private static void row(List<ConfirmCard.Change> out, String target, String name, Object from, Object to) {
        ConfirmCard.Change row = changeNamed(target, name, from, to);
        if (!Objects.equals(from, to)) {
            out.add(row);
        } else if (to != null && !List.of().equals(to)) {
            out.add(row.unchanged());
        }
    }

    // ===== 받은 값 =====

    private AskOrder.Definition definition(String person, SettingEdit edit, AskOrder now) {
        AskOrder.Definition old = now == null ? null : now.definition();
        Boolean everyone = old == null ? null : old.everyoneAsks();
        Long askerGroup = old == null ? null : old.askerGroupId();
        if (has(edit, "askers")) {
            String askers = text(edit, "askers");
            everyone = askers == null || askers.isEmpty() ? null : EVERYONE.equalsIgnoreCase(askers);
            askerGroup = Boolean.FALSE.equals(everyone) ? longOf(edit, "askers") : null;
        }
        return new AskOrder.Definition(
                has(edit, "name") ? text(edit, "name") : old == null ? null : old.name(),
                has(edit, "description") ? text(edit, "description") : old == null ? null : old.description(),
                has(edit, "universeId") ? longOf(edit, "universeId") : old == null ? null : old.universeId(),
                everyone, askerGroup, workHours(person, edit, old == null ? null : old.workHours()),
                has(edit, "steps") ? steps(edit.value("steps")) : old == null ? List.of() : old.steps(),
                has(edit, "tools") ? toolsOf(edit.value("tools")) : old == null ? List.of() : old.tools(),
                has(edit, "openLimit") ? limit(edit, "openLimit") : old == null ? null : old.openLimit(),
                has(edit, "dayLimit") ? limit(edit, "dayLimit") : old == null ? null : old.dayLimit());
    }

    private AskOrder.WorkHours workHours(String person, SettingEdit edit, AskOrder.WorkHours old) {
        List<DayOfWeek> days = has(edit, "workDays") ? days(edit.value("workDays")) : old == null ? List.of() : old.days();
        Integer from = has(edit, "workFrom") ? minutes(text(edit, "workFrom"), "workFrom") : old == null ? null : old.from();
        Integer to = has(edit, "workTo") ? minutes(text(edit, "workTo"), "workTo") : old == null ? null : old.to();
        if (days.isEmpty() && from == null && to == null) {
            return null;
        }
        String zone = has(edit, "workZone") ? text(edit, "workZone") : old == null ? null : old.zone();
        return new AskOrder.WorkHours(days, from, to,
                zone == null || zone.isEmpty() ? userSettings.zone(new PersonKey(person)).getId() : zone);
    }

    private static List<DayOfWeek> days(Object raw) {
        return items(raw, "workDays").stream().map(d -> WorkDays.of(String.valueOf(d))
                .orElseThrow(() -> SettingRefusal.invalid("workDays takes MON to SUN, not '" + d + "'")))
                .distinct().sorted().toList();
    }

    private static Integer minutes(String text, String field) {
        if (text == null || text.isEmpty()) {
            return null;
        }
        Matcher m = TIME.matcher(text);
        if (m.matches()) {
            int minutes = Integer.parseInt(m.group(1)) * 60 + Integer.parseInt(m.group(2));
            if (Integer.parseInt(m.group(2)) < 60 && minutes <= 24 * 60) {
                return minutes;
            }
        }
        throw SettingRefusal.invalid("'" + field + "' must be HH:MM");
    }

    private static List<AskOrder.Step> steps(Object raw) {
        List<AskOrder.Step> out = new ArrayList<>();
        for (Object item : items(raw, "steps")) {
            if (!(item instanceof Map<?, ?> step)) {
                throw SettingRefusal.invalid("each of 'steps' must be an object");
            }
            for (Object key : step.keySet()) {
                if (!Set.of("people", "groupId", "waitMinutes", "counts").contains(key)) {
                    throw SettingRefusal.invalid("A step takes people or groupId, waitMinutes and counts, not '" + key + "'");
                }
            }
            out.add(new AskOrder.Step(
                    items(step.get("people"), "people").stream().map(p -> String.valueOf(p).strip()).toList(),
                    whole(step.get("groupId"), "groupId"),
                    number(step.get("waitMinutes"), "waitMinutes"),
                    counts(step.get("counts"))));
        }
        return out;
    }

    private static List<AskOrder.Tool> toolsOf(Object raw) {
        List<AskOrder.Tool> out = new ArrayList<>();
        for (Object item : items(raw, "tools")) {
            if (!(item instanceof Map<?, ?> tool) || !tool.keySet().equals(Set.of("server", "tool"))
                    || !(tool.get("server") instanceof String server) || !(tool.get("tool") instanceof String name)) {
                throw SettingRefusal.invalid("each of 'tools' is {server, tool}");
            }
            out.add(new AskOrder.Tool(server.strip(), name.strip()));
        }
        return out;
    }

    private static WaitCounts counts(Object raw) {
        if (raw == null) {
            return null;
        }
        return switch (String.valueOf(raw).strip().toLowerCase(Locale.ROOT)) {
            case "" -> null;
            case "work" -> WaitCounts.WORK;
            case "always" -> WaitCounts.ALWAYS;
            default -> throw SettingRefusal.invalid("counts is \"work\" or \"always\", not '" + raw + "'");
        };
    }

    private static Integer limit(SettingEdit edit, String field) {
        return number(edit.value(field), field);
    }

    // 넘치는 수는 끝값이 되어 범위 확인에서 거절된다.
    private static Integer number(Object raw, String field) {
        Long value = whole(raw, field);
        return value == null ? null : (int) Math.max(Integer.MIN_VALUE, Math.min(Integer.MAX_VALUE, value));
    }

    private static Long whole(Object raw, String field) {
        if (raw == null || String.valueOf(raw).isBlank()) {
            return null;
        }
        try {
            return Long.valueOf(String.valueOf(raw).strip());
        } catch (NumberFormatException e) {
            throw SettingRefusal.invalid("'" + field + "' must be a whole number");
        }
    }

    private static List<?> items(Object raw, String field) {
        if (raw == null) {
            return List.of();
        }
        if (raw instanceof List<?> l) {
            return l;
        }
        throw SettingRefusal.invalid("'" + field + "' must be a list");
    }

    // ===== 보이는 글 =====

    private Map<String, Object> shown(AskOrder order) {
        AskOrder.Definition d = order.definition();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", String.valueOf(order.id()));
        out.put("revision", order.revision());
        out.put("name", d.name());
        out.put("description", d.description());
        out.put("askers", d.everyoneAsks() == null ? null : d.everyoneAsks() ? EVERYONE : String.valueOf(d.askerGroupId()));
        out.put("askersShown", askers(d).raw());
        out.put("universeId", d.universeId() == null ? null : String.valueOf(d.universeId()));
        out.put("workingHours", hours(d.workHours()));
        out.put("steps", d.steps().stream().map(s -> {
            Map<String, Object> step = new LinkedHashMap<>();
            if (s.groupId() == null) {
                step.put("people", s.people());
            } else {
                step.put("groupId", String.valueOf(s.groupId()));
            }
            step.put("waitMinutes", s.waitMinutes());
            step.put("counts", s.counts().name().toLowerCase(Locale.ROOT));
            step.put("asks", asked(s).stream().map(CardValue::raw).toList());
            return step;
        }).toList());
        out.put("tools", d.tools());
        out.put("openLimit", d.openLimit());
        out.put("dayLimit", d.dayLimit());
        out.put("updatedBy", order.updatedBy());
        out.put("updatedAt", order.updatedAt() + "Z");
        return out;
    }

    private static List<String> tools(AskOrder.Definition d) {
        return d.tools().stream().map(t -> t.tool() + " (" + t.server() + ")").toList();
    }

    private CardValue askers(AskOrder.Definition d) {
        return d.everyoneAsks() == null ? CardValue.word("askers.unknown")
                : d.everyoneAsks() ? CardValue.word("askers.everyone") : group(d.askerGroupId());
    }

    private List<CardValue> asked(AskOrder.Step step) {
        if (step == null) {
            return List.of();
        }
        return step.groupId() != null ? List.of(group(step.groupId())) : step.people().stream().map(this::person).toList();
    }

    private CardValue person(String id) {
        String name = accounts.usable(id).map(Account::name).orElse(null);
        return name == null ? CardValue.word("cannotBeAsked", "person", id) : CardValue.of(SystemAdminArea.named(id, name));
    }

    private CardValue group(Long id) {
        return groups.live(id).map(QuringGroup::getName).map(n -> CardValue.word("groupNamed", "name", n))
                .orElseGet(() -> CardValue.word("deletedGroup"));
    }

    private static CardValue waits(AskOrder.Step step) {
        return step == null ? null : switch (step.counts()) {
            case WORK -> CardValue.word("waits.WORK", "minutes", step.waitMinutes());
            case ALWAYS -> CardValue.word("waits.ALWAYS", "minutes", step.waitMinutes());
            case UNREAD -> CardValue.word("waits.UNREAD", "minutes", step.waitMinutes());
        };
    }

    private static CardValue hoursSaid(AskOrder.WorkHours h) {
        return h == null ? null : SystemAdminArea.said(hours(h), String.join(", ", h.days().stream()
                .map(d -> CardValue.code("day", WorkDays.code(d)).said()).toList()) + " " + clock(h.from()) + "-"
                + clock(h.to()) + " " + h.zone());
    }

    private static String hours(AskOrder.WorkHours h) {
        return h == null ? null : String.join(", ", h.days().stream().map(WorkDays::code).toList()) + " "
                + clock(h.from()) + "-" + clock(h.to()) + " " + h.zone();
    }

    private static String clock(int minutes) {
        return "%02d:%02d".formatted(minutes / 60, minutes % 60);
    }

    private static <T> T guard(Supplier<T> work) {
        try {
            return work.get();
        } catch (AskOrders.Refused e) {
            throw SettingRefusal.forbidden(e.getMessage());
        } catch (AskOrders.Rejected e) {
            throw e.missing() ? SettingRefusal.missing(e.getMessage()) : SettingRefusal.invalid(e.getMessage());
        }
    }
}
