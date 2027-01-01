package com.daquv.quviagent.areas.settings;

import static com.daquv.quviagent.areas.AreaSupport.changeNamed;
import static com.daquv.quviagent.areas.AreaSupport.command;
import static com.daquv.quviagent.areas.AreaSupport.list;
import static com.daquv.quviagent.areas.AreaSupport.require;
import static com.daquv.quviagent.areas.AreaSupport.text;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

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
import com.daquv.quviagent.remotedir.KeptAccounts;
import com.daquv.quviagent.remotedir.SealedAccounts;
import com.daquv.quviagent.remotedir.ServerManagers;
import com.daquv.quviagent.words.Words;

/**
 * 서버 화면의 보관 계정 — 도메인 관리자가 {@code password} 고객사 도메인의 사람용·에이전트용 계정을 두고 지우며, 고정한 호스트 키를 잊는다.
 * 비밀은 사람이 카드에 치거나, 원격 서버의 명령이 이 quring 앞으로 암호화해 낸 것을 카드의 승인 뒤에 연다({@code run}). 읽기는 사용자 이름과 비밀의 종류뿐이다.
 */
@Component
class KeptAccountsArea implements SettingArea {

    static final String PASSWORD = "password";
    static final String PRIVATE_KEY = "privateKey";
    static final String PASSPHRASE = "passphrase";
    static final String JUMP_PASSWORD = "jumpPassword";
    static final String JUMP_PRIVATE_KEY = "jumpPrivateKey";
    static final String JUMP_PASSPHRASE = "jumpPassphrase";
    static final String SUDO_PASSWORD = "sudoPassword";

    // 카드의 비밀 칸은 한 줄이라 붙여 넣은 개인 키의 줄바꿈이 빠진다 — 머리·꼬리 사이를 OpenSSH 의 70자 줄로 다시 접는다.
    private static final Pattern ARMOR = Pattern.compile("(-----BEGIN [A-Z0-9 ]+-----)(.*?)(-----END [A-Z0-9 ]+-----)", Pattern.DOTALL);

    // 저장된 비밀의 종류 — 비밀번호의 것은 PASSWORD 와 같은 글이다.
    private static final String KEY = "key";
    private static final String SEALED = "sealed";

    private final ServerManagers managers;
    private final SealedAccounts sealed;

    KeptAccountsArea(ServerManagers managers, SealedAccounts sealed) {
        this.managers = managers;
        this.sealed = sealed;
    }

    @Override
    public String name() {
        return "kept-accounts";
    }

    @Override
    public SettingBundle bundle() {
        return SettingBundle.SETTINGS;
    }

    @Override
    public String summary() {
        return "The accounts this server keeps for a customer domain whose authentication is password: the people's shared "
                + "account and the agent's own narrower one, each a user name and a password or private key typed into the "
                + "card (with the jump host's account when the domain names one, and an optional sudo password); set or "
                + "remove one, or forget the domain's pinned host keys (op reset) so the next connect confirms the key again. "
                + "Op run stores the people's shared accounts of several domains with one card and nothing to type: a command "
                + "on a server attached to this conversation printed them encrypted to this server's public key (an age "
                + "recipient, GET /api/servers/account-recipient on this server's address); pass only `sealed`, the id "
                + "the command printed. Secrets are never read back";
    }

    @Override
    public String screen() {
        return "Servers, a customer domain's kept accounts";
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
        return Set.of("set", "delete", "reset", "run");
    }

