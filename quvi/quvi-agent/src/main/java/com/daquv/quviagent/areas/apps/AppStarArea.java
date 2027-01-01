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
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.words.Words;

/** 내 첫 화면 — 로그인하면 열리는 앱 하나를 정하고 푼다. */
@Component
class AppStarArea extends AppsArea {

    AppStarArea(AppAdmin admin) {
        super(admin);
    }

    @Override
    public String name() {
        return "app-star";
    }

    @Override
    public String summary() {
        return "Your first screen, 첫 화면 in Korean: the one app that opens when you sign in. Set it (set, id = the app's id; "
                + "it replaces the earlier one) or have none (delete)";
    }

    @Override
    public String screen() {
        return "Apps, first screen";
    }

    @Override
    public Set<String> ops() {
        return Set.of("set", "delete");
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
        String now = guarded(() -> admin.mine(person)).starred();
        Map<String, String> names = appNames(person);
        String wanted = switch (edit.op()) {
            case "set" -> requireId(edit);
            case "delete" -> null;
            default -> throw SettingRefusal.invalid("not a write of this area");
        };
        List<ConfirmCard.Change> changes = list();
        changes.add(changeNamed("first screen", Words.say("card.item.app.first"), now == null ? null
                : names.getOrDefault(now, now),
                wanted == null ? null : names.getOrDefault(wanted, wanted)));
        return SettingPlan.of(wanted == null ? null : names.getOrDefault(wanted, wanted), changes);
    }

    @Override
    public Object apply(String person, SettingEdit edit, CardSecrets secrets) {
        return guarded(() -> switch (edit.op()) {
            case "set" -> {
                admin.star(person, requireId(edit));
                yield "set as the first screen";
            }
            case "delete" -> {
                admin.unstar(person);
                yield "no first screen";
            }
            default -> throw SettingRefusal.invalid("not a write of this area");
        });
    }
}
