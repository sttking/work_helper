package com.daquv.quviagent.areas.people;

import static com.daquv.quviagent.areas.AreaSupport.change;
import static com.daquv.quviagent.areas.AreaSupport.changed;
import static com.daquv.quviagent.areas.AreaSupport.list;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.account.Role;
import com.daquv.quviagent.areas.SettingEdit;
import com.daquv.quviagent.areas.SettingField;
import com.daquv.quviagent.areas.SettingPlan;
import com.daquv.quviagent.areas.SettingRefusal;
import com.daquv.quviagent.contract.GroupsApi;
import com.daquv.quviagent.group.Groups;
import com.daquv.quviagent.relay.CardSecrets;
import com.daquv.quviagent.relay.CardValue;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.words.Words;

/** 사람 화면의 Group 탭 — 만들기·이름·가입 조건·삭제, 구성원, 닿는 Universe, 제한. */
@Component
class GroupsArea extends PeopleArea {

    private final Groups groups;

    GroupsArea(Accounts accounts, Groups groups) {
        super(accounts);
        this.groups = groups;
    }

    @Override
    public String name() {
        return "groups";
    }

    @Override
    public String summary() {
        return "Groups: make, rename, set the join condition, delete; add or remove members; link Universes; set "
                + "restrictions (tools off, models allowed, tools that ask first, MCP Servers only its members meet, "
                + "features its members do not have: Messages, the market, announcements)";
    }

    @Override
    public String screen() {
        return "People, Groups tab";
    }

    @Override
    public boolean mayRead(String person) {
        return holdsAny(person, Role.ACCESS_ADMIN, Role.SYSTEM_ADMIN, Role.UNIVERSE_ADMIN);
    }

    @Override
    public boolean mayEdit(String person) {
        return holdsAny(person, Role.ACCESS_ADMIN, Role.SYSTEM_ADMIN, Role.UNIVERSE_ADMIN);
    }

    @Override
    public Set<String> ops() {
        return Set.of("add", "update", "delete");
    }

    @Override
    public List<SettingField> fields() {
        return List.of(
                SettingField.of("name", "string", "The Group's name"),
                SettingField.of("joinCondition", "string", "Who it admits by their Request Attributes; blank removes it"),
                SettingField.of("membersAdd", "list", "Account ids to add as direct members (Groups made here)"),
                SettingField.of("membersRemove", "list", "update only: account ids to remove from the direct members"),
                SettingField.of("universeIds", "list", "Universe ids the Group is linked to (replaces); an empty list unlinks all"),
                SettingField.of("toolsOff", "list", "Tools turned off for its members (replaces)"),
                SettingField.of("models", "list", "Registered model ids its members may choose (replaces)"),
                SettingField.of("toolsAsk", "list", "Tools that ask the person before each call (replaces); one whose server declares a preview asks for the call that runs, not for the preview. An orchestrator with a shell and subagents of its own cannot ask before "
                        + "using them, so there naming Bash or delegate turns them off"),
                SettingField.of("serversOnly", "list", "Registered names of MCP Servers that only members of this Group meet (replaces); everyone else's conversations go on as if they were not registered. A name may be given before the server is registered"),
                SettingField.of("featuresOff", "list", "Features turned off for its members (replaces); an empty list turns them all on. "
                        + "MESSAGES: finding people and the rooms people talk in, notice rooms too; nobody finds or invites them either. "
                        + "MARKET: the market, and what they picked from it. ANNOUNCEMENTS: the announcement on every screen and the update history. "
                        + "ORGANIZATION_CONTEXT: the organization's Memory and Skills, in their turns and in every list; their Groups' and their own stay. "
                        + "PERSONAL_MCP_SERVERS: registering MCP Servers for oneself; the ones registered stop being attached. "
                        + "CLOSED_SERVERS_IN_APPS: apps calling an MCP Server that serversOnly keeps from them; while it is on, an app they open still calls one"));
    }

    @Override
    public Object read(String person) {
        return groups.list(person).items();
    }

    @Override
    public Object detail(String person, String id) {
        return guarded(() -> groups.read(person, id));
    }

