package com.daquv.quviagent.areas.apps;

import static com.daquv.quviagent.areas.AreaSupport.changeNamed;
import static com.daquv.quviagent.areas.AreaSupport.has;
import static com.daquv.quviagent.areas.AreaSupport.list;
import static com.daquv.quviagent.areas.AreaSupport.require;
import static com.daquv.quviagent.areas.AreaSupport.requireId;
import static com.daquv.quviagent.areas.AreaSupport.text;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.apps.AppAdmin;
import com.daquv.quviagent.apps.AppDataShares;
import com.daquv.quviagent.apps.AppIcons;
import com.daquv.quviagent.areas.SettingEdit;
import com.daquv.quviagent.areas.SettingField;
import com.daquv.quviagent.areas.SettingPlan;
import com.daquv.quviagent.areas.SettingRefusal;
import com.daquv.quviagent.contract.AppsApi.AppVoice;
import com.daquv.quviagent.relay.CardSecrets;
import com.daquv.quviagent.relay.CardValue;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.words.Words;
import com.fasterxml.jackson.annotation.JsonUnwrapped;

/** 사람이 가진 앱 — 누구에게 보일지와 아이콘·보이스 정하기, 내 것으로 복사하기, 지우기. 앱을 만들고 고치는 일은 캔버스가 한다. */
@Component
class MyAppsArea extends AppsArea {

    private final AppDataShares dataShares;

    MyAppsArea(AppAdmin admin, AppDataShares dataShares) {
        super(admin);
        this.dataShares = dataShares;
    }

    @Override
    public String name() {
        return "apps";
    }

    @Override
    public String summary() {
        return "The apps you can open: set who reads one of your own (update — personal, chosen accounts, Groups, or "
                + "everyone; its icon; the voice and the tone the voice speaks in there), copy one you can read into your own (add), delete one of your own (delete). Organization "
                + "apps are in organization-apps. A row with byRole is somebody else's app that was never shared with you and "
                + "that you read only as an operator: keep it apart, and never call it shared. A row with hidden is one you "
                + "hid from your list (hidden-apps)";
    }

    @Override
    public String screen() {
        return "Apps";
    }

    @Override
    public Set<String> ops() {
        return Set.of("add", "update", "delete");
    }

    @Override
    public List<SettingField> fields() {
        List<SettingField> fields = new ArrayList<>(List.of(
                SettingField.of("visibility", "string", "update: who reads the app; PERSONAL stops sharing; "
                        + "operators can still open it. "
                        + "Left out, it stays")
                        .oneOf(List.of("PERSONAL", "USERS", "GROUPS", "ALL")),
                SettingField.of("sharedWith", "array", "update with USERS: the account ids who read it, in full — the "
                        + "list replaces the earlier one"),
                SettingField.of("sharedWithGroups", "array", "update with GROUPS: the ids of the Groups whose members "
                        + "read it, in full — the list replaces the earlier one. ALL is for operators; an owner picks "
                        + "only Groups they belong to"),
                SettingField.of("icon", "string", "update: the picture beside the app's name wherever it is listed — "
                        + "the one that says what the app is about").oneOf(AppIcons.NAMES),
                SettingField.of("from", "string", "add only: the `id` of the app to copy into your own, "
                        + "or the alias of an app you picked from the market")));
        fields.addAll(voiceFields("update"));
        return fields;
    }

    @Override
    public Object read(String person) {
        return admin.shown(person);
    }

    @Override
    public Object detail(String person, String id) {
        AppAdmin.Row row = row(person, id);
        AppAdmin.Shared shared = row.ownerUserId() == null ? new AppAdmin.Shared(List.of(), List.of())
                : guarded(() -> admin.sharedWith(person, id));
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("app", row);
        value.put("sharedWith", shared.users());
        value.put("sharedWithGroups", shared.groups());
        AppVoice voice = guarded(() -> admin.voiceOf(person, id));
        if (voice != null) {
            value.put("voice", voice);
        }
        return value;
    }

