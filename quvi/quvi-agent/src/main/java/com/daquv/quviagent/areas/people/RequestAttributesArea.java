package com.daquv.quviagent.areas.people;

import static com.daquv.quviagent.areas.AreaSupport.changeNamed;
import static com.daquv.quviagent.areas.AreaSupport.changedNamed;
import static com.daquv.quviagent.areas.AreaSupport.list;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.account.Role;
import com.daquv.quviagent.areas.SettingEdit;
import com.daquv.quviagent.areas.SettingField;
import com.daquv.quviagent.areas.SettingPlan;
import com.daquv.quviagent.areas.SettingRefusal;
import com.daquv.quviagent.contract.GroupsApi;
import com.daquv.quviagent.group.RequestAttributeAdmin;
import com.daquv.quviagent.relay.CardSecrets;
import com.daquv.quviagent.relay.CardValue;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.words.Words;

/** 사람 상세의 Request Attribute — 한 계정이 지닌 값을 Access Admin 이 두거나 걷는다. 계정은 {@code id} 로 가리킨다. */
@Component
class RequestAttributesArea extends PeopleArea {

    private final RequestAttributeAdmin admin;

    RequestAttributesArea(Accounts accounts, RequestAttributeAdmin admin) {
        super(accounts);
        this.admin = admin;
    }

    @Override
    public String name() {
        return "request-attributes";
    }

    @Override
    public String summary() {
        return "One account's Request Attributes (the id is the account id): keep a value an Access Admin gives, or "
                + "remove it; values the IdP gives change only from the IdP";
    }

    @Override
    public String screen() {
        return "People, person detail";
    }

    @Override
    public boolean mayRead(String person) {
        return holdsAny(person, Role.ACCESS_ADMIN);
    }

    @Override
    public boolean mayEdit(String person) {
        return holdsAny(person, Role.ACCESS_ADMIN);
    }

    @Override
    public Optional<String> editGate() {
        return Optional.of(ACCESS_ADMIN_GATE);
    }

    @Override
    public Set<String> ops() {
        return Set.of("set", "delete");
    }

    @Override
    public List<SettingField> fields() {
        return List.of(
                SettingField.required("name", "string", "The attribute's name"),
                SettingField.of("value", "string|list", "set only: a string, or a list of strings"));
    }

    @Override
    public Object read(String person) {
        return Map.of("hint", "Read one account's attributes with id set to the account id");
    }

    @Override
    public Object detail(String person, String id) {
        return guarded(() -> admin.list(person, id).items());
    }

    @Override
    public SettingPlan plan(String person, SettingEdit edit) {
        String account = requireId(edit);
        String name = require(edit, "name");
        GroupsApi.Attribute now = guarded(() -> admin.list(person, account).items()).stream()
                .filter(a -> a.name().equals(name)).findFirst().orElse(null);
        String item = Words.say("card.item.request-attributes.value", "name", name);
        List<ConfirmCard.Change> changes = list();
        if ("delete".equals(edit.op())) {
            changes.add(changeNamed("value", item, now == null ? null : now.values(), CardValue.word("removed")));
        } else {
            changedNamed(changes, "value", item, now == null ? null : now.values(), valueShown(edit));
        }
        return SettingPlan.of(account, changes);
    }

    @Override
    public Object apply(String person, SettingEdit edit, CardSecrets secrets) {
        return guarded(() -> {
            String account = requireId(edit);
            if ("delete".equals(edit.op())) {
                admin.remove(person, account, require(edit, "name"));
                return "removed";
            }
            Object value = edit.value("value");
            if (!(value instanceof String) && !(value instanceof List<?>)) {
                throw SettingRefusal.invalid("'value' is a string or a list of strings");
            }
            return admin.keep(person, account, require(edit, "name"), value);
        });
    }

    private static Object valueShown(SettingEdit edit) {
        Object v = edit.value("value");
        if (!(v instanceof String) && !(v instanceof List<?>)) {
            throw SettingRefusal.invalid("'value' is a string or a list of strings");
        }
        return v instanceof String s ? List.of(s) : v;
    }
}
