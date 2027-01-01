package com.daquv.quviagent.areas.people;

import static com.daquv.quviagent.areas.AreaSupport.change;
import static com.daquv.quviagent.areas.AreaSupport.changed;
import static com.daquv.quviagent.areas.AreaSupport.list;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.account.People;
import com.daquv.quviagent.account.Role;
import com.daquv.quviagent.areas.CardTimes;
import com.daquv.quviagent.areas.SettingEdit;
import com.daquv.quviagent.areas.SettingField;
import com.daquv.quviagent.areas.SettingPlan;
import com.daquv.quviagent.areas.SettingRefusal;
import com.daquv.quviagent.contract.PeopleApi;
import com.daquv.quviagent.relay.CardSecrets;
import com.daquv.quviagent.relay.CardValue;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.words.Words;

/** 사람 화면의 계정 탭 — 만들기, 이름·역할·만료·화면 점검, 중지·복원·삭제, 비밀번호와 2차 인증 초기화. */
@Component
class AccountsArea extends PeopleArea {

    private static final String REMOVE_PASSWORD = "removePassword";

    private final People people;

    AccountsArea(Accounts accounts, People people) {
        super(accounts);
        this.people = people;
    }

    @Override
    public String name() {
        return "accounts";
    }

    @Override
    public String summary() {
        return "Accounts: create one (with no password for a person who signs in through the IdP; a password "
                + "made is shown to the person on the card, never to you), change name, roles, expiry or screen-check mode, "
                + "revoke, restore, delete, reset or remove a password, reset a second factor";
    }

    @Override
    public String screen() {
        return "People, Users tab";
    }

    @Override
    public boolean mayRead(String person) {
        return holdsAny(person, Role.ACCESS_ADMIN, Role.SYSTEM_ADMIN, Role.UNIVERSE_ADMIN);
    }

    @Override
    public boolean mayEdit(String person) {
        return holdsAny(person, Role.ACCESS_ADMIN);
    }

    @Override
    public Optional<String> editGate() {
        return Optional.of(ACCESS_ADMIN_GATE);
    }

    // 읽는 문은 Universe Admin 에게도 열려, 거절된 역할 하나를 댈 수 없다.
    @Override
    public Optional<String> readGate() {
        return Optional.empty();
    }

    @Override
    public Set<String> ops() {
        return Set.of("add", "update", "delete", "revoke", "restore", "reset");
    }

    @Override
    public List<SettingField> fields() {
        return List.of(
                SettingField.required("loginId", "string", "add only: the new account's id, 3 to 100 letters, digits or . _ @ -"),
                SettingField.of("name", "string", "Display name"),
                SettingField.of("roles", "list", "Built-in roles an Access Admin gives (replaces what was given); an empty list withdraws them"),
                SettingField.of("expiresAt", "number", "Account expiry as epoch milliseconds; null clears it"),
                SettingField.of("issueReason", "string", "Why the account was issued"),
                SettingField.of("uiProbe", "string", "update only: screen-check door").oneOf(List.of("OFF", "READ_ONLY", "FULL")),
                SettingField.of("withPassword", "boolean", "add only: true makes a temporary password for the first "
                        + "sign-in, false makes none. Leave it out unless the person said which: then one is made only "
                        + "while no IdP is connected. With none, loginId must be the person's email there"),
                SettingField.of("reset", "string", "reset only: password makes a new temporary one; removePassword leaves the "
                        + "account without one, to sign in through the IdP only")
                        .oneOf(List.of("password", REMOVE_PASSWORD, "secondFactor")));
    }

    @Override
    public Object read(String person) {
        return people.list(person).items();
    }

    @Override
    public Object detail(String person, String id) {
        return current(person, id);
    }

