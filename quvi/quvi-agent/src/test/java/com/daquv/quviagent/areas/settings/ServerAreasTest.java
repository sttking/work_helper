package com.daquv.quviagent.areas.settings;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import com.daquv.quviagent.areas.SettingEdit;
import com.daquv.quviagent.areas.SettingPlan;
import com.daquv.quviagent.areas.SettingRefusal;
import com.daquv.quviagent.remotedir.KeptAccounts;
import com.daquv.quviagent.remotedir.SealedAccounts;
import com.daquv.quviagent.remotedir.ServerManagers;
import com.daquv.quviagent.words.InEnglish;
import com.jcraft.jsch.JSch;
import com.jcraft.jsch.KeyPair;

/**
 * invariant — the conversation changes the 서버 screen's lists, switches, kept accounts, host key pins and always-ask patterns
 * only behind a card that shows each change from its current value to its new one, and is opened only to the managers the
 * screen opens it to; a switch already in that position, a person already on a list, one's own switch, a pattern already
 * there and pins never made raise no card. A kept account's secrets are fields the person types into the card, never values
 * the agent passes, or what a server's command printed encrypted — then one card shows every domain, the server and the command, and a
 * domain refused at the save does not hide the ones saved; a kept sudo password the write gives no successor is shown as removed, with a
 * warning — and a private key typed into the card's one-line field still opens. A pattern is at most 200 characters.
 *
 * Rule: AGH-I35, RD-I4, RD-I29, RD-I30, RD-I31
 */
@ExtendWith(InEnglish.class)
class ServerAreasTest {

    private static final String DM = "dm@example.com";
    private static final String BM = "bm@example.com";

    private final ServerManagers managers = mock(ServerManagers.class);
    private final SealedAccounts sealed = mock(SealedAccounts.class);
    private final DomainUsersArea users = new DomainUsersArea(managers);
    private final BoxSwitchesArea switches = new BoxSwitchesArea(managers);
    private final KeptAccountsArea keptAccounts = new KeptAccountsArea(managers, sealed);
    private final AlwaysAskArea alwaysAsk = new AlwaysAskArea(managers);

    {
        when(managers.managesDomains(DM)).thenReturn(true);
        when(managers.managesBoxes(BM)).thenReturn(true);
        when(managers.domainUsers(DM, "acme")).thenReturn(Optional.of(new ServerManagers.DomainUsers(
                List.of(new ServerManagers.Person(DM, "Dana")),
                List.of(new ServerManagers.AddedPerson("user1@example.com", "User One", false)), true)));
        when(managers.domainUsers(DM, "nowhere")).thenReturn(Optional.empty());
        when(managers.boxes(BM)).thenReturn(new ServerManagers.BoxesView(true, true, true,
                List.of(new ServerManagers.BoxRow("box-1", 2, null, false, "no-account", true, List.of("/etc"))),
                List.of(new ServerManagers.PersonSwitch("user1@example.com", "User One", false, BM, null))));
        ServerManagers.CustomerServer acme = new ServerManagers.CustomerServer("acme", "password", "192.0.2.50", "/srv/acme", null,
                true, new ServerManagers.DomainUsers(List.of(), List.of(), true), true,
                new KeptAccounts.Summary("deploy", "password", null, null, false, DM, null), null, false, List.of("/data"));
        when(managers.view(DM)).thenReturn(new ServerManagers.ServersView(true, null, true, false,
                List.of(new ServerManagers.ServerRow("acme", "customer", "customer_vpn", null, acme)), List.of(), List.of()));
    }

    @Test
    void onlyTheManagersTheScreenOpensItToReadOrEdit() {
        assertThat(users.mayEdit(DM)).isTrue();
        assertThat(users.mayEdit(BM)).isFalse();
        assertThat(switches.mayEdit(BM)).isTrue();
        assertThat(switches.mayEdit(DM)).isFalse();
    }

