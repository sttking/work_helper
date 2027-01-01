package com.daquv.quviagent.areas.settings;

import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.areas.AreaSupport;
import com.daquv.quviagent.areas.SettingEdit;
import com.daquv.quviagent.areas.SettingField;
import com.daquv.quviagent.areas.SettingPlan;
import com.daquv.quviagent.areas.SettingRefusal;
import com.daquv.quviagent.contract.IdpApi;
import com.daquv.quviagent.relay.CardSecrets;
import com.daquv.quviagent.relay.CardValue;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.settings.IdpConnectionOperations;
import com.daquv.quviagent.settings.IdpConnectionSettings;
import com.daquv.quviagent.settings.SettingRejectedException;
import com.daquv.quviagent.settings.SystemAdmins;
import com.daquv.quviagent.words.Words;

/** 설정 화면의 로그인 제공자(IdP) 탭 — 발급자·client id·client secret·이름·scope. secret 은 사람이 카드에 친다. */
@Component
class IdpConnectionArea extends SystemAdminArea {

    static final String SECRET = "clientSecret";
    private static final String DOMAINS = "allowedDomains";
    private static final String EMAILS = "allowedEmails";

    private final IdpConnectionOperations idp;

    IdpConnectionArea(SystemAdmins admins, IdpConnectionOperations idp) {
        super(admins);
        this.idp = idp;
    }

    @Override
    public String name() {
        return "idp-connection";
    }

    // 사람이 누구인가·대화가 어디까지 닿는가를 정한다 — 나눠 주면 그 권한으로 System Admin 이 될 수 있다.
    @Override
    Optional<String> delegatedTo() {
        return Optional.empty();
    }

    @Override
    public String summary() {
        return "The customer IdP (OIDC) people sign in through: issuer, client id, client secret (typed into the card, "
                + "never shown), scopes, button name, allowed domains, allowed emails; 'test' reaches the issuer's "
                + "discovery document; delete removes the connection";
    }

    @Override
    public String screen() {
        return "Deployment settings, Sign-in provider";
    }

    @Override
    public Set<String> ops() {
        return Set.of("set", "delete", "test");
    }

    @Override
    public List<SettingField> fields() {
        return List.of(
                SettingField.of("issuerUri", "string", "The IdP's issuer address (http or https)"),
                SettingField.of("clientId", "string", "this deployment's client id at the IdP"),
                SettingField.secret(SECRET, "this deployment's client secret at the IdP; typed into the card. Left out keeps "
                        + "the stored one"),
                SettingField.of("removeClientSecret", "boolean", "true removes the stored client secret (a public client)"),
                SettingField.of("scopes", "string", "Scopes asked for; openid profile email when blank"),
                SettingField.of("name", "string", "The sign-in button's name; SSO when blank"),
                SettingField.of("requireVerifiedEmail", "boolean", "Take the email only when the IdP says it is verified; must be "
                        + "true while there are allowed domains"),
                SettingField.of(DOMAINS, "array", "In full. The domains whose people may sign in through the IdP, such as "
                        + "[\"example.com\"]; a subdomain counts only when listed. Empty lets in everyone the IdP admits. "
                        + "Asks a verified email of a listed domain and, from Google, a Workspace account of one. Refused "
                        + "when your own account would be outside"),
                SettingField.of(EMAILS, "array", "In full. Single people outside the allowed domains who may sign in all the "
                        + "same, by the email their IdP account carries, such as [\"someone@example.com\"]; needs at least one "
                        + "allowed domain. The email must be verified; a personal Google account counts. An email left out has "
                        + "the open sign-ins of its account ended. It gives no end date and no limits: before listing one, make "
                        + "the account under the same email with an expiry (EditPeople, accounts) and add it to its Groups"));
    }

    @Override
    public Object read(String person) {
        return guard(() -> idp.view(person));
    }

    @Override
    public Object test(String person, SettingEdit edit) {
        return guard(() -> idp.test(person, text(edit.value("issuerUri"))));
    }