    @Override
    public SettingPlan plan(String person, SettingEdit edit) {
        List<ConfirmCard.Change> changes = list();
        switch (edit.op()) {
            case "add" -> {
                changes.add(change("name", null, require(edit, "name")));
                refuseUnused(edit, "membersRemove");
                changes.add(change("joinCondition", null, text(edit, "joinCondition")));
                changed(changes, "membersAdd", null, strings(edit, "membersAdd"));
                changed(changes, "universeIds", null, longs(edit));
                changed(changes, "toolsOff", null, strings(edit, "toolsOff"));
                changed(changes, "models", null, strings(edit, "models"));
                changed(changes, "toolsAsk", null, strings(edit, "toolsAsk"));
                changed(changes, "serversOnly", null, strings(edit, "serversOnly"));
                changed(changes, "featuresOff", null, codes("featuresOff", features(edit)));
                return SettingPlan.of(text(edit, "name"), changes);
            }
            case "update" -> {
                GroupsApi.Group now = guarded(() -> groups.read(person, requireId(edit)));
                if (edit.values().containsKey("name")) {
                    changed(changes, "name", now.name(), text(edit, "name"));
                }
                if (edit.values().containsKey("joinCondition")) {
                    changed(changes, "joinCondition", now.joinCondition(), text(edit, "joinCondition"));
                }
                if (edit.values().containsKey("membersAdd")) {
                    changes.add(change("membersAdd", null, strings(edit, "membersAdd")));
                }
                if (edit.values().containsKey("membersRemove")) {
                    changes.add(change("membersRemove", null, strings(edit, "membersRemove")));
                }
                if (edit.values().containsKey("universeIds")) {
                    changed(changes, "universeIds", now.universeIds(), longs(edit));
                }
                GroupsApi.Restrictions r = now.restrictions();
                if (edit.values().containsKey("toolsOff")) {
                    changed(changes, "toolsOff", r == null ? null : r.toolsOff(), strings(edit, "toolsOff"));
                }
                if (edit.values().containsKey("models")) {
                    changed(changes, "models", r == null ? null : r.models(), strings(edit, "models"));
                }
                if (edit.values().containsKey("toolsAsk")) {
                    changed(changes, "toolsAsk", r == null ? null : r.toolsAsk(), strings(edit, "toolsAsk"));
                }
                if (edit.values().containsKey("serversOnly")) {
                    changed(changes, "serversOnly", r == null ? null : r.serversOnly(),
                            strings(edit, "serversOnly"));
                }
                if (edit.values().containsKey("featuresOff")) {
                    changed(changes, "featuresOff", codes("featuresOff", r == null ? null : r.featuresOff()),
                            codes("featuresOff", features(edit)));
                }
                return SettingPlan.of(now.name(), changes);
            }
            case "delete" -> {
                GroupsApi.Group now = guarded(() -> groups.read(person, requireId(edit)));
                changes.add(change("group", now.name(), CardValue.word("deleted")));
                return new SettingPlan(now.name(), changes, Words.say("card.effect.groups.delete"),
                        Words.say("card.warning.groups.delete"));
            }
            default -> throw SettingRefusal.invalid("not a write of this area");
        }
    }

    @Override
    public Object apply(String person, SettingEdit edit, CardSecrets secrets) {
        return guarded(() -> switch (edit.op()) {
            case "add" -> groups.make(person, new GroupsApi.GroupInput(text(edit, "name"), text(edit, "joinCondition")),
                    strings(edit, "membersAdd"), longs(edit), new GroupsApi.Restrictions(strings(edit, "toolsOff"),
                            strings(edit, "models"), strings(edit, "toolsAsk"), strings(edit, "serversOnly"),
                            features(edit)));
            case "delete" -> {
                groups.delete(person, requireId(edit));
                yield "deleted";
            }
            case "update" -> groups.together(() -> update(person, edit));
            default -> throw SettingRefusal.invalid("not a write of this area");
        });
    }

    private GroupsApi.Group update(String person, SettingEdit edit) {
        String id = requireId(edit);
        GroupsApi.Group last = null;
        if (edit.values().containsKey("name") || edit.values().containsKey("joinCondition")) {
            last = groups.change(person, id, new GroupsApi.GroupInput(
                    edit.values().containsKey("name") ? text(edit, "name") : null,
                    edit.values().containsKey("joinCondition") ? text(edit, "joinCondition") : null));
        }
        if (edit.values().containsKey("membersAdd") || edit.values().containsKey("membersRemove")) {
            last = groups.members(person, id, new GroupsApi.MembersRequest(strings(edit, "membersAdd"),
                    strings(edit, "membersRemove")));
        }
        if (edit.values().containsKey("universeIds")) {
            last = groups.universes(person, id, new GroupsApi.UniversesRequest(longs(edit)));
        }
        if (edit.values().containsKey("toolsOff") || edit.values().containsKey("models")
                || edit.values().containsKey("toolsAsk") || edit.values().containsKey("serversOnly")
                || edit.values().containsKey("featuresOff")) {
            // 서비스는 칸 모두를 한 번에 저장한다 — 빠진 칸은 지금 값이다.
            GroupsApi.Restrictions now = groups.read(person, id).restrictions();
            last = groups.restrictions(person, id, new GroupsApi.Restrictions(
                    edit.values().containsKey("toolsOff") ? strings(edit, "toolsOff") : now == null ? null : now.toolsOff(),
                    edit.values().containsKey("models") ? strings(edit, "models") : now == null ? null : now.models(),
                    edit.values().containsKey("toolsAsk") ? strings(edit, "toolsAsk") : now == null ? null : now.toolsAsk(),
                    edit.values().containsKey("serversOnly") ? strings(edit, "serversOnly") : now == null ? null : now.serversOnly(),
                    edit.values().containsKey("featuresOff") ? features(edit) : null));
        }
        return last;
    }

    private static List<String> features(SettingEdit edit) {
        List<String> given = strings(edit, "featuresOff");
        return given == null ? null : guarded(() -> Groups.features(given));
    }

    private static List<Long> longs(SettingEdit edit) {
        List<String> given = strings(edit, "universeIds");
        List<Long> out = new ArrayList<>();
        for (String g : given == null ? List.<String>of() : given) {
            try {
                out.add(Long.valueOf(g));
            } catch (NumberFormatException e) {
                throw SettingRefusal.invalid("'universeIds' are Universe ids (numbers)");
            }
        }
        return out;
    }
}