    @Test
    void aDomainCardShowsThePersonAddedOrRemoved_andRefusesOneAlreadyThereOrNotThere() {
        SettingPlan add = users.plan(DM, new SettingEdit("add", null, Map.of("domain", "acme", "userId", "user2@example.com")));
        assertThat(add.changes()).singleElement().satisfies(c -> {
            assertThat(c.target()).contains("acme").contains("user2@example.com");
            assertThat(c.from()).isEqualTo("(none)");
            assertThat(c.to()).contains("user2@example.com");
        });
        SettingPlan remove = users.plan(DM, new SettingEdit("delete", null, Map.of("domain", "acme", "userId", "user1@example.com")));
        assertThat(remove.changes()).singleElement().satisfies(c -> assertThat(c.shown().to()).isEqualTo("Deleted"));

        assertThatThrownBy(() -> users.plan(DM, new SettingEdit("add", null, Map.of("domain", "acme", "userId", DM))))
                .isInstanceOf(SettingRefusal.class);
        assertThatThrownBy(() -> users.plan(DM, new SettingEdit("delete", null, Map.of("domain", "acme", "userId", "user2@example.com"))))
                .isInstanceOf(SettingRefusal.class);
        assertThatThrownBy(() -> users.plan(DM, new SettingEdit("add", null, Map.of("domain", "nowhere", "userId", "user2@example.com"))))
                .isInstanceOf(SettingRefusal.class);
    }

    @Test
    void aSwitchCardShowsOnToOff_noneForAnUnchangedSwitch_andNoneForOnesOwn() {
        SettingPlan off = switches.plan(BM, new SettingEdit("set", null, Map.of("box", "box-1", "enabled", false)));
        assertThat(off.changes()).singleElement().satisfies(c -> {
            assertThat(c.shown().from()).isEqualTo("On");
            assertThat(c.shown().to()).isEqualTo("Off");
        });
        assertThat(off.effect()).contains("refused");

        assertThat(switches.plan(BM, new SettingEdit("set", null, Map.of("person", "user1@example.com", "enabled", false))).changes())
                .isEmpty();
        assertThatThrownBy(() -> switches.plan(BM, new SettingEdit("set", null, Map.of("person", BM, "enabled", false))))
                .isInstanceOf(SettingRefusal.class);
        assertThatThrownBy(() -> switches.plan(BM, new SettingEdit("set", null, Map.of("box", "box-1", "person", "x", "enabled", false))))
                .isInstanceOf(SettingRefusal.class);
        assertThatThrownBy(() -> switches.plan(BM, new SettingEdit("set", null, Map.of("box", "no-box", "enabled", false))))
                .isInstanceOf(SettingRefusal.class);
    }

    @Test
    void keptAccountsAndPatternsOpenOnlyToTheirManagers() {
        assertThat(keptAccounts.mayEdit(DM)).isTrue();
        assertThat(keptAccounts.mayEdit(BM)).isFalse();
        assertThat(alwaysAsk.mayEdit(DM)).isTrue();
        assertThat(alwaysAsk.mayEdit(BM)).isTrue();
        assertThatThrownBy(() -> alwaysAsk.plan(DM, new SettingEdit("add", null, Map.of("box", "box-1", "pattern", "/var"))))
                .as("a domain manager does not set a box's patterns").isInstanceOf(SettingRefusal.class);
        assertThatThrownBy(() -> alwaysAsk.plan(BM, new SettingEdit("add", null, Map.of("domain", "acme", "pattern", "/var"))))
                .isInstanceOf(SettingRefusal.class);
    }

    @Test
    void anAccountCardShowsTheUserAndThatItsSecretIsTypedOnTheCard_andTheSecretsAreDeclaredFieldsOfTheCard() {
        SettingPlan set = keptAccounts.plan(DM, new SettingEdit("set", null, Map.of("domain", "acme", "kind", "shared",
                "username", "ops", KeptAccountsArea.PASSWORD, SettingEdit.SECRET_MARKER)));
        assertThat(set.changes()).singleElement().satisfies(c -> {
            assertThat(c.from()).isEqualTo("deploy · password");
            assertThat(c.shown().to()).isEqualTo("ops · password (what is typed on this card)");
        });
        assertThat(keptAccounts.fields()).filteredOn(f -> f.secret()).extracting(f -> f.name()).containsExactlyInAnyOrder(
                KeptAccountsArea.PASSWORD, KeptAccountsArea.PRIVATE_KEY, KeptAccountsArea.PASSPHRASE, KeptAccountsArea.JUMP_PASSWORD,
                KeptAccountsArea.JUMP_PRIVATE_KEY, KeptAccountsArea.JUMP_PASSPHRASE, KeptAccountsArea.SUDO_PASSWORD);
        assertThatThrownBy(() -> keptAccounts.plan(DM, new SettingEdit("delete", null, Map.of("domain", "acme", "kind", "agent"))))
                .as("no agent account to remove").isInstanceOf(SettingRefusal.class);
        assertThatThrownBy(() -> keptAccounts.plan(DM, new SettingEdit("reset", null, Map.of("domain", "acme"))))
                .as("nothing pinned to forget").isInstanceOf(SettingRefusal.class);
    }