    @Override
    public SettingPlan plan(String person, SettingEdit edit) {
        IdpApi.Connection now = guard(() -> idp.view(person));
        List<ConfirmCard.Change> changes = list();
        if ("delete".equals(edit.op())) {
            changes.add(change("connection", now.issuerUri(), CardValue.word("deleted")));
            return new SettingPlan(null, changes, null, Words.say("card.warn.idp-connection.delete"));
        }
        AreaSupport.sealedGoesToStoredAddress(edit, SECRET, "issuerUri", now.issuerUri());
        changed(changes, "issuerUri", now.issuerUri(), field(edit, "issuerUri", now.issuerUri()));
        changed(changes, "clientId", now.clientId(), field(edit, "clientId", now.clientId()));
        changed(changes, "scopes", now.scopes(), field(edit, "scopes", now.scopes()));
        AreaSupport.changedNamed(changes, "name", Words.say("card.item.idp-connection.name"), now.name(),
                field(edit, "name", now.name()));
        if (edit.values().containsKey("requireVerifiedEmail")) {
            changed(changes, "requireVerifiedEmail", now.requireVerifiedEmail(),
                    Boolean.valueOf(String.valueOf(edit.value("requireVerifiedEmail"))));
        }
        // 카드는 적은 대로가 아니라 저장될 모습으로 보인다.
        List<String> domains = guard(() -> IdpConnectionSettings.domains(list(edit, DOMAINS, now.allowedDomains())).domains());
        List<String> emails = guard(() -> IdpConnectionSettings.emails(list(edit, EMAILS, now.allowedEmails())).emails());
        // 저장할 때 걸릴 것은 카드를 누르기 전에 말한다.
        List<String> outside = guard(() -> idp.accountsOutside(person, domains, emails));
        List<String> ending = guard(() -> idp.accountsRemoved(person, emails));
        long keeping = outside.stream().filter(Predicate.not(ending::contains)).count();
        changed(changes, DOMAINS, now.allowedDomains(), domains);
        changed(changes, EMAILS, now.allowedEmails(), emails);
        if (edit.value(SECRET) != null) {
            changes.add(change("clientSecret", now.clientSecretStored() ? CardValue.word("stored") : null,
                    edit.secretFrom(SECRET)));
        } else if (Boolean.TRUE.equals(edit.value("removeClientSecret"))) {
            changes.add(change("clientSecret", CardValue.word("stored"), CardValue.word("deleted")));
        }
        return new SettingPlan(null, changes, Words.say("card.effect.idp-connection.set"),
                Words.say("card.warn.idp-connection.wrong") + " "
                        + (domains.isEmpty() ? Words.say("card.warn.idp-connection.noDomains")
                        : Words.say("card.warn.idp-connection.outside", "count", keeping))
                        + (ending.isEmpty() ? "" : " " + Words.say("card.warn.idp-connection.ending",
                        "accounts", String.join(", ", ending))));
    }

    @Override
    public Object apply(String person, SettingEdit edit, CardSecrets secrets) {
        return guard(() -> {
            if ("delete".equals(edit.op())) {
                return idp.clear(person);
            }
            IdpApi.Connection now = idp.view(person);
            String secret = null;
            if (edit.value(SECRET) != null) {
                secret = secrets.get(SECRET);
                if (secret == null || secret.isBlank()) {
                    throw SettingRefusal.precondition("the client secret input of the card was empty. Nothing was written.");
                }
            } else if (Boolean.TRUE.equals(edit.value("removeClientSecret"))) {
                secret = "";
            }
            return idp.save(person, new IdpApi.ConnectionSave(field(edit, "issuerUri", now.issuerUri()),
                    field(edit, "clientId", now.clientId()), secret, field(edit, "scopes", now.scopes()),
                    field(edit, "name", now.name()), edit.values().containsKey("requireVerifiedEmail")
                            ? Boolean.valueOf(String.valueOf(edit.value("requireVerifiedEmail"))) : null,
                    list(edit, DOMAINS, now.allowedDomains()), list(edit, EMAILS, now.allowedEmails())));
        });
    }

    // 화면은 한 번에 통째로 저장한다 — 빠진 칸은 지금 값이다.
    private static String field(SettingEdit edit, String name, String now) {
        return edit.values().containsKey(name) ? text(edit.value(name)) : now;
    }

    private static List<String> list(SettingEdit edit, String name, List<String> now) {
        if (!edit.values().containsKey(name)) {
            return now;
        }
        Object v = edit.value(name);
        return v == null ? List.of() : v instanceof List<?> l ? l.stream().map(String::valueOf).toList()
                : List.of(String.valueOf(v));
    }

    private static <T> T guard(Supplier<T> call) {
        try {
            return call.get();
        } catch (SettingRejectedException e) {
            throw SettingRefusal.invalid(e.getMessage());
        } catch (SystemAdmins.Refused e) {
            throw SettingRefusal.forbidden(e.getMessage());
        }
    }
}
