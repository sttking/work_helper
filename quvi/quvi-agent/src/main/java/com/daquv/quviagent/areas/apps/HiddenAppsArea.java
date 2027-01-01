package com.daquv.quviagent.areas.apps;

import static com.daquv.quviagent.areas.AreaSupport.changeNamed;
import static com.daquv.quviagent.areas.AreaSupport.list;
import static com.daquv.quviagent.areas.AreaSupport.requireId;

import java.util.List;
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

/** 내 목록에서 숨긴 앱 — 공유받은 앱을 숨기고 다시 보이게 한다. 앱의 공유 범위와 남의 목록은 바뀌지 않는다. */
@Component
class HiddenAppsArea extends AppsArea {

    HiddenAppsArea(AppAdmin admin) {
        super(admin);
    }

    @Override
    public String name() {
        return "hidden-apps";
    }

    @Override
    public String summary() {
        return "The apps shared with you that you hid from your own list: hide one (add, id = the app's id) or show it again "
                + "(delete). It stays hidden until you show it, and nobody else's list and no sharing changes";
    }

    @Override
    public String screen() {
        return "Apps, hidden";
    }

    @Override
    public Set<String> ops() {
        return Set.of("add", "delete");
    }

    @Override
    public List<SettingField> fields() {
        return List.of();
    }

    @Override
    public Object read(String person) {
        return guarded(() -> admin.mine(person));
    }

    @Override
    public SettingPlan plan(String person, SettingEdit edit) {
        String id = requireId(edit);
        boolean hidden = guarded(() -> admin.mine(person)).hidden().contains(id);
        CardValue before = hidden ? CardValue.word("app.hidden") : CardValue.word("app.shown");
        String inList = Words.say("card.item.app.inList");
        List<ConfirmCard.Change> changes = list();
        switch (edit.op()) {
            case "add" -> changes.add(changeNamed(id + " in your list", inList, before, CardValue.word("app.hidden")));
            case "delete" -> changes.add(changeNamed(id + " in your list", inList, before, CardValue.word("app.shown")));
            default -> throw SettingRefusal.invalid("not a write of this area");
        }
        return SettingPlan.of(appNames(person).getOrDefault(id, id), changes);
    }

    @Override
    public Object apply(String person, SettingEdit edit, CardSecrets secrets) {
        String id = requireId(edit);
        return guarded(() -> switch (edit.op()) {
            case "add" -> {
                admin.hide(person, id);
                yield "hidden";
            }
            case "delete" -> {
                admin.unhide(person, id);
                yield "shown";
            }
            default -> throw SettingRefusal.invalid("not a write of this area");
        });
    }
}
