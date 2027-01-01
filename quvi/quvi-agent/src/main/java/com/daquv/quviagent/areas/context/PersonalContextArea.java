package com.daquv.quviagent.areas.context;

import static com.daquv.quviagent.areas.AreaSupport.change;
import static com.daquv.quviagent.areas.AreaSupport.changeNamed;
import static com.daquv.quviagent.areas.AreaSupport.changed;
import static com.daquv.quviagent.areas.AreaSupport.changedNamed;
import static com.daquv.quviagent.areas.AreaSupport.has;
import static com.daquv.quviagent.areas.AreaSupport.list;
import static com.daquv.quviagent.areas.AreaSupport.require;
import static com.daquv.quviagent.areas.AreaSupport.requireId;
import static com.daquv.quviagent.areas.AreaSupport.text;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.areas.CardTimes;
import com.daquv.quviagent.areas.SettingArea;
import com.daquv.quviagent.areas.SettingBundle;
import com.daquv.quviagent.areas.SettingEdit;
import com.daquv.quviagent.areas.SettingField;
import com.daquv.quviagent.areas.SettingPlan;
import com.daquv.quviagent.areas.SettingRefusal;
import com.daquv.quviagent.contract.CustomContextApi;
import com.daquv.quviagent.customcontext.CustomContextAdmin;
import com.daquv.quviagent.customcontext.CustomContextKind;
import com.daquv.quviagent.customcontext.CustomContextRejected;
import com.daquv.quviagent.customcontext.CustomContexts;
import com.daquv.quviagent.relay.CardSecrets;
import com.daquv.quviagent.relay.CardValue;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.words.Words;

/**
 * 내 Memory·Skill 화면 — 자기 항목을 만들고 고치고 켜고 끄고 지우고, commit 을 찍고 되돌린다. 소유자는 늘 이 턴을 연 사람이다.
 * 이 턴에 실리지 않는 항목(꺼진 것·실릴 자리가 다른 것)까지 닿는 자리다.
 */
@Component
class PersonalContextArea implements SettingArea {

    static final SettingField LOAD_HERE = SettingField.of("loadHere", "boolean", "update only, true, without other "
            + "fields: make an item that notLoading reports with PLACEMENT load here. It stops being placed elsewhere");

    static final String CONDITION = "card.item.context.description";

    private final CustomContextAdmin admin;
    private final CustomContexts contexts;

    PersonalContextArea(CustomContextAdmin admin, CustomContexts contexts) {
        this.admin = admin;
        this.contexts = contexts;
    }

    @Override
    public String name() {
        return "personal-context";
    }

    @Override
    public SettingBundle bundle() {
        return SettingBundle.CONTEXT;
    }

    @Override
    public String summary() {
        return "All of the person's own Memory and Skills, those that are off or do not load included: create one (add), "
                + "turn one on or off (enable, disable), change or delete one (update, delete — a commit of all their items "
                + "is taken just before), take a commit of all their items (run) or restore one (restore — the id is the "
                + "commit's id, elsewhere the item's). notLoading lists items that are on but do not load: for missing = "
                + "PLACEMENT, update with loadHere = true makes the item load here. An item that is on and loads here can "
                + "also be changed by name with EditContext and DeleteContext without an area. enabled = false: "
                + "a System Admin turned personal items off for the deployment, so none load and add is refused";
    }

    @Override
    public String screen() {
        return "My Memory and Skills";
    }

    @Override
    public boolean mayRead(String person) {
        return admin.usable(person);
    }

    @Override
    public boolean mayEdit(String person) {
        return mayRead(person);
    }

    @Override
    public Set<String> ops() {
        return Set.of("add", "update", "enable", "disable", "delete", "run", "restore");
    }

    @Override
    public List<SettingField> fields() {
        return List.of(
                SettingField.of("kind", "string", "add only: memory or skill").oneOf(List.of("MEMORY", "SKILL")),
                SettingField.of("name", "string", "The item's name"),
                SettingField.of("description", "string", "When a skill applies"),
                SettingField.of("body", "string", "The text that loads"),
                LOAD_HERE);
    }

