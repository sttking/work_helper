package com.daquv.quviagent.areas.settings;

import static com.daquv.quviagent.areas.AreaSupport.change;
import static com.daquv.quviagent.areas.AreaSupport.changeNamed;
import static com.daquv.quviagent.areas.AreaSupport.changed;
import static com.daquv.quviagent.areas.AreaSupport.flag;
import static com.daquv.quviagent.areas.AreaSupport.has;
import static com.daquv.quviagent.areas.AreaSupport.list;
import static com.daquv.quviagent.areas.AreaSupport.require;
import static com.daquv.quviagent.areas.AreaSupport.requireId;
import static com.daquv.quviagent.areas.AreaSupport.text;

import java.util.List;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.announcement.AnnouncementAdmin;
import com.daquv.quviagent.areas.SettingArea;
import com.daquv.quviagent.areas.SettingBundle;
import com.daquv.quviagent.areas.SettingEdit;
import com.daquv.quviagent.areas.SettingField;
import com.daquv.quviagent.areas.SettingPlan;
import com.daquv.quviagent.areas.SettingRefusal;
import com.daquv.quviagent.contract.AnnouncementsApi;
import com.daquv.quviagent.relay.CardSecrets;
import com.daquv.quviagent.relay.CardValue;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.words.Words;

/** 공지 화면의 그룹 — 공지에 채워질 틀과, 업데이트 내역에 모으는지. */
@Component
class AnnouncementGroupsArea implements SettingArea {

    private final AnnouncementAdmin admin;

    AnnouncementGroupsArea(AnnouncementAdmin admin) {
        this.admin = admin;
    }

    @Override
    public String name() {
        return "announcement-groups";
    }

    @Override
    public SettingBundle bundle() {
        return SettingBundle.SETTINGS;
    }

    @Override
    public String summary() {
        return "Announcement groups: a name, a template that fills the message, and whether the group's Announcements "
                + "make the update history. The id is the group's id";
    }

    @Override
    public String screen() {
        return "Announcements, groups";
    }

    @Override
    public boolean mayRead(String person) {
        return admin.mayWrite(person);
    }

    @Override
    public boolean mayEdit(String person) {
        return admin.mayWrite(person);
    }

    @Override
    public Set<String> ops() {
        return Set.of("add", "update", "delete");
    }

    @Override
    public List<SettingField> fields() {
        return List.of(
                SettingField.of("name", "string", "The group's name"),
                SettingField.of("template", "string", "Fills the message of a new Announcement of this group"),
                SettingField.of("collectInUpdates", "boolean", "Its Announcements make the update history and are kept"));
    }

    @Override
    public Object read(String person) {
        return AnnouncementsArea.guard(() -> admin.groups(person));
    }

    @Override
    public SettingPlan plan(String person, SettingEdit edit) {
        List<ConfirmCard.Change> changes = list();
        if ("add".equals(edit.op())) {
            changes.add(change("name", null, require(edit, "name")));
            changes.add(change("template", null, text(edit, "template")));
            changes.add(change("collectInUpdates", null, flag(edit, "collectInUpdates")));
            return SettingPlan.of(text(edit, "name"), changes);
        }
        AnnouncementsApi.AnnouncementGroup now = find(person, edit);
        if ("delete".equals(edit.op())) {
            changes.add(changeNamed("group", Words.say("card.item.announcement-groups.group"), now.name(),
                    CardValue.word("deleted")));
            return new SettingPlan(now.name(), changes, null, Words.say("card.warn.announcement-groups.delete"));
        }
        AnnouncementsApi.AnnouncementGroupInput in = input(edit, now);
        changed(changes, "name", now.name(), in.name());
        changed(changes, "template", now.template(), in.template());
        changed(changes, "collectInUpdates", now.collectInUpdates(), in.collectInUpdates());
        return SettingPlan.of(now.name(), changes);
    }

    @Override
    public Object apply(String person, SettingEdit edit, CardSecrets secrets) {
        return AnnouncementsArea.guard(() -> switch (edit.op()) {
            case "add" -> admin.createGroup(person, input(edit, null));
            case "update" -> admin.updateGroup(person, Long.parseLong(requireId(edit)), input(edit, find(person, edit)));
            case "delete" -> {
                admin.deleteGroup(person, Long.parseLong(requireId(edit)));
                yield "deleted";
            }
            default -> throw SettingRefusal.invalid("not a write of this area");
        });
    }

    private AnnouncementsApi.AnnouncementGroup find(String person, SettingEdit edit) {
        String id = requireId(edit);
        return AnnouncementsArea.guard(() -> admin.groups(person)).stream()
                .filter(g -> String.valueOf(g.id()).equals(id)).findFirst()
                .orElseThrow(() -> SettingRefusal.invalid("no such Announcement group"));
    }

    private static AnnouncementsApi.AnnouncementGroupInput input(SettingEdit edit, AnnouncementsApi.AnnouncementGroup now) {
        return new AnnouncementsApi.AnnouncementGroupInput(
                has(edit, "name") ? text(edit, "name") : now == null ? null : now.name(),
                has(edit, "template") ? text(edit, "template") : now == null ? null : now.template(),
                has(edit, "collectInUpdates") ? flag(edit, "collectInUpdates")
                        : now != null && Boolean.TRUE.equals(now.collectInUpdates()));
    }
}
