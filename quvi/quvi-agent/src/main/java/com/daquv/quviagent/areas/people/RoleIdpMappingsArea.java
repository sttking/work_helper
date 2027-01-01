package com.daquv.quviagent.areas.people;

import static com.daquv.quviagent.areas.AreaSupport.changed;
import static com.daquv.quviagent.areas.AreaSupport.list;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.account.Role;
import com.daquv.quviagent.account.RoleIdpMappings;
import com.daquv.quviagent.areas.SettingEdit;
import com.daquv.quviagent.areas.SettingField;
import com.daquv.quviagent.areas.SettingPlan;
import com.daquv.quviagent.areas.SettingRefusal;
import com.daquv.quviagent.contract.PeopleApi;
import com.daquv.quviagent.relay.CardSecrets;
import com.daquv.quviagent.relay.CardValue;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.words.Words;

/** 사람 화면 IdP 탭의 역할 매핑 — IdP 속성이 어느 내장 역할을 주는지. 시험은 저장하지 않고 카드 없이 돈다. */
@Component
class RoleIdpMappingsArea extends PeopleArea {

    private final RoleIdpMappings mappings;

    RoleIdpMappingsArea(Accounts accounts, RoleIdpMappings mappings) {
        super(accounts);
        this.mappings = mappings;
    }

    @Override
    public String name() {
        return "role-idp-mappings";
    }

    @Override
    public String summary() {
        return "Which built-in role an IdP attribute gives at sign-in (the deployment-wide roles are never given by a "
                + "mapping); 'test' judges sample attributes against lines without saving";
    }

    @Override
    public String screen() {
        return "People, IdP tab, role mapping";
    }

    @Override
    public boolean mayRead(String person) {
        return holdsAny(person, Role.ACCESS_ADMIN);
    }

    @Override
    public boolean mayEdit(String person) {
        return mayRead(person);
    }

    @Override
    public Optional<String> editGate() {
        return Optional.of(ACCESS_ADMIN_GATE);
    }

    @Override
    public Set<String> ops() {
        return Set.of("set", "test");
    }

    @Override
    public List<SettingField> fields() {
        return List.of(
                SettingField.of("mappings", "list", "Objects {role, attribute, value}: an IdP attribute carrying the value gives the role (replaces all lines)"),
                SettingField.of("attributes", "object", "test only: the ID token claims to try, judged and forgotten"));
    }

    @Override
    public Object read(String person) {
        return guarded(() -> mappings.list(person));
    }

    @Override
    public Object test(String person, SettingEdit edit) {
        return guarded(() -> mappings.preview(person, lines(edit), JsonMappers.DEFAULT.valueToTree(
                edit.value("attributes") == null ? Map.of() : edit.value("attributes"))));
    }

    @Override
    public SettingPlan plan(String person, SettingEdit edit) {
        refuseUnused(edit, "attributes");
        PeopleApi.RoleIdpMappingList now = guarded(() -> mappings.list(person));
        List<ConfirmCard.Change> changes = list();
        changed(changes, "mappings", shownLines(now.items()), shownLines(lines(edit)));
        return new SettingPlan(null, changes, Words.say("card.effect.role-idp-mappings.set"),
                now.idpSignIn() ? null : Words.say("card.warning.role-idp-mappings.noIdp"));
    }

    @Override
    public Object apply(String person, SettingEdit edit, CardSecrets secrets) {
        return guarded(() -> mappings.replace(person, lines(edit)));
    }

    private static List<PeopleApi.RoleIdpMapping> lines(SettingEdit edit) {
        Object raw = edit.value("mappings");
        if (raw == null) {
            throw SettingRefusal.missing("'mappings' is required (an empty list removes every line)");
        }
        if (!(raw instanceof List<?> items)) {
            throw SettingRefusal.invalid("'mappings' is a list of {role, attribute, value}");
        }
        List<PeopleApi.RoleIdpMapping> out = new ArrayList<>();
        for (Object o : items) {
            if (!(o instanceof Map<?, ?> m) || m.get("role") == null || m.get("attribute") == null
                    || m.get("value") == null) {
                throw SettingRefusal.invalid("each line is {role, attribute, value}");
            }
            out.add(new PeopleApi.RoleIdpMapping(String.valueOf(m.get("role")), String.valueOf(m.get("attribute")),
                    String.valueOf(m.get("value"))));
        }
        return out;
    }

    private static List<CardValue> shownLines(List<PeopleApi.RoleIdpMapping> lines) {
        return lines == null ? List.of() : lines.stream().map(l -> CardValue.coded(
                l.role() + " <- " + l.attribute() + "=" + l.value(),
                l.attribute() + "=" + l.value() + " → " + CardValue.code("role", l.role()).said())).toList();
    }
}