    @Override
    public Object read(String person) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("enabled", contexts.personalEnabled());
        value.put("items", contexts.personal(person));
        value.put("notLoading", contexts.notLoading(person));
        value.put("commits", guard(() -> admin.commitLog(person)));
        return value;
    }

    @Override
    public SettingPlan plan(String person, SettingEdit edit) {
        List<ConfirmCard.Change> changes = list();
        switch (edit.op()) {
            case "add" -> {
                requireEnabled();
                changes.add(change("kind", null, CardValue.code("kind", require(edit, "kind"))));
                changes.add(change("name", null, require(edit, "name")));
                changes.add(condition(null, text(edit, "description")));
                changes.add(change("body", null, text(edit, "body")));
                return new SettingPlan(item(text(edit, "kind"), text(edit, "name")), changes,
                        turnsOther(text(edit, "kind")), null);
            }
            case "update" -> {
                CustomContextApi.Item now = find(person, edit);
                contentChanges(changes, now, edit);
                SettingPlan plan = SettingPlan.of(item(now), changes);
                return loadsHere(edit) ? plan.leading(Words.say("card.lead.personal-context.update.loadHere", "target", item(now)))
                        : plan;
            }
            case "delete" -> {
                CustomContextApi.Item now = find(person, edit);
                changes.add(change("item", now.name(), CardValue.word("deleted")));
                return SettingPlan.of(item(now), changes);
            }
            case "enable", "disable" -> {
                CustomContextApi.Item now = find(person, edit);
                boolean on = "enable".equals(edit.op());
                changes.add(change("on", now.on(), on));
                return new SettingPlan(item(now), changes, on ? turnsOther(now.kind()) : null, null);
            }
            case "run" -> {
                changes.add(change("commit", null, CardValue.word("commitNow")));
                return SettingPlan.of(null, changes);
            }
            case "restore" -> {
                String commit = commitName(person, requireId(edit));
                changes.add(change("items", CardValue.word("asTheyAre"), CardValue.word("asInCommit", "commit", commit)));
                return new SettingPlan(commit, changes, Words.say("card.effect.personal-context.restore"),
                        Words.say("card.warning.personal-context.restore"));
            }
            default -> throw SettingRefusal.invalid("not a write of this area");
        }
    }

    @Override
    public Object apply(String person, SettingEdit edit, CardSecrets secrets) {
        return guard(() -> switch (edit.op()) {
            case "add" -> admin.createOwn(person, new CustomContextApi.ItemInput(require(edit, "kind"),
                    require(edit, "name"), text(edit, "description"), text(edit, "body")));
            case "update" -> {
                if (loadsHere(edit)) {
                    yield new CustomContextApi.ActiveResult(admin.loadHereOwn(person, requireId(edit)));
                }
                CustomContextApi.Item now = find(person, edit);
                yield admin.editOwnByAgent(person, now.id(), has(edit, "name") ? text(edit, "name") : null,
                        has(edit, "description") ? text(edit, "description") : now.description(),
                        has(edit, "body") ? text(edit, "body") : now.body());
            }
            case "delete" -> {
                admin.deleteOwnByAgent(person, requireId(edit));
                yield "deleted";
            }
            case "enable", "disable" -> admin.activeOwn(person, requireId(edit), "enable".equals(edit.op()));
            case "run" -> admin.commit(person).map(c -> (Object) c).orElse("nothing changed since the last commit");
            case "restore" -> admin.restore(person, requireId(edit)).map(c -> (Object) c).orElse("restored");
            default -> throw SettingRefusal.invalid("not a write of this area");
        });
    }

    // 카드를 띄우기 전에 거절한다 — 눌러도 등록되지 않을 카드를 묻지 않는다.
    private void requireEnabled() {
        try {
            contexts.requirePersonalEnabled();
        } catch (CustomContextRejected e) {
            throw SettingRefusal.precondition(e.getMessage());
        }
    }

    private CustomContextApi.Item find(String person, SettingEdit edit) {
        String id = requireId(edit);
        return contexts.personal(person).stream().filter(i -> i.id().equals(id)).findFirst()
                .orElseThrow(() -> SettingRefusal.invalid("no such item of yours"));
    }

    /** {@code loadHere} 는 자리만 바꾼다 — 글과 함께 받으면 카드 한 장에 감사·commit 규칙이 다른 두 쓰기가 섞인다. */
    static boolean loadsHere(SettingEdit edit) {
        if (!has(edit, "loadHere")) {
            return false;
        }
        if (!Boolean.parseBoolean(text(edit, "loadHere")) || has(edit, "name") || has(edit, "description")
                || has(edit, "body")) {
            throw SettingRefusal.invalid("loadHere takes true and no other field of the item");
        }
        return true;
    }

    /** 카드의 문장에 설 항목 이름 — 종류와 이름. */
    static String item(CustomContextApi.Item item) {
        return item(item.kind(), item.name());
    }

    static String item(String kind, String name) {
        return CardValue.code("kind", kind).said() + " \"" + name + "\"";
    }

    /** memory 를 켜면 함께 일어나는 일 — skill 이면 null. */
    static String turnsOther(String kind) {
        return CustomContextKind.MEMORY.name().equalsIgnoreCase(kind) ? Words.say("card.effect.context.oneMemory") : null;
    }

    /** {@code description} 은 여기서 설명이 아니라 skill 의 적용 조건이다. */
    static ConfirmCard.Change condition(String from, String to) {
        return changeNamed("description", Words.say(CONDITION), from, to);
    }

    private String commitName(String person, String id) {
        return guard(() -> admin.commitLog(person)).stream().filter(c -> c.at() != null && id.equals(String.valueOf(c.id())))
                .findFirst().map(c -> id + " (" + CardTimes.text(c.at()) + ")").orElse(id);
    }

    static void contentChanges(List<ConfirmCard.Change> changes, CustomContextApi.Item now, SettingEdit edit) {
        if (loadsHere(edit)) {
            changes.add(change("loads", CardValue.word("notLoadedHere"), CardValue.word("loadedHere")));
            return;
        }
        if (has(edit, "name")) {
            changed(changes, "name", now.name(), text(edit, "name"));
        }
        if (has(edit, "description")) {
            changedNamed(changes, "description", Words.say(CONDITION), now.description(), text(edit, "description"));
        }
        if (has(edit, "body")) {
            changed(changes, "body", now.body(), text(edit, "body"));
        }
    }

    static <T> T guard(Supplier<T> call) {
        try {
            return call.get();
        } catch (CustomContextRejected e) {
            throw e.status() == 403 ? SettingRefusal.forbidden(e.getMessage()) : SettingRefusal.invalid(e.getMessage());
        }
    }
}