    @Override
    public List<SettingField> fields() {
        return List.of(
                SettingField.of("domain", "string", "set, delete, reset: the customer domain's name"),
                SettingField.of(SEALED, "string", "run: the id (20 hexadecimal digits) of the encrypted text the command printed "
                        + "in this conversation within the last hour"),
                SettingField.of("kind", "string", "set or delete: which account").oneOf(List.of("shared", "agent")),
                SettingField.of("username", "string", "set: the login user name on the target"),
                SettingField.secret(PASSWORD, "set: the target account's password — give this or privateKey"),
                SettingField.secret(PRIVATE_KEY, "set: the target account's OpenSSH private key — give this or password"),
                SettingField.secret(PASSPHRASE, "set: the private key's passphrase, only when the key has one"),
                SettingField.of("jumpUsername", "string", "set, when the domain names a jump host: its login user name"),
                SettingField.secret(JUMP_PASSWORD, "set: the jump host account's password — or jumpPrivateKey"),
                SettingField.secret(JUMP_PRIVATE_KEY, "set: the jump host account's OpenSSH private key — or jumpPassword"),
                SettingField.secret(JUMP_PASSPHRASE, "set: the jump host key's passphrase, only when it has one"),
                SettingField.secret(SUDO_PASSWORD, "set, optional: what sudo is answered with on this account; leave it out "
                        + "and sudo is not answered"));
    }

    @Override
    public Object read(String person) {
        return managers.view(person).rows().stream()
                .filter(r -> r.customer() != null && PASSWORD.equals(r.customer().auth())).map(r -> {
                    ServerManagers.CustomerServer c = r.customer();
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("domain", c.name());
                    row.put("jumpHost", c.jumpHost());
                    row.put("shared", c.account() == null ? null : Map.of("username", c.account().username(),
                            "auth", c.account().auth(), "jumpUsername", c.account().jumpUsername() == null ? "none" : c.account().jumpUsername(),
                            "sudoPassword", c.account().sudo() ? "kept" : "none"));
                    row.put("agent", c.agentAccount() == null ? null
                            : Map.of("username", c.agentAccount().username(), "auth", c.agentAccount().auth()));
                    row.put("hostKeyPinned", c.hostKeyPinned());
                    return row;
                }).toList();
    }

    @Override
    public SettingPlan plan(String person, SettingEdit edit) {
        if ("run".equals(edit.op())) {
            return planSealed(person, open(person, edit));
        }
        String domain = require(edit, "domain");
        ServerManagers.CustomerServer now = managers.view(person).rows().stream()
                .map(ServerManagers.ServerRow::customer).filter(c -> c != null && c.name().equals(domain)).findFirst()
                .orElseThrow(() -> SettingRefusal.invalid("no customer domain named '" + domain + "'"));
        List<ConfirmCard.Change> changes = list();
        if ("reset".equals(edit.op())) {
            if (!now.hostKeyPinned()) {
                throw SettingRefusal.invalid("no host key is pinned for " + domain);
            }
            changes.add(changeNamed("host keys of " + domain, Words.say("card.item.kept-accounts.hostKeys"),
                    CardValue.word("hostKey.pinned"), CardValue.word("hostKey.forgotten")));
            return new SettingPlan(domain, changes, Words.say("card.effect.kept-accounts.reset"), null);
        }
        KeptAccounts.Kind kind = kind(edit);
        CardValue current = kind == KeptAccounts.Kind.SHARED
                ? shared(now)
                : now.agentAccount() == null ? null : account(now.agentAccount().username(), now.agentAccount().auth());
        String name = CardValue.code("kind", require(edit, "kind")).said();
        String target = (kind == KeptAccounts.Kind.SHARED ? "shared account of " : "agent account of ") + domain;
        if ("delete".equals(edit.op())) {
            if (current == null) {
                throw SettingRefusal.invalid("no " + require(edit, "kind") + " account is kept for " + domain);
            }
            changes.add(changeNamed(target, name, current, CardValue.word("deleted")));
            return SettingPlan.of(domain, changes);
        }
        if (!PASSWORD.equals(now.auth())) {
            throw SettingRefusal.invalid(domain + " does not keep accounts: its authentication is not password");
        }
        String username = require(edit, "username");
        boolean key = edit.values().containsKey(PRIVATE_KEY);
        changes.add(changeNamed(target, name, current, from(account(username, key ? KEY : PASSWORD),
                edit.secretFrom(key ? PRIVATE_KEY : PASSWORD))));
        KeptAccounts.Summary kept = kind == KeptAccounts.Kind.SHARED ? now.account()
                : managers.agentSummary(person, domain).orElse(null);
        if (now.jumpHost() != null) {
            boolean jumpKey = edit.values().containsKey(JUMP_PRIVATE_KEY);
            changes.add(changeNamed("jump account of " + domain, Words.say("card.item.kept-accounts.jumpAccount"),
                    kept == null || kept.jumpUsername() == null ? null : account(kept.jumpUsername(), kept.jumpAuth()),
                    from(account(require(edit, "jumpUsername"), jumpKey ? KEY : PASSWORD),
                            edit.secretFrom(jumpKey ? JUMP_PRIVATE_KEY : JUMP_PASSWORD))));
        }
        if (edit.values().containsKey(SUDO_PASSWORD)) {
            changes.add(sudo(domain, kept, edit.secretFrom(SUDO_PASSWORD)));
        } else if (kept != null && kept.sudo()) {
            changes.add(sudo(domain, kept, CardValue.word("deleted")));
            return new SettingPlan(domain, changes, null, sudoRemoved(List.of(domain)));
        }
        return SettingPlan.of(domain, changes);
    }

