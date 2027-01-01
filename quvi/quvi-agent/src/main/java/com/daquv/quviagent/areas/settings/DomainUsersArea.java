package com.daquv.quviagent.areas.settings;

import static com.daquv.quviagent.areas.AreaSupport.changeNamed;
import static com.daquv.quviagent.areas.AreaSupport.list;
import static com.daquv.quviagent.areas.AreaSupport.require;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.areas.SettingArea;
import com.daquv.quviagent.areas.SettingBundle;
import com.daquv.quviagent.areas.SettingEdit;
import com.daquv.quviagent.areas.SettingField;
import com.daquv.quviagent.areas.SettingPlan;
import com.daquv.quviagent.areas.SettingRefusal;
import com.daquv.quviagent.relay.CardSecrets;
import com.daquv.quviagent.relay.CardValue;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.remotedir.ServerManagers;
import com.daquv.quviagent.words.Words;

/** 서버 화면의 고객사 도메인 사람 목록 — 도메인 관리자가 더하고 뺀다. */
@Component
class DomainUsersArea implements SettingArea {

    private final ServerManagers managers;

    DomainUsersArea(ServerManagers managers) {
        this.managers = managers;
    }

    @Override
    public String name() {
        return "domain-users";
    }

    @Override
    public SettingBundle bundle() {
        return SettingBundle.SETTINGS;
    }

    @Override
    public String summary() {
        return "Who may use each customer domain: every domain manager always, and the people a domain manager added. Add "
                + "a person to a domain's list or remove one; the domain's own settings are the deployment's files and stay "
                + "read only";
    }

    @Override
    public String screen() {
        return "Servers, a customer domain";
    }

    @Override
    public boolean mayRead(String person) {
        return managers.managesDomains(person);
    }

    @Override
    public boolean mayEdit(String person) {
        return mayRead(person);
    }

    @Override
    public Set<String> ops() {
        return Set.of("add", "delete");
    }

    @Override
    public List<SettingField> fields() {
        return List.of(
                SettingField.required("domain", "string", "The customer domain's name"),
                SettingField.required("userId", "string", "The account id of the person to add or remove"));
    }

    @Override
    public Object read(String person) {
        return managers.view(person).rows().stream().filter(r -> r.customer() != null).map(r -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("domain", r.customer().name());
            row.put("managers", r.customer().users().always().stream().map(ServerManagers.Person::userId).toList());
            row.put("added", r.customer().users().added().stream()
                    .map(p -> p.gone() ? p.userId() + " (can no longer sign in)" : p.userId()).toList());
            return row;
        }).toList();
    }

    @Override
    public SettingPlan plan(String person, SettingEdit edit) {
        String domain = require(edit, "domain");
        String userId = require(edit, "userId");
        ServerManagers.DomainUsers now = managers.domainUsers(person, domain)
                .orElseThrow(() -> SettingRefusal.invalid("no customer domain named '" + domain + "'"));
        boolean listed = now.added().stream().anyMatch(p -> p.userId().equals(userId));
        List<ConfirmCard.Change> changes = list();
        if ("delete".equals(edit.op())) {
            if (!listed) {
                throw SettingRefusal.invalid("'" + userId + "' is not on the list of " + domain);
            }
            String who = now.added().stream().filter(p -> p.userId().equals(userId)).findFirst()
                    .map(p -> SystemAdminArea.named(userId, p.name())).orElse(userId);
            changes.add(row(domain, userId, who, CardValue.word("deleted")));
            return new SettingPlan(domain, changes, Words.say("card.effect.domain-users.delete", "target", domain), null);
        }
        if (listed || now.always().stream().anyMatch(p -> p.userId().equals(userId))) {
            throw SettingRefusal.invalid("'" + userId + "' is already on the list of " + domain);
        }
        String who = managers.view(person).candidates().stream().filter(p -> p.userId().equals(userId)).findFirst()
                .map(p -> SystemAdminArea.named(userId, p.name())).orElse(userId);
        changes.add(row(domain, userId, null, who));
        return SettingPlan.of(domain, changes);
    }

    private static ConfirmCard.Change row(String domain, String userId, Object from, Object to) {
        return changeNamed("people of " + domain + " · " + userId, Words.say("card.item.domain-users.person"), from, to);
    }

    @Override
    public Object apply(String person, SettingEdit edit, CardSecrets secrets) {
        String domain = require(edit, "domain");
        String userId = require(edit, "userId");
        return ServerAreas.answer("delete".equals(edit.op())
                ? managers.removeDomainUser(person, domain, userId)
                : managers.addDomainUser(person, domain, userId));
    }
}
