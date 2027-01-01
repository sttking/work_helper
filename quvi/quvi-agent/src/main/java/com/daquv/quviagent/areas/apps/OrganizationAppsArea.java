package com.daquv.quviagent.areas.apps;

import static com.daquv.quviagent.areas.AreaSupport.changeNamed;
import static com.daquv.quviagent.areas.AreaSupport.has;
import static com.daquv.quviagent.areas.AreaSupport.jsonFile;
import static com.daquv.quviagent.areas.AreaSupport.list;
import static com.daquv.quviagent.areas.AreaSupport.require;
import static com.daquv.quviagent.areas.AreaSupport.requireId;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.apps.AppAdmin;
import com.daquv.quviagent.apps.AppIcons;
import com.daquv.quviagent.areas.SettingEdit;
import com.daquv.quviagent.areas.SettingField;
import com.daquv.quviagent.areas.SettingPlan;
import com.daquv.quviagent.areas.SettingRefusal;
import com.daquv.quviagent.relay.CardSecrets;
import com.daquv.quviagent.relay.CardValue;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.words.Words;

/** 조직 앱 — 주인 없이 그 {@code needs} 가 가리키는 사람 모두에게 보이는 앱을 올리고 바꾸고 지운다. 게시 권한이 있는 사람만 쓴다. */
@Component
class OrganizationAppsArea extends AppsArea {

    OrganizationAppsArea(AppAdmin admin) {
        super(admin);
    }

    @Override
    public String name() {
        return "organization-apps";
    }

    @Override
    public String summary() {
        return "Organization apps, which everyone their needs reach can open: publish one from a JSON bundle attached to "
                + "the conversation (add), replace one or change its icon or the voice that speaks there (update), delete one (delete). Needs the publish permission";
    }

    @Override
    public String screen() {
        return "Apps, organization apps";
    }

    @Override
    public boolean mayEdit(String person) {
        return admin.mayPublish(person);
    }

    @Override
    public Set<String> ops() {
        return Set.of("add", "update", "delete");
    }

    @Override
    public List<SettingField> fields() {
        List<SettingField> fields = new ArrayList<>(List.of(SettingField.of("file", "string", "add and update: the app's JSON bundle file name as ls shows it, "
                + "attached to this conversation. An update that only changes the icon or the voice has none"),
                SettingField.of("icon", "string", "update without a file: the picture beside the app's name wherever it is "
                        + "listed — the one that says what the app is about").oneOf(AppIcons.NAMES)));
        fields.addAll(voiceFields("update without a file"));
        return fields;
    }

    @Override
    public Object read(String person) {
        return admin.shown(person).stream().filter(r -> r.ownerUserId() == null).toList();
    }

    @Override
    public SettingPlan plan(String person, SettingEdit edit) {
        List<ConfirmCard.Change> changes = list();
        switch (edit.op()) {
            case "add" -> {
                String file = require(edit, "file");
                jsonFile(edit, file, MAX_APP_BYTES);
                changes.add(changeNamed("organization app", Words.say("card.item.app.organization"), null,
                        CardValue.word("market.fromFile", "file", file)));
                return new SettingPlan(null, changes, Words.say("card.app.needsReach"), null);
            }
            case "update" -> {
                String id = organization(person, requireId(edit));
                String name = appNames(person).getOrDefault(id, id);
                Map<String, String> wanted = manifestChanges(edit);
                if (!wanted.isEmpty()) {
                    if (has(edit, "file")) {
                        throw SettingRefusal.invalid("the file carries its own icon and voice — send 'file' or the others, not both");
                    }
                    AppAdmin.Row now = admin.shown(person).stream().filter(r -> r.id().equals(id)).findFirst().orElseThrow();
                    changes.addAll(shownChanges(person, now, wanted));
                    return SettingPlan.of(name, changes);
                }
                String file = require(edit, "file");
                jsonFile(edit, file, MAX_APP_BYTES);
                changes.add(changeNamed("bundle of " + id, Words.say("card.item.market.content"),
                        CardValue.word("app.publishedContent"),
                        CardValue.word("market.fromFile", "file", file)));
                return SettingPlan.of(name, changes);
            }
            case "delete" -> {
                String id = organization(person, requireId(edit));
                changes.add(changeNamed(id, Words.say("card.item.app.organization"), CardValue.word("app.published"),
                        CardValue.word("deleted")));
                return new SettingPlan(appNames(person).getOrDefault(id, id), changes, Words.say("card.app.goesFromAll"),
                        null);
            }
            default -> throw SettingRefusal.invalid("not a write of this area");
        }
    }

    @Override
    public Object apply(String person, SettingEdit edit, CardSecrets secrets) {
        return guarded(() -> switch (edit.op()) {
            case "add" -> admin.publish(person, jsonFile(edit, require(edit, "file"), MAX_APP_BYTES));
            case "update" -> !manifestChanges(edit).isEmpty()
                    ? admin.changeManifest(person, organization(person, requireId(edit)), manifestChanges(edit))
                    : admin.replaceOrganizationApp(person, organization(person, requireId(edit)),
                    jsonFile(edit, require(edit, "file"), MAX_APP_BYTES));
            case "delete" -> {
                admin.delete(person, organization(person, requireId(edit)));
                yield "deleted";
            }
            default -> throw SettingRefusal.invalid("not a write of this area");
        });
    }

    private String organization(String person, String id) {
        if (admin.shown(person).stream().noneMatch(r -> r.ownerUserId() == null && r.id().equals(id))) {
            throw SettingRefusal.invalid("no organization app '" + id + "'");
        }
        return id;
    }
}
