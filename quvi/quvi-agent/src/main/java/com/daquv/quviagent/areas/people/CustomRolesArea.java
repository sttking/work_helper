package com.daquv.quviagent.areas.people;

import static com.daquv.quviagent.areas.AreaSupport.change;
import static com.daquv.quviagent.areas.AreaSupport.changed;
import static com.daquv.quviagent.areas.AreaSupport.list;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.account.CustomRoles;
import com.daquv.quviagent.account.Role;
import com.daquv.quviagent.areas.SettingEdit;
import com.daquv.quviagent.areas.SettingField;
import com.daquv.quviagent.areas.SettingPlan;
import com.daquv.quviagent.areas.SettingRefusal;
import com.daquv.quviagent.contract.AccessApi;
import com.daquv.quviagent.permission.Permission;
import com.daquv.quviagent.permission.PermissionCatalog;
import com.daquv.quviagent.relay.CardSecrets;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.words.Words;

/** 사람 화면의 Custom Role 탭 — 이름·설명·권한, 보유자, IdP 매핑. */
@Component
class CustomRolesArea extends PeopleArea {

    private final CustomRoles customRoles;
    private final PermissionCatalog catalog;

    CustomRolesArea(Accounts accounts, CustomRoles customRoles, PermissionCatalog catalog) {
        super(accounts);
        this.customRoles = customRoles;
        this.catalog = catalog;
    }

    @Override
    public String name() {
        return "custom-roles";
    }

    @Override
    public String summary() {
        return "Custom Roles: make one, change its name, description and permissions, replace its holders and its IdP "
                + "mappings. The read lists every permission a Custom Role may hold, with its component and what it opens";
    }

    @Override
    public String screen() {
        return "People, Custom Roles tab";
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
        return Set.of("add", "update");
    }

    @Override
    public List<SettingField> fields() {
        return List.of(
                SettingField.of("name", "string", "The role's name"),
                SettingField.of("description", "string", "What it is for"),
                SettingField.of("permissions", "list", "Permission names it holds (replaces)"),
                SettingField.of("holders", "list", "Account ids that hold it (replaces what an Access Admin gave)"),
                SettingField.of("idpMappings", "list", "Objects {attribute, value}: an IdP sign-in carrying it gives the role (replaces)"));
    }

    @Override
    public Object read(String person) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("roles", customRoles.list(person));
        value.put("permissions", catalog.all().stream()
                .map(p -> Map.of("name", p.name(), "component", p.component(), "description", p.description()))
                .toList());
        return value;
    }

    @Override
    public SettingPlan plan(String person, SettingEdit edit) {
        List<ConfirmCard.Change> changes = list();
        if ("add".equals(edit.op())) {
            changes.add(change("name", null, require(edit, "name")));
            changes.add(change("description", null, text(edit, "description")));
            changes.add(change("permissions", null, strings(edit, "permissions")));
            changes.add(change("holders", null, strings(edit, "holders")));
            changes.add(change("idpMappings", null, mappingsShown(edit)));
            return SettingPlan.of(text(edit, "name"), changes);
        }
        AccessApi.CustomRole now = current(person, requireId(edit));
        if (edit.values().containsKey("name")) {
            changed(changes, "name", now.name(), text(edit, "name"));
        }
        if (edit.values().containsKey("description")) {
            changed(changes, "description", now.description(), text(edit, "description"));
        }
        if (edit.values().containsKey("permissions")) {
            changed(changes, "permissions", now.permissions(), strings(edit, "permissions"));
        }
        if (edit.values().containsKey("holders")) {
            changed(changes, "holders", now.holders(), strings(edit, "holders"));
        }
        if (edit.values().containsKey("idpMappings")) {
            changed(changes, "idpMappings", now.idpMappings() == null ? null : now.idpMappings().stream()
                    .map(m -> m.attribute() + "=" + m.value()).toList(), mappingsShown(edit));
        }
        SettingPlan plan = SettingPlan.of(now.name(), changes);
        return edit.values().containsKey("permissions")
                ? new SettingPlan(plan.target(), changes, null, Words.say("card.warning.custom-roles.permissions"))
                : plan;
    }

    @Override
    public Object apply(String person, SettingEdit edit, CardSecrets secrets) {
        return guarded(() -> customRoles.together(() -> {
            AccessApi.CustomRole role;
            String id;
            if ("add".equals(edit.op())) {
                role = customRoles.create(person, new AccessApi.CustomRoleInput(text(edit, "name"),
                        text(edit, "description"), strings(edit, "permissions")));
                id = role.id();
            } else {
                id = requireId(edit);
                role = null;
                if (edit.values().containsKey("name") || edit.values().containsKey("description")
                        || edit.values().containsKey("permissions")) {
                    role = customRoles.update(person, id, new AccessApi.CustomRoleInput(
                            edit.values().containsKey("name") ? text(edit, "name") : null,
                            edit.values().containsKey("description") ? text(edit, "description") : null,
                            edit.values().containsKey("permissions") ? strings(edit, "permissions") : null));
                }
            }
            if (edit.values().containsKey("holders")) {
                role = customRoles.replaceHolders(person, id, strings(edit, "holders"));
            }
            if (edit.values().containsKey("idpMappings")) {
                role = customRoles.replaceIdpMappings(person, id, mappings(edit));
            }
            return role;
        }));
    }

    private AccessApi.CustomRole current(String person, String id) {
        return customRoles.list(person).stream().filter(r -> r.id().equals(id)).findFirst()
                .orElseThrow(() -> SettingRefusal.invalid("no such Custom Role"));
    }

    private static List<AccessApi.IdpMapping> mappings(SettingEdit edit) {
        Object raw = edit.value("idpMappings");
        if (raw == null) {
            return List.of();
        }
        if (!(raw instanceof List<?> items)) {
            throw SettingRefusal.invalid("'idpMappings' is a list of {attribute, value}");
        }
        return items.stream().map(o -> {
            if (!(o instanceof Map<?, ?> m) || m.get("attribute") == null || m.get("value") == null) {
                throw SettingRefusal.invalid("each IdP mapping is {attribute, value}");
            }
            return new AccessApi.IdpMapping(String.valueOf(m.get("attribute")), String.valueOf(m.get("value")));
        }).toList();
    }

    private static List<String> mappingsShown(SettingEdit edit) {
        return mappings(edit).stream().map(m -> m.attribute() + "=" + m.value()).toList();
    }
}
