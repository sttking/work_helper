package com.daquv.quviagent.areas.settings;

import static com.daquv.quviagent.areas.AreaSupport.change;
import static com.daquv.quviagent.areas.AreaSupport.changeNamed;
import static com.daquv.quviagent.areas.AreaSupport.changed;
import static com.daquv.quviagent.areas.AreaSupport.flag;
import static com.daquv.quviagent.areas.AreaSupport.has;
import static com.daquv.quviagent.areas.AreaSupport.list;
import static com.daquv.quviagent.areas.AreaSupport.longOf;
import static com.daquv.quviagent.areas.AreaSupport.require;
import static com.daquv.quviagent.areas.AreaSupport.requireId;
import static com.daquv.quviagent.areas.AreaSupport.text;

import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.announcement.AnnouncementAdmin;
import com.daquv.quviagent.announcement.Announcements;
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

/** 공지 화면 — 모든 사람의 화면에 뜨는 공지를 쓰고, 고치고, 내리고, 지운다. 권한 {@code quring.announcement.write} 을 가진 사람만. */
@Component
class AnnouncementsArea implements SettingArea {

    private final AnnouncementAdmin admin;

    AnnouncementsArea(AnnouncementAdmin admin) {
        this.admin = admin;
    }

    @Override
    public String name() {
        return "announcements";
    }

    @Override
    public SettingBundle bundle() {
        return SettingBundle.SETTINGS;
    }

    @Override
    public String summary() {
        return "Announcements every signed-in person sees as a banner: write one (up now or scheduled), change it, "
                + "take it down (disable) or delete it. The id is the Announcement's id";
    }

    @Override
    public String screen() {
        return "Announcements";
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
        return Set.of("add", "update", "disable", "delete");
    }

    @Override
    public List<SettingField> fields() {
        return List.of(
                SettingField.of("message", "string", "The words shown"),
                SettingField.of("level", "string", "info (the default) or warning").oneOf(List.of("info", "warning")),
                SettingField.of("startsAt", "string", "ISO-8601 instant it goes up; now when left out"),
                SettingField.of("endsAt", "string", "ISO-8601 instant it comes down; until taken down when left out"),
                SettingField.of("groupId", "number", "An Announcement group's id (see the announcement-groups area)"));
    }

    @Override
    public Object read(String person) {
        return guard(() -> admin.rows(person));
    }

    @Override
    public SettingPlan plan(String person, SettingEdit edit) {
        List<ConfirmCard.Change> changes = list();
        switch (edit.op()) {
            case "add" -> {
                changes.add(change("message", null, require(edit, "message")));
                changes.add(change("level", null,
                        CardValue.code("level", has(edit, "level") ? text(edit, "level") : "info")));
                changes.add(change("startsAt", null, has(edit, "startsAt") ? text(edit, "startsAt")
                        : CardValue.word("onceApproved")));
                changes.add(change("endsAt", null, ends(text(edit, "endsAt"))));
                if (longOf(edit, "groupId") != null) {
                    changes.add(change("group", null, group(person, longOf(edit, "groupId"))));
                }
                return new SettingPlan(null, changes, Words.say("card.effect.announcements.add"), null);
            }
            case "update" -> {
                AnnouncementsApi.AnnouncementItem now = find(person, edit);
                merged(person, changes, edit, now);
                if (!changes.isEmpty() && changes.stream().noneMatch(c -> "message".equals(c.target()))) {
                    changes.add(change("message", now.message(), now.message()).unchanged());
                }
                return SettingPlan.of(String.valueOf(now.id()), changes);
            }
            case "disable" -> {
                AnnouncementsApi.AnnouncementItem now = find(person, edit);
                changes.add(ending(now, "takenDown"));
                return SettingPlan.of(String.valueOf(now.id()), changes);
            }
            case "delete" -> {
                AnnouncementsApi.AnnouncementItem now = find(person, edit);
                changes.add(ending(now, "deleted"));
                return SettingPlan.of(String.valueOf(now.id()), changes);
            }
            default -> throw SettingRefusal.invalid("not a write of this area");
        }
    }

    @Override
    public Object apply(String person, SettingEdit edit, CardSecrets secrets) {
        return guard(() -> switch (edit.op()) {
            case "add" -> admin.create(person, input(edit, null));
            case "update" -> admin.update(person, Long.parseLong(requireId(edit)), input(edit, find(person, edit)));
            case "disable" -> admin.end(person, Long.parseLong(requireId(edit)));
            case "delete" -> {
                admin.delete(person, Long.parseLong(requireId(edit)));
                yield "deleted";
            }
            default -> throw SettingRefusal.invalid("not a write of this area");
        });
    }

    private AnnouncementsApi.AnnouncementItem find(String person, SettingEdit edit) {
        String id = requireId(edit);
        return guard(() -> admin.rows(person)).stream().map(AnnouncementsApi.AnnouncementRow::item)
                .filter(i -> String.valueOf(i.id()).equals(id)).findFirst()
                .orElseThrow(() -> SettingRefusal.invalid("no such Announcement"));
    }

    private static ConfirmCard.Change ending(AnnouncementsApi.AnnouncementItem now, String how) {
        return changeNamed("Announcement " + now.id(), Words.say("card.item.message"), now.message(), CardValue.word(how));
    }

    private static CardValue ends(String at) {
        return SystemAdminArea.orWord(at, "untilTakenDown");
    }

    private CardValue group(String person, Long id) {
        return id == null ? CardValue.none() : guard(() -> admin.groups(person)).stream().filter(g -> id.equals(g.id()))
                .findFirst().map(g -> CardValue.coded(id, g.name())).orElseGet(() -> CardValue.of(id));
    }

    private void merged(String person, List<ConfirmCard.Change> changes, SettingEdit edit,
                        AnnouncementsApi.AnnouncementItem now) {
        AnnouncementsApi.AnnouncementInput in = input(edit, now);
        changed(changes, "message", now.message(), in.message());
        changed(changes, "level", CardValue.code("level", now.level()), CardValue.code("level", in.level()));
        changed(changes, "startsAt", now.startsAt(), in.startsAt());
        changed(changes, "endsAt", ends(now.endsAt()), ends(in.endsAt()));
        changed(changes, "group", group(person, now.groupId()), group(person, in.groupId()));
    }

    // 화면은 한 번에 통째로 저장한다 — 빠진 칸은 지금 값이다.
    private static AnnouncementsApi.AnnouncementInput input(SettingEdit edit, AnnouncementsApi.AnnouncementItem now) {
        return new AnnouncementsApi.AnnouncementInput(
                has(edit, "groupId") ? longOf(edit, "groupId") : now == null ? null : now.groupId(),
                has(edit, "level") ? text(edit, "level") : now == null ? null : now.level(),
                has(edit, "message") ? text(edit, "message") : now == null ? null : now.message(),
                has(edit, "startsAt") ? text(edit, "startsAt") : now == null ? null : now.startsAt(),
                has(edit, "endsAt") ? text(edit, "endsAt") : now == null ? null : now.endsAt());
    }

    static <T> T guard(Supplier<T> call) {
        try {
            return call.get();
        } catch (AnnouncementAdmin.Refused e) {
            throw SettingRefusal.forbidden(e.getMessage());
        } catch (Announcements.Rejected e) {
            throw e.status() == 403 ? SettingRefusal.forbidden(e.getMessage()) : SettingRefusal.invalid(e.getMessage());
        }
    }
}
