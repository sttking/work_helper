package com.daquv.quviagent.areas.settings;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.areas.SettingEdit;
import com.daquv.quviagent.areas.SettingField;
import com.daquv.quviagent.areas.SettingPlan;
import com.daquv.quviagent.areas.SettingRefusal;
import com.daquv.quviagent.contract.DeploymentSettingsApi;
import com.daquv.quviagent.relay.CardSecrets;
import com.daquv.quviagent.relay.CardValue;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.settings.DeploymentSettingsOperations;
import com.daquv.quviagent.settings.SettingPermissions;
import com.daquv.quviagent.settings.SettingRejectedException;
import com.daquv.quviagent.settings.SystemAdmins;
import com.daquv.quviagent.words.Words;

/** 설정 화면의 방 탭 — 사람끼리 나눈 말의 보관 일수와 에이전트가 방을 읽는가. */
@Component
class RoomsArea extends SystemAdminArea {

    private final DeploymentSettingsOperations settings;

    RoomsArea(SystemAdmins admins, DeploymentSettingsOperations settings) {
        super(admins);
        this.settings = settings;
    }

    @Override
    public String name() {
        return "rooms";
    }

    @Override
    Optional<String> delegatedTo() {
        return Optional.of(SettingPermissions.ROOM_SETTINGS_CONFIGURE);
    }

    @Override
    public String summary() {
        return "How long messages between people are kept in 1:1s, group chats and notice rooms, and whether agents read rooms";
    }

    @Override
    public String screen() {
        return "Deployment settings, Rooms";
    }

    @Override
    public Set<String> ops() {
        return Set.of("set");
    }

    @Override
    public List<SettingField> fields() {
        return List.of(
                SettingField.of("directDays", "number", "Days to keep messages in 1:1s; 0 keeps them forever"),
                SettingField.of("groupDays", "number", "Days to keep messages in group chats; 0 keeps them forever"),
                SettingField.of("noticeDays", "number", "Days to keep messages in notice rooms; 0 keeps them forever"),
                SettingField.of("agentsRead", "boolean", "Whether agents may read a room made from now on; rooms "
                        + "that exist keep their own choice"),
                SettingField.of("agentAccessRestricted", "boolean", "true: only those with the room settings "
                        + "permission change whether agents read one room; false: the people of the room do"));
    }

    @Override
    public Object read(String person) {
        return settings.rooms(person);
    }

    @Override
    public SettingPlan plan(String person, SettingEdit edit) {
        DeploymentSettingsApi.Rooms next = values(edit);
        DeploymentSettingsApi.Rooms now = settings.rooms(person);
        List<ConfirmCard.Change> changes = list();
        List<String> deletes = new ArrayList<>();
        days(changes, deletes, "directDays", now.directDays(), next.directDays());
        days(changes, deletes, "groupDays", now.groupDays(), next.groupDays());
        days(changes, deletes, "noticeDays", now.noticeDays(), next.noticeDays());
        if (next.agentsRead() != null) {
            changed(changes, "agentsRead", now.agentsRead(), next.agentsRead());
        }
        if (next.agentAccessRestricted() != null) {
            changed(changes, "agentAccessRestricted", now.agentAccessRestricted(), next.agentAccessRestricted());
        }
        return new SettingPlan(null, changes, Words.say("card.effect.rooms"),
                deletes.isEmpty() ? null : Words.say("card.warning.rooms", "rooms", String.join(", ", deletes)));
    }

    // 더 오래 두거나 지우지 않게 바꾸는 것은 새로 지우는 것이 없다.
    private static void days(List<ConfirmCard.Change> changes, List<String> deletes, String field, Integer now,
                             Integer next) {
        if (next == null) {
            return;
        }
        changed(changes, field, kept(now), kept(next));
        if (next > 0 && (now == null || now == 0 || next < now)) {
            String older = "card.value.older." + field;
            deletes.add(Words.say(older, "count", next));
        }
    }

    /** 보관 일수 — 0 은 지우지 않는다. */
    static CardValue kept(Integer days) {
        return days == null ? CardValue.none() : new CardValue(String.valueOf(days),
                days == 0 ? Words.say("card.value.keptForever") : Words.say("card.value.days", "count", days), false);
    }

    @Override
    public Object apply(String person, SettingEdit edit, CardSecrets secrets) {
        try {
            return settings.changeRooms(person, values(edit));
        } catch (SettingRejectedException e) {
            throw SettingRefusal.invalid(e.getMessage());
        } catch (SystemAdmins.Refused e) {
            throw SettingRefusal.forbidden(e.getMessage());
        }
    }

    private static DeploymentSettingsApi.Rooms values(SettingEdit edit) {
        DeploymentSettingsApi.Rooms next = new DeploymentSettingsApi.Rooms(
                integer("directDays", edit.value("directDays")), integer("groupDays", edit.value("groupDays")),
                integer("noticeDays", edit.value("noticeDays")), flag("agentsRead", edit.value("agentsRead")),
                flag("agentAccessRestricted", edit.value("agentAccessRestricted")));
        if (next.directDays() == null && next.groupDays() == null && next.noticeDays() == null
                && next.agentsRead() == null && next.agentAccessRestricted() == null) {
            throw SettingRefusal.missing("name at least one field to change");
        }
        return next;
    }
}
