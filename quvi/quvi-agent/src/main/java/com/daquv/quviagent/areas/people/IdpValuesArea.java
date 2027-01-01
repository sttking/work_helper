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
import com.daquv.quviagent.areas.SettingEdit;
import com.daquv.quviagent.areas.SettingField;
import com.daquv.quviagent.areas.SettingPlan;
import com.daquv.quviagent.areas.SettingRefusal;
import com.daquv.quviagent.contract.IdpApi;
import com.daquv.quviagent.relay.CardSecrets;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.scim.ScimTokenAdmin;

/** 사람 화면 IdP 탭의 값 — IdP 의 어느 값이 지닌 Request Attribute 가 되는지, 그룹 클레임. */
@Component
class IdpValuesArea extends PeopleArea {

    private final ScimTokenAdmin admin;

    IdpValuesArea(Accounts accounts, ScimTokenAdmin admin) {
        super(accounts);
        this.admin = admin;
    }

    @Override
    public String name() {
        return "idp-values";
    }

    @Override
    public String summary() {
        return "Which IdP values this deployment keeps as Request Attributes (from SCIM User attributes and from ID token "
                + "claims) and the claim an IdP sign-in reads its Groups from; nothing is kept that no line names";
    }

    @Override
    public String screen() {
        return "People, IdP tab, kept values";
    }

    @Override
    public boolean mayRead(String person) {
        return admin.holds(person);
    }

    @Override
    public boolean mayEdit(String person) {
        return admin.holds(person);
    }

    @Override
    public Optional<String> editGate() {
        return Optional.of(ACCESS_ADMIN_GATE);
    }

    @Override
    public Set<String> ops() {
        return Set.of("set");
    }

    @Override
    public List<SettingField> fields() {
        return List.of(
                SettingField.of("groupClaim", "string", "The ID token claim holding Group names; blank removes it"),
                SettingField.of("scim", "list", "Objects {from, name}: a SCIM User attribute path kept as Request Attribute 'name' (replaces)"),
                SettingField.of("claims", "list", "Objects {from, name}: an ID token claim kept as Request Attribute 'name' (replaces)"));
    }

    @Override
    public Object read(String person) {
        return guarded(() -> admin.mappings(person));
    }

    @Override
    public SettingPlan plan(String person, SettingEdit edit) {
        IdpApi.Mappings now = guarded(() -> admin.mappings(person));
        IdpApi.Mappings next = next(edit, now);
        List<ConfirmCard.Change> changes = list();
        changed(changes, "groupClaim", now.groupClaim(), next.groupClaim());
        changed(changes, "scim", lines(now.scim()), lines(next.scim()));
        changed(changes, "claims", lines(now.claims()), lines(next.claims()));
        return SettingPlan.of(null, changes);
    }

    @Override
    public Object apply(String person, SettingEdit edit, CardSecrets secrets) {
        return guarded(() -> admin.replaceMappings(person, next(edit, admin.mappings(person))));
    }

    // 화면은 세 칸을 한 번에 저장한다 — 빠진 칸은 지금 값이다.
    private static IdpApi.Mappings next(SettingEdit edit, IdpApi.Mappings now) {
        return new IdpApi.Mappings(
                edit.values().containsKey("groupClaim") ? text(edit, "groupClaim") : now.groupClaim(),
                edit.values().containsKey("scim") ? attributeLines(edit.value("scim")) : now.scim(),
                edit.values().containsKey("claims") ? attributeLines(edit.value("claims")) : now.claims());
    }

    private static List<IdpApi.AttributeMapping> attributeLines(Object raw) {
        if (raw == null) {
            return List.of();
        }
        if (!(raw instanceof List<?> items)) {
            throw SettingRefusal.invalid("kept IdP values are a list of {from, name}");
        }
        List<IdpApi.AttributeMapping> out = new ArrayList<>();
        for (Object o : items) {
            if (!(o instanceof Map<?, ?> m) || m.get("from") == null || m.get("name") == null) {
                throw SettingRefusal.invalid("each kept IdP value is {from, name}");
            }
            out.add(new IdpApi.AttributeMapping(String.valueOf(m.get("from")), String.valueOf(m.get("name"))));
        }
        return out;
    }

    private static List<String> lines(List<IdpApi.AttributeMapping> list) {
        return list == null ? List.of() : list.stream().map(m -> m.from() + " → " + m.name()).toList();
    }
}
