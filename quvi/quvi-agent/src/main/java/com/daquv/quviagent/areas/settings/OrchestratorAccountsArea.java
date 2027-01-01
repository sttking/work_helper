package com.daquv.quviagent.areas.settings;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.areas.SettingEdit;
import com.daquv.quviagent.areas.SettingField;
import com.daquv.quviagent.areas.SettingPlan;
import com.daquv.quviagent.areas.SettingRefusal;
import com.daquv.quviagent.contract.ClaudeAccountsApi;
import com.daquv.quviagent.credential.OrchestratorAccountOperations;
import com.daquv.quviagent.credential.OrchestratorAccounts;
import com.daquv.quviagent.credential.OrchestratorOAuthLogin;
import com.daquv.quviagent.relay.CardSecrets;
import com.daquv.quviagent.relay.CardValue;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.settings.SettingPermissions;
import com.daquv.quviagent.settings.SystemAdmins;
import com.daquv.quviagent.words.Words;

/** 설정 화면의 Claude·Codex 계정 탭 — 계정 풀에 더하고 빼고, 정지·재개하고, 대화를 다른 계정으로 옮긴다. 계정 토큰과 OAuth 인증 코드는 사람이 카드에 친다. */
@Component
class OrchestratorAccountsArea extends SystemAdminArea {

    static final String TOKEN = "token";
    static final String AUTH_CODE = "authCode";

    private final OrchestratorAccountOperations operations;
    private final OrchestratorOAuthLogin oauthLogin;

    OrchestratorAccountsArea(SystemAdmins admins, OrchestratorAccountOperations operations,
                             OrchestratorOAuthLogin oauthLogin) {
        super(admins);
        this.operations = operations;
        this.oauthLogin = oauthLogin;
    }

    @Override
    public String name() {
        return "orchestrator-accounts";
    }

    @Override
    Optional<String> delegatedTo() {
        return Optional.of(SettingPermissions.ORCHESTRATOR_ACCOUNT_MANAGE);
    }

    @Override
    public String summary() {
        return "The Claude and Codex account pools conversations run on. Reading gives each account's usage (percent "
                + "used and reset time of a Claude account's 5-hour and 7-day windows, of a Codex account's primary and "
                + "secondary windows; an unknown or absent window is left out) and limitedUntil. Writing: start interactive Claude OAuth login (op "
                + "'test' with kind='claude' and name — returns authorizeUrl and loginId with no card), add an account "
                + "(Claude: with loginId + authCode from the browser, with a long-lived token typed into the card, or by "
                + "name alone; Codex: by name alone — an account added by name alone is used once someone signs in in "
                + "its directory on the server, and reads as SIGNED_OUT until then), remove, "
                + "pause (disable), resume (enable), or move its conversations to another (update). The id is the "
                + "account name";
    }

    @Override
    public String screen() {
        return "Agent settings, Claude/Codex accounts tab";
    }

    @Override
    public Set<String> ops() {
        return Set.of("add", "delete", "disable", "enable", "update", "test");
    }

    @Override
    public List<SettingField> fields() {
        return List.of(
                SettingField.required("kind", "string", "Which pool").oneOf(List.of("claude", "codex")),
                SettingField.of("name", "string", "add or test: the new account's name (1-40 of a-z, 0-9, -)"),
                SettingField.secret(TOKEN, "add with direct token, claude only: the account's long-lived token, typed into the "
                        + "card; leave it out for an account that signs in in its directory"),
                SettingField.of("loginId", "string", "add with OAuth, claude only: the loginId returned by op 'test'"),
                SettingField.secret(AUTH_CODE, "add with OAuth, claude only: the authorization code copied from the "
                        + "browser, typed into the card"),
                SettingField.of("moveTo", "string", "update only: the account name to move this account's conversations to"));
    }

    @Override
    public Object read(String person) {
        Map<String, Object> value = new LinkedHashMap<>();
        for (String kind : List.of("claude", "codex")) {
            ClaudeAccountsApi.Overview o = guard(() -> operations.overview(person, OrchestratorAccountOperations.kind(kind)));
            Map<String, Object> pool = new LinkedHashMap<>();
            pool.put("pool", o.pool());
            // 계정의 디렉토리 경로는 배포 안의 값이라 읽는 쪽에 싣지 않는다.
            pool.put("accounts", o.accounts().stream().map(OrchestratorAccountsArea::shown).toList());
            value.put(kind, pool);
        }
        return value;
    }