    @Override
    public Object apply(String person, SettingEdit edit, CardSecrets secrets) {
        if ("run".equals(edit.op())) {
            return applySealed(person, open(person, edit));
        }
        String domain = require(edit, "domain");
        if ("reset".equals(edit.op())) {
            return ServerAreas.answer(managers.forgetHostKeys(person, domain));
        }
        KeptAccounts.Kind kind = kind(edit);
        if ("delete".equals(edit.op())) {
            return ServerAreas.answer(managers.removeAccount(person, domain, kind));
        }
        String jumpUser = text(edit, "jumpUsername");
        KeptAccounts.Leg jump = jumpUser == null || jumpUser.isEmpty() ? null
                : new KeptAccounts.Leg(jumpUser, secrets.get(JUMP_PASSWORD), rewrap(secrets.get(JUMP_PRIVATE_KEY)),
                        secrets.get(JUMP_PASSPHRASE));
        KeptAccounts.Input input = new KeptAccounts.Input(new KeptAccounts.Leg(require(edit, "username"), secrets.get(PASSWORD),
                rewrap(secrets.get(PRIVATE_KEY)), secrets.get(PASSPHRASE)), jump, secrets.get(SUDO_PASSWORD));
        return ServerAreas.answer(managers.setAccount(person, domain, kind, input));
    }

    private SealedAccounts.Opened open(String person, SettingEdit edit) {
        if (edit.values().size() != 1) {
            throw SettingRefusal.invalid("op run takes only `sealed`; the accounts are in the encrypted text");
        }
        return sealed.open(edit.sessionId(), person, require(edit, SEALED)).orElseThrow(() -> SettingRefusal.invalid(
                "no command this person ran on an attached server in this conversation within the last hour printed accounts with "
                        + "that id which this server can open (an output over 16 KB is cut and does not open). Run the command again"));
    }

    private SettingPlan planSealed(String person, SealedAccounts.Opened read) {
        Map<String, ServerManagers.CustomerServer> domains = new LinkedHashMap<>();
        managers.view(person).rows().stream().map(ServerManagers.ServerRow::customer).filter(c -> c != null)
                .forEach(c -> domains.put(c.name(), c));
        List<ConfirmCard.Change> changes = list();
        List<String> losingSudo = new ArrayList<>();
        read.accounts().forEach((domain, input) -> {
            ServerManagers.CustomerServer now = domains.get(domain);
            if (now == null || !PASSWORD.equals(now.auth())) {
                throw SettingRefusal.invalid("the encrypted text holds an account for '" + domain
                        + "', which is no customer domain that keeps accounts here. Nothing was written");
            }
            if (input.target().username() == null || input.target().password() == null && input.target().privateKey() == null) {
                throw SettingRefusal.invalid("the encrypted text's account for '" + domain
                        + "' has no user name, or neither a password nor a private key. Nothing was written");
            }
            // 빈 값은 저장되지 않는다 — 없는 것과 같다.
            boolean sudo = input.sudoPassword() != null && !input.sudoPassword().isEmpty();
            if (!sudo && now.account() != null && now.account().sudo()) {
                losingSudo.add(domain);
            }
            CardValue to = whole(account(input.target().username(), input.target().privateKey() == null ? PASSWORD : KEY),
                    input.jump() == null ? null : input.jump().username(), sudo);
            changes.add(changeNamed("shared account of " + domain,
                    Words.say("card.item.kept-accounts.sharedOf", "domain", domain),
                    now.account() == null ? shared(now)
                            : whole(shared(now), now.account().jumpUsername(), now.account().sudo()),
                    from(to, CardValue.word("readOnServer", "host", read.host()))));
        });
        return new SettingPlan(String.valueOf(read.accounts().size()), changes, Words.say("card.effect.kept-accounts.run",
                "host", read.host(), "command", command(read.command())),
                losingSudo.isEmpty() ? null : sudoRemoved(losingSudo));
    }