    private void acmeKeepsSudo() {
        ServerManagers.CustomerServer acme = new ServerManagers.CustomerServer("acme", "password", "192.0.2.50", "/srv/acme", null,
                true, new ServerManagers.DomainUsers(List.of(), List.of(), true), true,
                new KeptAccounts.Summary("deploy", "password", null, null, true, DM, null),
                new ServerManagers.AgentAccount("agent", "key"), false, List.of());
        when(managers.view(DM)).thenReturn(new ServerManagers.ServersView(true, null, true, false,
                List.of(new ServerManagers.ServerRow("acme", "customer", "customer_vpn", null, acme)), List.of(), List.of()));
        when(managers.agentSummary(DM, "acme")).thenReturn(Optional.of(
                new KeptAccounts.Summary("agent", "key", null, null, true, DM, null)));
    }

    @Test
    void savingEitherAccountWithoutItsKeptSudoPassword_showsItRemovedWithAWarning_andGivingOneDoesNotWarn() {
        acmeKeepsSudo();
        for (String kind : List.of("shared", "agent")) {
            SettingPlan without = keptAccounts.plan(DM, new SettingEdit("set", null, Map.of("domain", "acme", "kind", kind,
                    "username", "ops", KeptAccountsArea.PASSWORD, SettingEdit.SECRET_MARKER)));
            assertThat(without.changes()).as(kind).hasSize(2).last().satisfies(c -> {
                assertThat(c.target()).isEqualTo("sudo password of acme");
                assertThat(c.shown().from()).isEqualTo("stored");
                assertThat(c.shown().to()).isEqualTo("Deleted");
            });
            assertThat(without.warning()).as(kind).contains("sudo password").contains("acme");

            SettingPlan with = keptAccounts.plan(DM, new SettingEdit("set", null, Map.of("domain", "acme", "kind", kind, "username", "ops",
                    KeptAccountsArea.PASSWORD, SettingEdit.SECRET_MARKER, KeptAccountsArea.SUDO_PASSWORD, SettingEdit.SECRET_MARKER)));
            assertThat(with.warning()).as(kind).isNull();
        }
    }

    @Test
    void anEncryptedAccountWithoutTheKeptSudoPassword_orWithAnEmptyOne_isShownWithoutItAndWarnedOf() {
        acmeKeepsSudo();
        for (String none : new String[] {null, ""}) {
            when(sealed.open("s1", DM, "id-1")).thenReturn(Optional.of(new SealedAccounts.Opened("c-1", "box-1", "print-accounts",
                    Map.of("acme", new KeptAccounts.Input(new KeptAccounts.Leg("ops", "zz-fake-pw", null, null), null, none)))));
            SettingPlan plan = keptAccounts.plan(DM, RUN);
            assertThat(plan.changes()).singleElement().satisfies(c -> {
                assertThat(c.shown().from()).isEqualTo("deploy · password · sudo password");
                assertThat(c.shown().to()).isEqualTo("ops · password (what was read on box-1)");
            });
            assertThat(plan.warning()).contains("sudo password").contains("acme");
        }
        read("acme");
        assertThat(keptAccounts.plan(DM, RUN).warning()).as("the text gives one").isNull();
    }

    private void read(String... domains) {
        Map<String, KeptAccounts.Input> accounts = new java.util.LinkedHashMap<>();
        for (String d : domains) {
            accounts.put(d, new KeptAccounts.Input(new KeptAccounts.Leg("ops", "zz-fake-pw", null, null), null, "zz-fake-sudo"));
        }
        when(sealed.open("s1", DM, "id-1")).thenReturn(Optional.of(new SealedAccounts.Opened("c-1", "box-1", "print-accounts", accounts)));
    }

    private static final SettingEdit RUN = new SettingEdit("run", null, Map.of("sealed", "id-1"), null, "s1");

    @Test
    void oneCardShowsEveryAccountAServerPrintedEncrypted_withTheServerAndTheCommand_andNoSecret() {
        read("acme");
        SettingPlan plan = keptAccounts.plan(DM, RUN);

        assertThat(plan.changes()).singleElement().satisfies(c -> {
            assertThat(c.target()).contains("acme");
            assertThat(c.from()).isEqualTo("deploy · password");
            assertThat(c.shown().to()).isEqualTo("ops · password · sudo password (what was read on box-1)");
        });
        assertThat(plan.effect()).contains("box-1").contains("print-accounts");
        assertThat(plan.toString()).doesNotContain("zz-fake");
        verify(managers, never()).setAccount(any(), any(), any(), any(), any(), any());
    }

