package com.daquv.quviagent.areas.people;

import static com.daquv.quviagent.areas.AreaSupport.change;
import static com.daquv.quviagent.areas.AreaSupport.list;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.areas.SettingEdit;
import com.daquv.quviagent.areas.SettingField;
import com.daquv.quviagent.areas.SettingPlan;
import com.daquv.quviagent.contract.IdpApi;
import com.daquv.quviagent.relay.CardSecrets;
import com.daquv.quviagent.relay.CardValue;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.scim.ScimTokenAdmin;
import com.daquv.quviagent.words.Words;

/** 사람 화면 IdP 탭의 SCIM 토큰 — 내거나 갈아 끼우고, 걷는다. 토큰은 카드를 누른 사람에게만 한 번 보인다. */
@Component
class ScimTokenArea extends PeopleArea {

    private final ScimTokenAdmin admin;

    ScimTokenArea(Accounts accounts, ScimTokenAdmin admin) {
        super(accounts);
        this.admin = admin;
    }

    @Override
    public String name() {
        return "scim-token";
    }

    @Override
    public String summary() {
        return "The SCIM token the customer's IdP provisions people with: issue or replace it (shown to the person on the "
                + "card once, never to you) or revoke it";
    }

    @Override
    public String screen() {
        return "People, IdP tab, SCIM token";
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
        return Set.of("add", "delete");
    }

    @Override
    public List<SettingField> fields() {
        return List.of();
    }

    @Override
    public Object read(String person) {
        return guarded(() -> admin.status(person));
    }

    @Override
    public SettingPlan plan(String person, SettingEdit edit) {
        IdpApi.ScimToken now = guarded(() -> admin.status(person));
        List<ConfirmCard.Change> changes = list();
        CardValue before = now.issued() ? CardValue.word("issued") : CardValue.none();
        if ("delete".equals(edit.op())) {
            changes.add(change("scimToken", before, CardValue.word("revoked")));
            return new SettingPlan(null, changes, Words.say("card.effect.scim-token.delete"), null);
        }
        changes.add(change("scimToken", before, CardValue.word("scimTokenNew")));
        SettingPlan plan = now.issued() ? new SettingPlan(null, changes, Words.say("card.effect.scim-token.replace"),
                Words.say("card.warning.scim-token.replace")).leading(Words.say("card.lead.scim-token.add.replace"))
                : SettingPlan.of(null, changes);
        return plan.issuing("token");
    }

    @Override
    public Object apply(String person, SettingEdit edit, CardSecrets secrets) {
        return guarded(() -> {
            if ("delete".equals(edit.op())) {
                admin.revoke(person);
                return "revoked";
            }
            IdpApi.ScimTokenIssued issued = admin.issue(person);
            secrets.issue("token", issued.token());
            return new IdpApi.ScimToken(true, issued.issuedAt(), issued.scimUrl());
        });
    }
}