    @Override
    public SettingPlan plan(String person, SettingEdit edit) {
        List<ConfirmCard.Change> changes = list();
        switch (edit.op()) {
            case "add" -> {
                changes.add(change("account", null, require(edit, "loginId")));
                refuseUnused(edit, "uiProbe", "reset");
                changes.add(change("name", null, text(edit, "name")));
                changes.add(change("roles", null, codes("role", strings(edit, "roles"))));
                changes.add(change("expiresAt", null, CardTimes.of(epoch(edit, "expiresAt"))));
                changed(changes, "issueReason", null, text(edit, "issueReason"));
                String id = require(edit, "loginId");
                if (guarded(() -> people.makesPassword(withPassword(edit)))) {
                    changes.add(change("password", null, password("new")));
                    // 비밀번호는 IdP 의 허용 목록이 막지 않는 문이다 — IdP 가 있는 배포에서 여는 것을 누르기 전에 알린다.
                    return new SettingPlan(id, changes, people.idpWay(id) == People.IdpWay.NOT_CONNECTED ? null
                            : Words.say("card.password.besideIdp"), null).issuing("password");
                }
                changes.add(change("password", null, password("none")));
                return new SettingPlan(id, changes, null, noWayIn(id));
            }
            case "update" -> {
                refuseUnused(edit, "withPassword");
                PeopleApi.Account now = current(person, requireId(edit));
                String effect = null;
                if (edit.values().containsKey("name")) {
                    changed(changes, "name", now.name(), text(edit, "name"));
                }
                if (edit.values().containsKey("issueReason")) {
                    changed(changes, "issueReason", now.issueReason(), text(edit, "issueReason"));
                }
                if (edit.values().containsKey("roles")) {
                    changed(changes, "roles", codes("role", now.roles()), codes("role", strings(edit, "roles")));
                    effect = idpLevelStays(now, strings(edit, "roles"));
                }
                if (edit.values().containsKey("expiresAt")) {
                    changed(changes, "expiresAt", CardTimes.of(now.expiresAt()), CardTimes.of(epoch(edit, "expiresAt")));
                }
                if (edit.values().containsKey("uiProbe")) {
                    changed(changes, "uiProbe", CardValue.code("uiProbe", now.uiProbe()),
                            CardValue.code("uiProbe", text(edit, "uiProbe")));
                }
                return new SettingPlan(label(now), changes, effect, null);
            }
            case "revoke" -> {
                PeopleApi.Account now = current(person, requireId(edit));
                changes.add(change("state", state(now.state()), state("revoked")));
                return new SettingPlan(label(now), changes, Words.say("card.effect.accounts.revoke"), null);
            }
            case "restore" -> {
                PeopleApi.Account now = current(person, requireId(edit));
                changes.add(change("state", state(now.state()), state("active")));
                return SettingPlan.of(label(now), changes);
            }
            case "delete" -> {
                PeopleApi.Account now = current(person, requireId(edit));
                changes.add(change("account", now.id(), CardValue.word("deleted")));
                return new SettingPlan(label(now), changes, null, Words.say("card.warning.accounts.delete"));
            }
            case "reset" -> {
                PeopleApi.Account now = current(person, requireId(edit));
                String what = require(edit, "reset");
                if ("password".equals(what)) {
                    guarded(() -> people.makesPassword(true));
                    changes.add(change("password", passwordNow(now), password("new")));
                    return new SettingPlan(label(now), changes, Words.say(now.hasPassword() ? "card.password.oldEnds"
                            : "card.password.signedOut"), null).issuing("password");
                }
                if (REMOVE_PASSWORD.equals(what)) {
                    if (now.hasPassword()) {
                        changes.add(change("password", passwordNow(now), password("none")));
                    }
                    return new SettingPlan(label(now), changes, Words.say("card.password.oldEnds"), noWayIn(now.id()))
                            .leading(Words.say("card.lead.accounts.reset.removePassword", "target", label(now)));
                }
                if ("secondFactor".equals(what)) {
                    changes.add(change("secondFactor", now.secondStep(), CardValue.word("secondFactorReset")));
                    return SettingPlan.of(label(now), changes)
                            .leading(Words.say("card.lead.accounts.reset.secondFactor", "target", label(now)));
                }
                throw SettingRefusal.invalid("reset is 'password', 'removePassword' or 'secondFactor'");
            }
            default -> throw SettingRefusal.invalid("not a write of this area");
        }
    }