    // 모르는 값과 요금제에 없는 창은 칸째 뺀다.
    private static Map<String, Object> shown(ClaudeAccountsApi.Account a) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("name", a.name());
        put(out, "email", a.email());
        out.put("signIn", a.signIn());
        out.put("paused", a.paused());
        out.put("conversations", a.sessions());
        put(out, "limitedUntil", a.limitedUntil());
        put(out, "fiveHourUtil", a.fiveHourUtil());
        put(out, "fiveHourReset", a.fiveHourReset());
        put(out, "sevenDayUtil", a.sevenDayUtil());
        put(out, "sevenDayReset", a.sevenDayReset());
        put(out, "primary", a.primary());
        put(out, "secondary", a.secondary());
        return out;
    }

    private static void put(Map<String, Object> out, String key, Object value) {
        if (value != null) {
            out.put(key, value);
        }
    }

    @Override
    public Object test(String person, SettingEdit edit) {
        OrchestratorAccounts.Kind kind = kind(edit);
        String name = require(edit, "name");
        return guard(() -> {
            requireRoot();
            return oauthLogin.start(person, kind, name);
        });
    }

    @Override
    public SettingPlan plan(String person, SettingEdit edit) {
        OrchestratorAccounts.Kind kind = kind(edit);
        ClaudeAccountsApi.Overview now = guard(() -> operations.overview(person, kind));
        List<ConfirmCard.Change> changes = list();
        switch (edit.op()) {
            case "add" -> {
                String name = require(edit, "name");
                String loginId = text(edit.value("loginId"));
                checkSignIn(edit, kind, loginId);
                changes.add(change("account", null, account(name, kind)));
                if (loginId != null && !loginId.isEmpty()) {
                    changes.add(change(AUTH_CODE, null, codeFrom(edit, loginId)));
                } else if (edit.value(TOKEN) != null) {
                    changes.add(change(TOKEN, null, edit.secretFrom(TOKEN)));
                } else {
                    changes.add(change("signIn", null, CardValue.word("signInInDirectory")));
                }
                return SettingPlan.of(account(name, kind), changes);
            }
            case "delete" -> {
                ClaudeAccountsApi.Account a = find(now, edit);
                changes.add(change("account", account(a.name(), kind), CardValue.word("outOfPool")));
                return new SettingPlan(account(a.name(), kind), changes, null, a.sessions() > 0
                        ? Words.say("card.warning.orchestrator-accounts.delete", "count", a.sessions()) : null);
            }
            case "disable" -> {
                ClaudeAccountsApi.Account a = find(now, edit);
                changes.add(change("paused", paused(a.paused()), paused(true)));
                return SettingPlan.of(account(a.name(), kind), changes);
            }
            case "enable" -> {
                ClaudeAccountsApi.Account a = find(now, edit);
                changes.add(change("paused", paused(a.paused()), paused(false)));
                return SettingPlan.of(account(a.name(), kind), changes);
            }
            case "update" -> {
                ClaudeAccountsApi.Account a = find(now, edit);
                changes.add(change("moveTo", CardValue.word("conversationsOn", "account", a.name(), "count", a.sessions()),
                        require(edit, "moveTo")));
                return new SettingPlan(account(a.name(), kind), changes,
                        Words.say("card.effect.orchestrator-accounts.update"), null);
            }
            default -> throw SettingRefusal.invalid("not a write of this area");
        }
    }

    @Override
    public Object apply(String person, SettingEdit edit, CardSecrets secrets) {
        OrchestratorAccounts.Kind kind = kind(edit);
        return guard(() -> switch (edit.op()) {
            case "add" -> {
                String name = require(edit, "name");
                String loginId = text(edit.value("loginId"));
                String token = null;
                if (loginId != null && !loginId.isEmpty()) {
                    // 인증 코드는 한 번만 쓸 수 있다 — 계정을 더할 수 없는 배포라면 교환하기 전에 거절한다.
                    requireRoot();
                    String authCode = secrets.get(AUTH_CODE);
                    if (authCode == null || authCode.isBlank()) {
                        throw SettingRefusal.precondition("the authorization code input of the card was empty. Nothing was written.");
                    }
                    token = oauthLogin.exchange(person, kind, name, loginId, authCode);
                } else if (edit.value(TOKEN) != null) {
                    token = secrets.get(TOKEN);
                    if (token == null || token.isBlank()) {
                        throw SettingRefusal.precondition("the token input of the card was empty. Nothing was written.");
                    }
                    token = token.strip();
                }
                operations.add(person, kind, name, token);
                yield "added";
            }
            case "delete" -> {
                operations.remove(person, kind, requireId(edit));
                yield "removed";
            }
            case "disable" -> {
                operations.pause(person, kind, requireId(edit));
                yield "paused";
            }
            case "enable" -> {
                operations.resume(person, kind, requireId(edit));
                yield "resumed";
            }
            case "update" -> operations.reassign(person, kind, requireId(edit), require(edit, "moveTo"));
            default -> throw SettingRefusal.invalid("not a write of this area");
        });
    }

    // 카드를 띄우기 전에 거절한다 — 쓰지 못할 토큰이나 코드를 사람에게 치게 하지 않고, 짝 없는 코드를 버린 채 이름만으로 더하지 않는다.
    private static void checkSignIn(SettingEdit edit, OrchestratorAccounts.Kind kind, String loginId) {
        boolean login = loginId != null && !loginId.isEmpty();
        boolean code = edit.value(AUTH_CODE) != null;
        if (kind == OrchestratorAccounts.Kind.CODEX && (login || code || edit.value(TOKEN) != null)) {
            throw SettingRefusal.invalid("a Codex account signs in in its directory: add it by name alone, without token, "
                    + "loginId or authCode");
        }
        if (code && !login) {
            throw SettingRefusal.missing("'loginId' is required with 'authCode'");
        }
    }

    private static String account(String name, OrchestratorAccounts.Kind kind) {
        return Words.say("card.value.accountOf", "name", name, "kind", CardValue.code("kind", kind.wire()).said());
    }

    private static CardValue paused(boolean paused) {
        return paused ? CardValue.word("paused") : CardValue.word("notPaused");
    }

    private static CardValue codeFrom(SettingEdit edit, String loginId) {
        CardValue from = edit.secretFrom(AUTH_CODE);
        return new CardValue(Words.english("card.value.ofLogin", "from", from.raw(), "login", loginId),
                Words.say("card.value.ofLogin", "from", from.said(), "login", loginId), false);
    }

    private static OrchestratorAccounts.Kind kind(SettingEdit edit) {
        return guard(() -> OrchestratorAccountOperations.kind(require(edit, "kind")));
    }

    private static ClaudeAccountsApi.Account find(ClaudeAccountsApi.Overview now, SettingEdit edit) {
        String id = requireId(edit);
        return now.accounts().stream().filter(a -> a.name().equals(id)).findFirst()
                .orElseThrow(() -> SettingRefusal.invalid("no such account in that pool"));
    }

    private void requireRoot() {
        if (!operations.canAddByName()) {
            throw SettingRefusal.precondition("the deployment sets no directory for new accounts. Nothing was written.");
        }
    }

    private static String require(SettingEdit edit, String field) {
        String v = text(edit.value(field));
        if (v == null || v.isEmpty()) {
            throw SettingRefusal.missing("'" + field + "' is required");
        }
        return v;
    }

    private static String requireId(SettingEdit edit) {
        if (edit.id() == null) {
            throw SettingRefusal.missing("'id' (the account name) is required");
        }
        return edit.id();
    }

    private static <T> T guard(Supplier<T> call) {
        try {
            return call.get();
        } catch (OrchestratorAccounts.Rejected e) {
            throw SettingRefusal.invalid(e.getMessage());
        } catch (SystemAdmins.Refused e) {
            throw SettingRefusal.forbidden(e.getMessage());
        }
    }
}
