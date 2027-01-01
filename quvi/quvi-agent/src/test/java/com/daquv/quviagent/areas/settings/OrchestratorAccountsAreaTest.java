package com.daquv.quviagent.areas.settings;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.daquv.quviagent.areas.SettingEdit;
import com.daquv.quviagent.areas.SettingPlan;
import com.daquv.quviagent.areas.SettingRefusal;
import com.daquv.quviagent.contract.ClaudeAccountsApi;
import com.daquv.quviagent.credential.OrchestratorAccountOperations;
import com.daquv.quviagent.credential.OrchestratorAccounts;
import com.daquv.quviagent.credential.OrchestratorOAuthLogin;
import com.daquv.quviagent.relay.CardSecrets;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.settings.SystemAdmins;

/**
 * invariant — a Claude account can be added with a token typed into the card, with the authorization code of an OAuth login the
 * conversation started or by name alone, a Codex account by name alone only, the code is typed into the card and never passed
 * through the model, and where the deployment cannot add an account the one-time code is not spent.
 *
 * Rule: AGH-I33
 */
class OrchestratorAccountsAreaTest {

    private static final OrchestratorAccounts.Kind CLAUDE = OrchestratorAccounts.Kind.CLAUDE;

    private OrchestratorAccountOperations operations;
    private OrchestratorOAuthLogin oauth;
    private OrchestratorAccountsArea area;

    @BeforeEach
    void setUp() {
        operations = mock(OrchestratorAccountOperations.class);
        oauth = mock(OrchestratorOAuthLogin.class);
        when(operations.canAddByName()).thenReturn(true);
        area = new OrchestratorAccountsArea(mock(SystemAdmins.class), operations, oauth);
    }

    private static SettingEdit add(Map<String, Object> values) {
        return new SettingEdit("add", null, values);
    }

    @Test
    void testStartsALoginWithoutACardAndReturnsItsUrlAndId() {
        OrchestratorOAuthLogin.StartResult started = new OrchestratorOAuthLogin.StartResult("login-1", "claude", "my-claude",
                "https://example.test/authorize", Instant.EPOCH, "go");
        when(oauth.start("root", CLAUDE, "my-claude")).thenReturn(started);

        Object result = area.test("root", new SettingEdit("test", null, Map.of("kind", "claude", "name", "my-claude")));

        assertThat(result).isSameAs(started);
    }

    @Test
    void testIsRefusedWhereTheDeploymentCannotAddAnAccount() {
        when(operations.canAddByName()).thenReturn(false);

        assertThatThrownBy(() -> area.test("root", new SettingEdit("test", null, Map.of("kind", "claude", "name", "x"))))
                .isInstanceOf(SettingRefusal.class);
        verify(oauth, never()).start(any(), any(), any());
    }

    @Test
    void theCardForAnOAuthAddAsksForTheCodeAndTheCardForAPlainAddAsksForTheToken() {
        SettingPlan oauthPlan = area.plan("root", add(Map.of("kind", "claude", "name", "a", "loginId", "login-1")));
        SettingPlan tokenPlan = area.plan("root", add(Map.of("kind", "claude", "name", "a", "token", SettingEdit.SECRET_MARKER)));

        assertThat(oauthPlan.changes()).extracting(ConfirmCard.Change::target).containsExactly("account", "authCode");
        assertThat(tokenPlan.changes()).extracting(ConfirmCard.Change::target).containsExactly("account", "token");
    }

    @Test
    void anOAuthAddExchangesTheTypedCodeAndSealsTheTokenItGets() {
        when(oauth.exchange("root", CLAUDE, "a", "login-1", "code#state")).thenReturn("oauth-token");

        Object result = area.apply("root", add(Map.of("kind", "claude", "name", "a", "loginId", "login-1")),
                new CardSecrets(Map.of("authCode", "code#state")));

        assertThat(result).isEqualTo("added");
        verify(operations).add("root", CLAUDE, "a", "oauth-token");
    }

    @Test
    void anEmptyCodeOnTheCardWritesNothingAndSpendsNothing() {
        assertThatThrownBy(() -> area.apply("root", add(Map.of("kind", "claude", "name", "a", "loginId", "login-1")),
                new CardSecrets(Map.of()))).isInstanceOf(SettingRefusal.class);

        verify(oauth, never()).exchange(any(), any(), any(), any(), any());
        verify(operations, never()).add(any(), any(), any(), any());
    }

