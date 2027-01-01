package com.daquv.quviagent.areas.context;

import static com.daquv.quviagent.areas.AreaSupport.change;
import static com.daquv.quviagent.areas.AreaSupport.has;
import static com.daquv.quviagent.areas.AreaSupport.list;
import static com.daquv.quviagent.areas.AreaSupport.require;
import static com.daquv.quviagent.areas.AreaSupport.requireId;
import static com.daquv.quviagent.areas.AreaSupport.text;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.areas.SettingArea;
import com.daquv.quviagent.areas.SettingBundle;
import com.daquv.quviagent.areas.SettingEdit;
import com.daquv.quviagent.areas.SettingField;
import com.daquv.quviagent.areas.SettingPlan;
import com.daquv.quviagent.areas.SettingRefusal;
import com.daquv.quviagent.contract.CustomContextApi;
import com.daquv.quviagent.customcontext.CustomContextAdmin;
import com.daquv.quviagent.relay.CardSecrets;
import com.daquv.quviagent.relay.CardValue;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.words.Words;

/** 다른 사람의 Memory·Skill — 그 사람과 Universe 를 함께 닿는 Universe Admin 이 만들고, 고치고, 켜고 끄고, 지운다. 사람은 {@code owner} 로 가리킨다. */
@Component
class PeopleContextArea implements SettingArea {

    private final CustomContextAdmin admin;

    PeopleContextArea(CustomContextAdmin admin) {
        this.admin = admin;
    }

    @Override
    public String name() {
        return "people-context";
    }

    @Override
    public SettingBundle bundle() {
        return SettingBundle.CONTEXT;
    }

    @Override
    public String summary() {
        return "Another person's own Memory and Skills, for a Universe Admin of a Universe they share: read them with "
                + "id = the person's account id; change them with owner = the account id and id = the item's id";
    }

    @Override
    public String screen() {
        return "Memory and Skills, Person tab";
    }

    @Override
    public boolean mayRead(String person) {
        return admin.opensOthers(person);
    }

    @Override
    public Optional<String> closedBecause(String person) {
        return admin.adminWithoutUniverse(person) ? Optional.of("This person is a Universe Admin but reaches no Universe, "
                + "so there is nobody whose items they open. An Access Admin puts them in a Group that reaches one.")
                : Optional.empty();
    }

    @Override
    public boolean mayEdit(String person) {
        return admin.opensOthers(person);
    }

    @Override
    public Set<String> ops() {
        return Set.of("add", "update", "enable", "disable", "delete");
    }

    @Override
    public List<SettingField> fields() {
        return List.of(
                SettingField.required("owner", "string", "The person's account id"),
                SettingField.of("kind", "string", "add only: memory or skill").oneOf(List.of("MEMORY", "SKILL")),
                SettingField.of("name", "string", "The item's name (an admin may rename)"),
                SettingField.of("description", "string", "When a skill applies"),
                SettingField.of("body", "string", "The text that loads"),
                PersonalContextArea.LOAD_HERE);
    }

    @Override
    public Object read(String person) {
        return Map.of("hint", "Read one person's items with id set to their account id");
    }

    @Override
    public Object detail(String person, String id) {
        return PersonalContextArea.guard(() -> admin.personItems(person, id));
    }

    @Override
    public SettingPlan plan(String person, SettingEdit edit) {
        String owner = require(edit, "owner");
        List<ConfirmCard.Change> changes = list();
        if ("add".equals(edit.op())) {
            changes.add(change("kind", null, CardValue.code("kind", require(edit, "kind"))));
            changes.add(change("name", null, require(edit, "name")));
            // 적용 조건도 함께 저장된다 — 빠뜨리면 보이지 않은 글이 승인된다.
            if (text(edit, "description") != null) {
                changes.add(PersonalContextArea.condition(null, text(edit, "description")));
            }
            changes.add(change("body", null, text(edit, "body")));
            return new SettingPlan(itemOf(owner, PersonalContextArea.item(text(edit, "kind"), text(edit, "name"))), changes,
                    PersonalContextArea.turnsOther(text(edit, "kind")), null);
        }
        CustomContextApi.Item now = PersonalContextArea.guard(() -> admin.personItems(person, owner)).personal().stream()
                .filter(i -> i.id().equals(requireId(edit))).findFirst()
                .orElseThrow(() -> SettingRefusal.invalid("no such item of that person"));
        switch (edit.op()) {
            case "update" -> PersonalContextArea.contentChanges(changes, now, edit);
            case "enable", "disable" -> changes.add(change("on", now.on(), "enable".equals(edit.op())));
            case "delete" -> changes.add(change("item", now.name(), CardValue.word("deleted")));
            default -> throw SettingRefusal.invalid("not a write of this area");
        }
        String target = itemOf(owner, PersonalContextArea.item(now));
        SettingPlan plan = new SettingPlan(target, changes,
                "enable".equals(edit.op()) ? PersonalContextArea.turnsOther(now.kind()) : null, null);
        return "update".equals(edit.op()) && PersonalContextArea.loadsHere(edit)
                ? plan.leading(Words.say("card.lead.people-context.update.loadHere", "target", target)) : plan;
    }

    private static String itemOf(String owner, String item) {
        return Words.say("card.target.personItem", "owner", owner, "item", item);
    }

    @Override
    public Object apply(String person, SettingEdit edit, CardSecrets secrets) {
        String owner = require(edit, "owner");
        return PersonalContextArea.guard(() -> switch (edit.op()) {
            case "add" -> admin.createFor(person, owner, new CustomContextApi.ItemInput(require(edit, "kind"),
                    require(edit, "name"), text(edit, "description"), text(edit, "body")));
            case "update" -> {
                if (PersonalContextArea.loadsHere(edit)) {
                    yield new CustomContextApi.ActiveResult(admin.loadHereFor(person, owner, requireId(edit)));
                }
                CustomContextApi.Item now = admin.personItems(person, owner).personal().stream()
                        .filter(i -> i.id().equals(requireId(edit))).findFirst()
                        .orElseThrow(() -> SettingRefusal.invalid("no such item of that person"));
                yield admin.editForByAgent(person, owner, requireId(edit), new CustomContextApi.ContentInput(
                        has(edit, "name") ? text(edit, "name") : now.name(),
                        has(edit, "description") ? text(edit, "description") : now.description(),
                        has(edit, "body") ? text(edit, "body") : now.body()));
            }
            case "enable", "disable" -> admin.activeFor(person, owner, requireId(edit), "enable".equals(edit.op()));
            case "delete" -> {
                admin.deleteForByAgent(person, owner, requireId(edit));
                yield "deleted";
            }
            default -> throw SettingRefusal.invalid("not a write of this area");
        });
    }
}