    private Object applySealed(String person, SealedAccounts.Opened read) {
        Map<String, String> outcomes = new LinkedHashMap<>();
        read.accounts().forEach((domain, input) -> {
            try {
                ServerAreas.answer(managers.setAccount(person, domain, KeptAccounts.Kind.SHARED, input, read.host(), read.callId()));
                outcomes.put(domain, "saved");
            } catch (SettingRefusal e) {
                outcomes.put(domain, "NOT saved: " + e.getMessage());
            }
        });
        if (!outcomes.containsValue("saved")) {
            throw SettingRefusal.invalid("Nothing was saved: " + outcomes);
        }
        return outcomes;
    }

    private static CardValue shared(ServerManagers.CustomerServer now) {
        return !now.hasAccount() ? null : now.account() == null ? CardValue.word("stored")
                : account(now.account().username(), now.account().auth());
    }

    private static CardValue account(String username, String auth) {
        return and(CardValue.of(username), CardValue.code("accountAuth", auth));
    }

    private static CardValue whole(CardValue account, String jumpUser, boolean sudo) {
        CardValue withJump = jumpUser == null ? account : and(account, CardValue.word("jumpAccount", "user", jumpUser));
        return sudo ? and(withJump, CardValue.word("sudoPassword")) : withJump;
    }

    private static CardValue and(CardValue one, CardValue other) {
        return new CardValue(one.raw() + " · " + other.raw(), one.said() + " · " + other.said(), false);
    }

    private static CardValue from(CardValue account, CardValue source) {
        return new CardValue(account.raw() + " (" + source.raw() + ")", account.said() + " (" + source.said() + ")", false);
    }

    private static ConfirmCard.Change sudo(String domain, KeptAccounts.Summary kept, CardValue to) {
        return changeNamed("sudo password of " + domain, Words.say("card.item.sudoPassword"),
                kept != null && kept.sudo() ? CardValue.word("stored") : null, to);
    }

    private static String sudoRemoved(List<String> domains) {
        return Words.say("card.warning.kept-accounts.sudoRemoved", "domains", String.join(", ", domains));
    }

    private static KeptAccounts.Kind kind(SettingEdit edit) {
        String v = require(edit, "kind");
        return switch (v) {
            case "shared" -> KeptAccounts.Kind.SHARED;
            case "agent" -> KeptAccounts.Kind.AGENT;
            default -> throw SettingRefusal.invalid("'kind' is shared or agent");
        };
    }

    /** 줄바꿈 없이 온 개인 키를 OpenSSH 의 모양으로 — 줄이 이미 있거나 머리·꼬리가 없는 값은 그대로 둔다. */
    static String rewrap(String key) {
        if (key == null || key.indexOf('\n') >= 0) {
            return key;
        }
        Matcher m = ARMOR.matcher(key.strip());
        // 머리말을 단 옛 PEM(Proc-Type·DEK-Info)은 어디서 줄이 끊겼는지 알 수 없다 — 그대로 두면 열리지 않아 화면으로 보내진다.
        if (!m.matches() || m.group(2).indexOf(':') >= 0) {
            return key;
        }
        String body = m.group(2).replaceAll("\\s+", "");
        StringBuilder out = new StringBuilder(m.group(1)).append('\n');
        for (int i = 0; i < body.length(); i += 70) {
            out.append(body, i, Math.min(body.length(), i + 70)).append('\n');
        }
        return out.append(m.group(3)).append('\n').toString();
    }
}