    @Test
    void whereTheDeploymentCannotAddAnAccountTheCodeIsNotExchanged() {
        when(operations.canAddByName()).thenReturn(false);

        assertThatThrownBy(() -> area.apply("root", add(Map.of("kind", "claude", "name", "a", "loginId", "login-1")),
                new CardSecrets(Map.of("authCode", "code")))).isInstanceOf(SettingRefusal.class);

        verify(oauth, never()).exchange(any(), any(), any(), any(), any());
    }

    @Test
    void aTokenTypedIntoTheCardStillAddsTheAccountAsBefore() {
        Object result = area.apply("root", add(Map.of("kind", "claude", "name", "a", "token", SettingEdit.SECRET_MARKER)),
                new CardSecrets(Map.of("token", " tok ")));

        assertThat(result).isEqualTo("added");
        verify(operations).add(eq("root"), eq(CLAUDE), eq("a"), eq("tok"));
        verify(oauth, never()).exchange(any(), any(), any(), any(), any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"claude", "codex"})
    void anAccountAddedByNameAloneIsToSignInInItsDirectory(String kind) {
        SettingEdit edit = add(Map.of("kind", kind, "name", "a"));

        SettingPlan plan = area.plan("root", edit);
        Object result = area.apply("root", edit, CardSecrets.NONE);

        assertThat(plan.changes()).extracting(ConfirmCard.Change::target).containsExactly("account", "signIn");
        assertThat(result).isEqualTo("added");
        verify(operations).add("root", OrchestratorAccountOperations.kind(kind), "a", null);
    }

    @Test
    void aBlankTokenOnACardThatAskedForOneWritesNothing() {
        assertThatThrownBy(() -> area.apply("root",
                add(Map.of("kind", "claude", "name", "a", "token", SettingEdit.SECRET_MARKER)),
                new CardSecrets(Map.of("token", " ")))).isInstanceOf(SettingRefusal.class);

        verify(operations, never()).add(any(), any(), any(), any());
    }

    @Test
    void aCodexAccountIsRefusedATokenOrALoginBeforeTheCard() {
        for (Map<String, Object> signIn : List.<Map<String, Object>>of(Map.of("token", SettingEdit.SECRET_MARKER),
                Map.of("loginId", "login-1"), Map.of("authCode", SettingEdit.SECRET_MARKER))) {
            Map<String, Object> values = new HashMap<>(signIn);
            values.put("kind", "codex");
            values.put("name", "a");

            assertThatThrownBy(() -> area.plan("root", add(values))).isInstanceOf(SettingRefusal.class);
        }
    }

    @Test
    void aCodeWithoutItsLoginIsRefusedInsteadOfAddingTheAccountByNameAlone() {
        assertThatThrownBy(() -> area.plan("root",
                add(Map.of("kind", "claude", "name", "a", "authCode", SettingEdit.SECRET_MARKER))))
                .isInstanceOf(SettingRefusal.class);
    }

    @Test
    void theReadCarriesTheUsageAndTheHoldTheScreenShowsAndLeavesOutWhatIsUnknown() {
        ClaudeAccountsApi.Account full = new ClaudeAccountsApi.Account("a", null, "TOKEN", false, "2026-12-19T05:00:00Z",
                0L, "/pool/.claude-a", null, null, 40, "2026-12-25T00:00:00Z", null, null);
        when(operations.overview(eq("root"), any())).thenReturn(new ClaudeAccountsApi.Overview(
                new ClaudeAccountsApi.Pool(true, "pool", "container", null, true), List.of(full)));

        Map<?, ?> pool = (Map<?, ?>) ((Map<?, ?>) area.read("root")).get("claude");

        Map<?, ?> account = (Map<?, ?>) ((List<?>) pool.get("accounts")).get(0);
        assertThat(account.keySet()).map(String::valueOf).containsExactly("name", "signIn", "paused", "conversations",
                "limitedUntil", "sevenDayUtil", "sevenDayReset");
        assertThat(account.get("limitedUntil")).isEqualTo("2026-12-19T05:00:00Z");
        assertThat(account.get("sevenDayUtil")).isEqualTo(40);
    }
}