    @Test
    void noCardIsRaisedForADomainThatIsNotThere_norForATextThatDoesNotOpen_norWithAnotherField() {
        read("acme", "nowhere");
        assertThatThrownBy(() -> keptAccounts.plan(DM, RUN)).isInstanceOf(SettingRefusal.class).hasMessageContaining("nowhere");
        assertThatThrownBy(() -> keptAccounts.plan(DM, new SettingEdit("run", null, Map.of("sealed", "id-2"), null, "s1")))
                .isInstanceOf(SettingRefusal.class);
        assertThatThrownBy(() -> keptAccounts.plan(DM, new SettingEdit("run", null, Map.of("sealed", "id-1", "domain", "acme"), null, "s1")))
                .isInstanceOf(SettingRefusal.class);
    }

    @Test
    void eachDomainIsSavedWithTheServerAndTheCallItCameFrom_andARefusedOneIsNamed() {
        read("acme", "beta");
        when(managers.setAccount(eq(DM), eq("acme"), eq(KeptAccounts.Kind.SHARED), any(), eq("box-1"), eq("c-1")))
                .thenReturn(new ServerManagers.Outcome<>(null, "jump-required", false));
        when(managers.setAccount(eq(DM), eq("beta"), eq(KeptAccounts.Kind.SHARED), any(), eq("box-1"), eq("c-1")))
                .thenReturn(new ServerManagers.Outcome<>(null, null, false));

        assertThat(keptAccounts.apply(DM, RUN, null)).asString().contains("acme=NOT saved").contains("beta=saved").doesNotContain("zz-fake");

        when(managers.setAccount(eq(DM), eq("beta"), any(), any(), any(), any())).thenReturn(new ServerManagers.Outcome<>(null, null, true));
        assertThatThrownBy(() -> keptAccounts.apply(DM, RUN, null)).as("none saved is a refusal").isInstanceOf(SettingRefusal.class);
    }

    @Test
    void aPrivateKeyTypedIntoTheCardsOneLineFieldStillOpens() throws Exception {
        KeyPair pair = KeyPair.genKeyPair(new JSch(), KeyPair.RSA, 2048);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        pair.writePrivateKey(out);
        pair.dispose();
        String key = out.toString(StandardCharsets.US_ASCII);
        String typed = key.replace("\n", "").replace("\r", "");

        KeyPair back = KeyPair.load(new JSch(), KeptAccountsArea.rewrap(typed).getBytes(StandardCharsets.UTF_8), null);
        assertThat(back.isEncrypted()).isFalse();
        back.dispose();
        assertThat(KeptAccountsArea.rewrap(key)).as("a key with its lines is left as it is").isEqualTo(key);
    }

    @Test
    void aPatternCardShowsThePatternAddedOrRemoved_andRefusesOneOver200OrAlreadyThere() {
        SettingPlan add = alwaysAsk.plan(DM, new SettingEdit("add", null, Map.of("domain", "acme", "pattern", "conf/secret")));
        assertThat(add.changes()).singleElement().satisfies(c -> assertThat(c.to()).isEqualTo("conf/secret"));
        SettingPlan remove = alwaysAsk.plan(BM, new SettingEdit("delete", null, Map.of("box", "box-1", "pattern", "/etc")));
        assertThat(remove.changes()).singleElement().satisfies(c -> assertThat(c.shown().to()).isEqualTo("Deleted"));

        assertThatThrownBy(() -> alwaysAsk.plan(DM, new SettingEdit("add", null, Map.of("domain", "acme", "pattern", "x".repeat(201)))))
                .isInstanceOf(SettingRefusal.class).hasMessageContaining("200");
        assertThatThrownBy(() -> alwaysAsk.plan(DM, new SettingEdit("add", null, Map.of("domain", "acme", "pattern", "/data"))))
                .isInstanceOf(SettingRefusal.class);
        assertThatThrownBy(() -> alwaysAsk.plan(DM, new SettingEdit("add", null, Map.of("domain", "acme", "box", "box-1",
                "pattern", "/x")))).isInstanceOf(SettingRefusal.class);
    }
}
