package com.daquv.quviagent.areas.apps;

import static com.daquv.quviagent.areas.AreaSupport.changeNamed;
import static com.daquv.quviagent.areas.AreaSupport.list;
import static com.daquv.quviagent.areas.AreaSupport.requireId;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.apps.AppAdmin;
import com.daquv.quviagent.areas.SettingEdit;
import com.daquv.quviagent.areas.SettingField;
import com.daquv.quviagent.areas.SettingPlan;
import com.daquv.quviagent.areas.SettingRefusal;
import com.daquv.quviagent.relay.CardSecrets;
import com.daquv.quviagent.relay.CardValue;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.words.Words;

/** 내 앱 칸의 핀 — 앱을 핀으로 달고 떼고 순서를 바꾼다. 남의 핀을 읽거나 바꾸는 길은 없다. */
@Component
class AppPinsArea extends AppsArea {

    AppPinsArea(AppAdmin admin) {
        super(admin);
    }

    @Override
    public String name() {
        return "app-pins";
    }

    @Override
    public String summary() {
        return "Your pinned apps: pin an app (add, id = the app's id), unpin one (delete) or change the order they stand in "
                + "in the sidebar (set). Reading lists your own pins in order, the app of your first screen, your hidden apps and "
                + "your folders";
    }

    @Override
    public String screen() {
        return "Apps, pins";
    }

    @Override
    public Set<String> ops() {
        return Set.of("set", "add", "delete");
    }

    @Override
    public List<SettingField> fields() {
        return List.of(SettingField.of("appIds", "array", "For set: the ids of the pinned apps, top first; a pin left out "
                + "keeps its place among the others"));
    }

    @Override
    public Object read(String person) {
        return guarded(() -> admin.mine(person));
    }

    @Override
    public SettingPlan plan(String person, SettingEdit edit) {
        List<String> now = guarded(() -> admin.mine(person)).pinned();
        List<ConfirmCard.Change> changes = list();
        if ("set".equals(edit.op())) {
            Map<String, String> names = appNames(person);
            List<String> wanted = appIds(edit);
            changes.add(changeNamed("order of the pinned apps", Words.say("card.item.appIds"), named(now, names),
                    named(wanted, names)));
            return new SettingPlan(null, changes, wanted.containsAll(now) ? null : Words.say("card.app.pinsLeftOut"), null);
        }
        String id = requireId(edit);
        CardValue before = now.contains(id) ? CardValue.word("app.pinned") : CardValue.word("app.notPinned");
        String pin = Words.say("card.item.app.pin");
        switch (edit.op()) {
            case "add" -> changes.add(changeNamed("pin of " + id, pin, before, CardValue.word("app.pinned")));
            case "delete" -> changes.add(changeNamed("pin of " + id, pin, before, CardValue.word("app.notPinned")));
            default -> throw SettingRefusal.invalid("not a write of this area");
        }
        return SettingPlan.of(appNames(person).getOrDefault(id, id), changes);
    }

    @Override
    public Object apply(String person, SettingEdit edit, CardSecrets secrets) {
        if ("set".equals(edit.op())) {
            return guarded(() -> admin.orderPins(person, appIds(edit)));
        }
        String id = requireId(edit);
        return guarded(() -> switch (edit.op()) {
            case "add" -> {
                admin.pinApp(person, id);
                yield "pinned";
            }
            case "delete" -> {
                admin.unpin(person, id);
                yield "unpinned";
            }
            default -> throw SettingRefusal.invalid("not a write of this area");
        });
    }

    private static List<String> appIds(SettingEdit edit) {
        if (!(edit.value("appIds") instanceof List<?> ids)) {
            throw SettingRefusal.missing("'appIds' is required: the ids of the pinned apps, top first");
        }
        return ids.stream().map(String::valueOf).toList();
    }
}