    @Override
    public Object apply(String person, SettingEdit edit, CardSecrets secrets) {
        return guarded(() -> switch (edit.op()) {
            case "add" -> {
                PeopleApi.AccountIssued made = people.create(person, new PeopleApi.AccountInput(text(edit, "loginId"),
                        text(edit, "name"), strings(edit, "roles"), epoch(edit, "expiresAt"), text(edit, "issueReason"),
                        withPassword(edit)));
                if (made.password() != null) {
                    secrets.issue("password", made.password());
                }
                yield made.account();
            }
            case "update" -> people.together(() -> update(person, edit));
            case "revoke" -> people.revoke(person, requireId(edit));
            case "restore" -> people.restore(person, requireId(edit));
            case "delete" -> {
                people.delete(person, requireId(edit));
                yield "deleted";
            }
            case "reset" -> {
                if ("password".equals(text(edit, "reset"))) {
                    secrets.issue("password", people.resetPassword(person, requireId(edit)).password());
                    yield "password reset";
                }
                if (REMOVE_PASSWORD.equals(text(edit, "reset"))) {
                    yield people.removePassword(person, requireId(edit));
                }
                yield people.resetSecondFactor(person, requireId(edit));
            }
            default -> throw SettingRefusal.invalid("not a write of this area");
        });
    }

    private PeopleApi.Account update(String person, SettingEdit edit) {
        String id = requireId(edit);
        PeopleApi.Account last = null;
        if (edit.values().containsKey("name") || edit.values().containsKey("issueReason")) {
            last = people.update(person, id, new PeopleApi.AccountInput(null, text(edit, "name"), null, null,
                    text(edit, "issueReason"), null));
        }
        if (edit.values().containsKey("roles")) {
            last = people.replaceRoles(person, id, strings(edit, "roles"));
        }
        if (edit.values().containsKey("expiresAt")) {
            last = people.changeExpiry(person, id, epoch(edit, "expiresAt"));
        }
        if (edit.values().containsKey("uiProbe")) {
            last = people.changeUiProbe(person, id, text(edit, "uiProbe"));
        }
        return last;
    }

    private static Boolean withPassword(SettingEdit edit) {
        Object given = edit.value("withPassword");
        if (given != null && !(given instanceof Boolean)) {
            throw SettingRefusal.invalid("'withPassword' is true or false");
        }
        return (Boolean) given;
    }

    private static CardValue passwordNow(PeopleApi.Account account) {
        return password(account.hasPassword() ? "current" : "none");
    }

    private static CardValue password(String which) {
        String key = "card.password." + which;
        return new CardValue(Words.english(key), Words.say(key), false);
    }

    private static CardValue state(String state) {
        return CardValue.code("accountState", state);
    }

    private static String label(PeopleApi.Account account) {
        return account.name() == null || account.name().isBlank() || account.name().equals(account.id()) ? account.id()
                : account.name() + " (" + account.id() + ")";
    }

    /** 비밀번호 없는 이 계정이 들어올 길이 없으면 그 까닭과 할 일. 있으면 null. */
    private String noWayIn(String id) {
        return switch (people.idpWay(id)) {
            case OPEN -> null;
            case NOT_CONNECTED -> Words.say("card.noWayIn.noIdp");
            case ID_NOT_EMAIL -> Words.say("card.noWayIn.notEmail");
            case NOT_ALLOWED -> Words.say("card.noWayIn.notAllowed");
        };
    }

    /** IdP 가 정한 Semantic Layer 단계가 고른 것보다 높으면 그 단계로 계속 일한다는 말. 아니면 null. */
    private static String idpLevelStays(PeopleApi.Account account, List<String> chosen) {
        Role given = People.highestLevel(account.idpRoles());
        Role picked = chosen == null ? null : People.highestLevel(chosen);
        if (given == null || (picked != null && picked.compareTo(given) >= 0)) {
            return null;
        }
        return Words.say("card.roles.idpLevelStays", "level", switch (given) {
            case SL_EDITOR -> "Semantic Layer Editor";
            case SL_APPROVER -> "Semantic Layer Approver";
            case SL_MAINTAINER -> "Semantic Layer Maintainer";
            default -> given.name();
        });
    }

    private PeopleApi.Account current(String person, String id) {
        return people.list(person).items().stream().filter(a -> a.id().equals(id)).findFirst()
                .orElseThrow(() -> SettingRefusal.invalid("no such account, or it is not one this person reads"));
    }
}
