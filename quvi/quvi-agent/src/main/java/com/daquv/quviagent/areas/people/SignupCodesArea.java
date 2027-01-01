package com.daquv.quviagent.areas.people;

import static com.daquv.quviagent.areas.AreaSupport.change;
import static com.daquv.quviagent.areas.AreaSupport.changed;
import static com.daquv.quviagent.areas.AreaSupport.changedNamed;
import static com.daquv.quviagent.areas.AreaSupport.list;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.account.Role;
import com.daquv.quviagent.account.SignupCodes;
import com.daquv.quviagent.areas.CardTimes;
import com.daquv.quviagent.areas.SettingEdit;
import com.daquv.quviagent.areas.SettingField;
import com.daquv.quviagent.areas.SettingPlan;
import com.daquv.quviagent.areas.SettingRefusal;
import com.daquv.quviagent.contract.GroupsApi;
import com.daquv.quviagent.contract.PeopleApi;
import com.daquv.quviagent.group.Groups;
import com.daquv.quviagent.relay.CardSecrets;
import com.daquv.quviagent.relay.CardValue;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.words.Words;

/** 사람 화면의 Signup Code 탭 — 발급(코드는 카드를 누른 사람에게만 한 번 보인다)과 거두기. */
@Component
class SignupCodesArea extends PeopleArea {

    private final SignupCodes codes;
    private final Groups groups;

    SignupCodesArea(Accounts accounts, SignupCodes codes, Groups groups) {
        super(accounts);
        this.codes = codes;
        this.groups = groups;
    }

    @Override
    public String name() {
        return "signup-codes";
    }

    @Override
    public String summary() {
        return "Signup Codes: issue one (the code is shown to the person on the card once, never to you) or revoke one";
    }

    @Override
    public String screen() {
        return "People, Signup Codes tab";
    }

    @Override
    public boolean mayRead(String person) {
        return holdsAny(person, Role.ACCESS_ADMIN, Role.SYSTEM_ADMIN, Role.UNIVERSE_ADMIN);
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
                SettingField.of("roles", "list", "Built-in roles the code carries (an Access Admin only)"),
                SettingField.of("groupIds", "list", "Ids of Groups made here that an admitted account joins"),
                SettingField.of("universeId", "number", "Read only when the Groups reach no Universe"),
                SettingField.of("maxUses", "number", "How many accounts may use it; 1 when left out"),
                SettingField.of("expiresAt", "number", "Epoch milliseconds the code stops working; the default validity when left out"),
                SettingField.of("accountExpiresAt", "number", "Epoch milliseconds the admitted account expires"),
                SettingField.of("issueReason", "string", "Why it was issued"));
    }

    @Override
    public Object read(String person) {
        return codes.list(person).items();
    }

    @Override
    public SettingPlan plan(String person, SettingEdit edit) {
        List<ConfirmCard.Change> changes = list();
        if ("delete".equals(edit.op())) {
            PeopleApi.SignupCode now = codes.list(person).items().stream().filter(c -> c.id().equals(requireId(edit)))
                    .findFirst().orElseThrow(() -> SettingRefusal.invalid("no such Signup Code"));
            changes.add(change("signupCode", CardValue.code("signupCodeState", now.state()),
                    CardValue.code("signupCodeState", "revoked")));
            CardValue used = CardValue.word("usedOf", "used", now.usedCount(), "max", now.maxUses());
            changes.add(change("usedCount", used, used).unchanged());
            if (now.issueReason() != null && !now.issueReason().isBlank()) {
                changes.add(change("issueReason", now.issueReason(), now.issueReason()).unchanged());
            }
            return new SettingPlan(now.id(), changes, Words.say("card.effect.signup-codes.delete"), null);
        }
        changes.add(change("roles", null, codes("role", strings(edit, "roles"))));
        changes.add(change("groupIds", null, groupNames(person, strings(edit, "groupIds"))));
        changes.add(change("maxUses", null, integer(edit, "maxUses") == null ? 1 : integer(edit, "maxUses")));
        Long expiresAt = epoch(edit, "expiresAt");
        changes.add(change("expiresAt", null,
                expiresAt == null ? CardValue.word("defaultValidity") : CardTimes.of(expiresAt)));
        changes.add(change("accountExpiresAt", null, CardTimes.of(epoch(edit, "accountExpiresAt"))));
        changedNamed(changes, "universeId", Words.say("card.item.signup-codes.universeId"), null, epoch(edit, "universeId"));
        changed(changes, "issueReason", null, text(edit, "issueReason"));
        return SettingPlan.of(null, changes).issuing("code");
    }

    @Override
    public Object apply(String person, SettingEdit edit, CardSecrets secrets) {
        return guarded(() -> {
            if ("delete".equals(edit.op())) {
                return codes.revoke(person, requireId(edit));
            }
            List<String> groupIds = strings(edit, "groupIds");
            PeopleApi.SignupCodeIssued issued = codes.issue(person, new PeopleApi.SignupCodeInput(
                    strings(edit, "roles"), epoch(edit, "universeId"), integer(edit, "maxUses"),
                    epoch(edit, "expiresAt"), epoch(edit, "accountExpiresAt"), text(edit, "issueReason"),
                    groupIds == null ? new ArrayList<>() : groupIds));
            secrets.issue("code", issued.code());
            return issued.signupCode();
        });
    }

    // 이름은 이 사람이 읽는 Group 것만 — 못 읽는 id 는 그대로 선다.
    private List<CardValue> groupNames(String person, List<String> ids) {
        if (ids == null || ids.isEmpty()) {
            return null;
        }
        Map<String, String> names = guarded(() -> groups.list(person)).items().stream()
                .collect(Collectors.toMap(GroupsApi.Group::id, GroupsApi.Group::name, (a, b) -> a));
        return ids.stream().map(id -> names.containsKey(id) ? CardValue.coded(id, names.get(id)) : CardValue.of(id))
                .toList();
    }
}