    @Override
    public SettingPlan plan(String person, SettingEdit edit) {
        List<ConfirmCard.Change> changes = list();
        switch (edit.op()) {
            case "add" -> {
                String from = require(edit, "from");
                String source = admin.copyableName(person, from).orElseThrow(() -> noSuchApp(from));
                changes.add(changeNamed("a copy of " + source, Words.say("card.item.app.copy", "name", source), null,
                        CardValue.word("app.yours")));
                return SettingPlan.of(source, changes);
            }
            case "update" -> {
                AppAdmin.Row now = own(person, requireId(edit));
                Map<String, String> wantedOfManifest = manifestChanges(edit);
                if (!has(edit, "visibility") && wantedOfManifest.isEmpty()) {
                    throw SettingRefusal.missing("'visibility', 'icon', 'voiceName' or 'voiceTone' is required");
                }
                if (!wantedOfManifest.isEmpty()) {
                    if (!Boolean.TRUE.equals(now.writable())) {
                        throw SettingRefusal.forbidden("a shared app is changed in a copy of one's own");
                    }
                    changes.addAll(shownChanges(person, now, wantedOfManifest));
                }
                if (!has(edit, "visibility")) {
                    return SettingPlan.of(named(person, now), changes);
                }
                String wanted = text(edit, "visibility").strip().toUpperCase(Locale.ROOT);
                changes.add(changeNamed("who reads it", Words.say("card.item.visibility"),
                        CardValue.code("visibility", now.visibility()),
                        CardValue.code("visibility", wanted)));
                if (has(edit, "sharedWith")) {
                    changes.add(changeNamed("shared with", Words.say("card.item.sharedWith"),
                            people(guarded(() -> admin.sharedWith(person, now.id())).users()),
                                    people(strings(edit, "sharedWith"))));
                }
                if (has(edit, "sharedWithGroups")) {
                    changes.add(changeNamed("shared with Groups", Words.say("card.item.sharedWithGroups"),
                            groups(person, guarded(() -> admin.sharedWith(person, now.id())).groups()),
                            groups(person, strings(edit, "sharedWithGroups"))));
                }
                AppDataShares.Plan data = dataPlan(person, now.id(), edit);
                data.steps().forEach(s -> changes.add(changeNamed("Data Endpoint " + s.id(), s.label(), s.now(), s.to())));
                return new SettingPlan(named(person, now), changes, Words.say("card.app.reachChanges")
                        + ("PERSONAL".equals(wanted) ? " " + Words.say("card.app.personalNote") : "")
                        + (data.effect() == null ? "" : " " + data.effect()), data.warning());
            }
            case "delete" -> {
                AppAdmin.Row now = own(person, requireId(edit));
                changes.add(changeNamed(now.name(), Words.say("card.item.app"), person.equals(now.ownerUserId())
                        ? CardValue.word("app.yours") : CardValue.word("app.ownedBy", "owner", now.ownerUserId()),
                        CardValue.word("deleted")));
                return new SettingPlan(named(person, now), changes, Words.say("card.app.deletedForAll"), null);
            }
            default -> throw SettingRefusal.invalid("not a write of this area");
        }
    }

    @Override
    public Object apply(String person, SettingEdit edit, CardSecrets secrets) {
        return guarded(() -> switch (edit.op()) {
            case "add" -> admin.copyOf(person, require(edit, "from"));
            case "update" -> {
                String id = requireId(edit);
                Map<String, String> ofManifest = manifestChanges(edit);
                // 앱의 공유를 쓰기 전에 잰다 — 거둘 때 앞서 누구에게 열려 있었는지가 있어야 한다.
                AppDataShares.Plan data = has(edit, "visibility") ? dataPlan(person, id, edit) : null;
                // 거절될 수 있는 공유가 먼저다 — 거절된 요청이 아이콘만 바꿔 놓지 않게.
                AppAdmin.Row row = has(edit, "visibility") ? admin.shareTo(person, id, require(edit, "visibility"),
                        strings(edit, "sharedWith"), strings(edit, "sharedWithGroups")) : null;
                AppAdmin.Row after = ofManifest.isEmpty() ? row : admin.changeManifest(person, id, ofManifest);
                yield row == null ? after : new SharedApp(after, dataShares.apply(data, edit.gate()));
            }
            case "delete" -> {
                admin.delete(person, requireId(edit));
                yield "deleted";
            }
            default -> throw SettingRefusal.invalid("not a write of this area");
        });
    }

    private AppDataShares.Plan dataPlan(String person, String id, SettingEdit edit) {
        return dataShares.plan(person, id, text(edit, "visibility"), strings(edit, "sharedWith"),
                strings(edit, "sharedWithGroups"), edit.gate());
    }

    /** 공유된 앱 — 줄 그대로에, 함께 바뀐 Data Endpoint 와 그러지 못한 것을 얹는다. */
    record SharedApp(@JsonUnwrapped AppAdmin.Row app, @JsonUnwrapped AppDataShares.Outcome data) {
    }

    private AppAdmin.Row row(String person, String id) {
        return admin.shown(person).stream().filter(r -> r.id().equals(id)).findFirst()
                .orElseThrow(() -> noSuchApp(id));
    }

    private static SettingRefusal noSuchApp(String id) {
        return SettingRefusal.invalid("no such app: " + id);
    }

    private AppAdmin.Row own(String person, String id) {
        AppAdmin.Row row = row(person, id);
        if (row.ownerUserId() == null) {
            throw SettingRefusal.invalid("'" + id + "' is an organization app; use organization-apps");
        }
        return row;
    }

    /** 카드의 머리에 쓸 앱 이름 — 남의 앱이면 주인 계정을 함께 적는다. 운영자가 자기 앱으로 알고 누르지 않게. */
    private static String named(String person, AppAdmin.Row app) {
        return person.equals(app.ownerUserId()) ? app.name()
                : Words.say("card.app.named", "name", app.name(), "owner", app.ownerUserId());
    }

    private List<String> people(List<String> ids) {
        Map<String, String> names = admin.peopleNames();
        return ids.stream().map(id -> {
            String name = names.get(id);
            return name == null || name.isBlank() || name.equals(id) ? id : name + " (" + id + ")";
        }).toList();
    }

    private List<Object> groups(String person, List<String> ids) {
        Map<String, String> names = guarded(() -> admin.groupNames(person));
        return ids.stream().map(id -> names.containsKey(id) ? (Object) CardValue.coded(id, names.get(id)) : id).toList();
    }

    private static List<String> strings(SettingEdit edit, String field) {
        Object v = edit.value(field);
        if (v == null) {
            return List.of();
        }
        if (v instanceof List<?> items) {
            return items.stream().map(String::valueOf).toList();
        }
        throw SettingRefusal.invalid("'" + field + "' is a list of ids");
    }
}
