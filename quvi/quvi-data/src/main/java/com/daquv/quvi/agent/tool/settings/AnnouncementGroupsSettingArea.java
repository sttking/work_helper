package com.daquv.quvi.agent.tool.settings;

import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData.Change;
import com.daquv.quvi.dto.announcement.AnnouncementGroupDto;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.service.announcement.AnnouncementService;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Announcement 의 Group — Settings 화면 Announcement 탭의 Groups 표. 공지 목록과 따로 고치는 표라 영역도 따로다. */
@Component
public class AnnouncementGroupsSettingArea implements SettingArea {

    static final String NAME = "name";
    static final String TEMPLATE = "template";
    static final String COLLECT_IN_UPDATES = "collectInUpdates";

    // service 의 상한과 같다 — 넘으면 저장이 거절한다.
    private static final int MAX_LENGTH = 1000;

    private final AnnouncementService announcements;

    public AnnouncementGroupsSettingArea(AnnouncementService announcements) {
        this.announcements = announcements;
    }

    @Override
    public String name() {
        return "announcementGroups";
    }

    @Override
    public String summary() {
        return "Announcement groups: a name, a template that starts an announcement's text, and whether its "
                + "announcements are gathered in the chat screen's update history.";
    }

    @Override
    public String screen() {
        return "Settings screen (Announcement tab)";
    }

    @Override
    public Set<String> ops() {
        return Set.of(SettingEdit.ADD, SettingEdit.UPDATE, SettingEdit.DELETE);
    }

    @Override
    public List<SettingField> fields() {
        return List.of(
                SettingField.of(NAME, "string").requiredOnAdd().note("Unique, ignoring case"),
                SettingField.of(TEMPLATE, "string").note("The text an announcement of this group starts from, up to "
                        + MAX_LENGTH + " characters; empty = none"),
                SettingField.of(COLLECT_IN_UPDATES, "boolean").note("Its announcements, once up, are gathered in the "
                        + "chat screen's update history and kept past the limit on ended announcements"));
    }

    @Override
    public Object read(SettingScope scope) {
        return announcements.groups().stream().map(AnnouncementGroupsSettingArea::row).toList();
    }

    @Override
    public SettingPlan plan(SettingScope scope, SettingEdit edit) {
        List<AnnouncementGroupDto> groups = announcements.groups();
        if (SettingEdit.ADD.equals(edit.op())) {
            Draft d = draft(groups, edit, null);
            List<Change> changes = new ArrayList<>();
            changes.add(Change.of(NAME, null, d.name));
            if (d.template != null) {
                changes.add(Change.of(TEMPLATE, null, d.template));
            }
            changes.add(Change.of(COLLECT_IN_UPDATES, null, d.collectInUpdates));
            return SettingPlan.of(d.name, changes);
        }
        AnnouncementGroupDto group = find(groups, edit.id());
        if (SettingEdit.DELETE.equals(edit.op())) {
            return SettingPlan.of(group.name(), List.of(Change.deleted(group.name())))
                    .effect(Said.of("effect.announcementGroups.delete"));
        }
        Draft d = draft(groups, edit, group);
        List<Change> changes = new ArrayList<>();
        change(changes, NAME, group.name(), d.name);
        change(changes, TEMPLATE, group.template(), d.template);
        change(changes, COLLECT_IN_UPDATES, group.collectInUpdates(), d.collectInUpdates);
        return SettingPlan.of(group.name(), changes).effect(group.collectInUpdates() != d.collectInUpdates
                ? Said.of("effect.announcementGroups.collect") : null);
    }

    @Override
    public Object apply(SettingScope scope, SettingEdit edit, Map<String, String> secrets) {
        List<AnnouncementGroupDto> groups = announcements.groups();
        if (SettingEdit.ADD.equals(edit.op())) {
            Draft d = draft(groups, edit, null);
            return row(announcements.createGroup(d.name, d.template, d.collectInUpdates, scope.userId()));
        }
        AnnouncementGroupDto group = find(groups, edit.id());
        if (SettingEdit.DELETE.equals(edit.op())) {
            announcements.deleteGroup(group.id());
            return Map.of("deleted", group.id());
        }
        Draft d = draft(groups, edit, group);
        return row(announcements.updateGroup(group.id(), d.name, d.template, d.collectInUpdates, scope.userId()));
    }

    // service 의 updateGroup 은 세 칸을 다 받는다 — 주지 않은 칸은 저장된 값에서 채워야 지워지지 않는다.
    private record Draft(String name, String template, boolean collectInUpdates) {
    }

    private static Draft draft(List<AnnouncementGroupDto> groups, SettingEdit edit, AnnouncementGroupDto stored) {
        String name = edit.has(NAME) ? edit.text(NAME) : stored == null ? null : stored.name();
        name = name == null ? "" : name.strip();
        if (name.isEmpty()) {
            throw SettingRefusal.missing("name is required. Nothing was changed.");
        }
        String taken = name;
        groups.stream().filter(g -> stored == null || !g.id().equals(stored.id()))
                .filter(g -> g.name().equalsIgnoreCase(taken)).findFirst().ifPresent(g -> {
                    throw SettingRefusal.invalid("A group named " + g.name() + " already exists (id " + g.id()
                            + "). Nothing was changed.");
                });
        String template;
        if (edit.has(TEMPLATE)) {
            String given = edit.text(TEMPLATE);
            template = given == null || given.isBlank() ? null : given.strip();
        } else {
            template = stored == null ? null : stored.template();
        }
        if (template != null && template.length() > MAX_LENGTH) {
            throw SettingRefusal.invalid("template is " + template.length() + " characters; at most " + MAX_LENGTH
                    + ". Nothing was changed.");
        }
        boolean collect;
        if (edit.has(COLLECT_IN_UPDATES)) {
            if (!(edit.value(COLLECT_IN_UPDATES) instanceof Boolean b)) {
                throw SettingRefusal.invalid("collectInUpdates must be true or false. Nothing was changed.");
            }
            collect = b;
        } else {
            collect = stored != null && stored.collectInUpdates();
        }
        return new Draft(name, template, collect);
    }

    private static AnnouncementGroupDto find(List<AnnouncementGroupDto> groups, String id) {
        return groups.stream().filter(g -> String.valueOf(g.id()).equals(id)).findFirst()
                .orElseThrow(() -> SettingRefusal.notFound("announcement group", id));
    }

    private static Map<String, Object> row(AnnouncementGroupDto g) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", g.id());
        row.put(NAME, g.name());
        row.put(TEMPLATE, g.template());
        row.put(COLLECT_IN_UPDATES, g.collectInUpdates());
        return row;
    }

    private static void change(List<Change> out, String field, Object from, Object to) {
        if (!Objects.equals(from, to)) {
            out.add(Change.of(field, from, to));
        }
    }
}
