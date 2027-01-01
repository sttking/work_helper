package com.daquv.quviagent.remotedir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.groups.Tuple.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.ResponseEntity;

import com.daquv.quviagent.account.Account;
import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.allowance.Allowances;
import com.daquv.quviagent.atrest.AtRestCipher;
import com.daquv.quviagent.commandrule.AlwaysAskPatterns;
import com.daquv.quviagent.commandrule.InMemoryAlwaysAsk;
import com.daquv.quviagent.commandrule.RuleKind;
import com.daquv.quviagent.identity.TestPeople;
import com.daquv.quviagent.limit.UnkeptLimits;
import com.daquv.quviagent.permission.Permissions;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.store.LongTexts;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jcraft.jsch.JSch;
import com.jcraft.jsch.KeyPair;

/**
 * invariant — on the 서버 screen a kept account's secrets are write-only: no answer of the screen's routes, to the manager who
 * set them or to anyone else, no refusal and no Audit Log line carries a password, a private key, a passphrase or a sudo
 * password; the screen shows the user names and which kind of secret is kept, and the account's summary only to a domain
 * manager. Only a domain manager sets or removes a domain's accounts, forgets its host key pins and adds or removes its
 * always-ask patterns; only a box manager adds or removes an internal box's; anyone else is refused as forbidden and nothing
 * changes. A pattern is at most 200 characters. Each change is exactly one Audit Log line, naming what changed and never the
 * pattern's words, and a write that changes nothing leaves none.
 *
 * Rule: RD-I4, RD-I28, RD-I30, RD-I31, RD-C6
 */
class ServerKeepingTest {

    private static final String DM = "dm@example.com";
    private static final String BM = "bm@example.com";
    private static final String PERSON = "person@example.com";
    private static final String AS_DM = "Bearer t|" + DM;
    private static final String AS_BM = "Bearer t|" + BM;
    private static final String AS_PERSON = "Bearer t|" + PERSON;

    private static final String PASSWORD = "Pw-target-7d1e";
    private static final String JUMP_PASSWORD = "Pw-jump-3c9a";
    private static final String SUDO = "Pw-sudo-51f0";
    private static final String PASSPHRASE = "phrase-8b2d";
    private static final ObjectMapper JSON = new ObjectMapper().findAndRegisterModules();

    @TempDir
    Path tmp;

    private final Accounts accounts = mock(Accounts.class);
    private final Permissions permissions = mock(Permissions.class);
    private final QuringDomainUserRepository domainUsers = mock(QuringDomainUserRepository.class);
    private final QuringBoxSwitchRepository boxSwitches = mock(QuringBoxSwitchRepository.class);
    private final QuringPersonBoxSwitchRepository personSwitches = mock(QuringPersonBoxSwitchRepository.class);
    private final QuringDomainAccountRepository accountRows = mock(QuringDomainAccountRepository.class);
    private final LongTexts texts = mock(LongTexts.class);
    private final DomainHostKeys hostKeys = mock(DomainHostKeys.class);
    private final Map<QuringDomainAccount.Key, QuringDomainAccount> kept = new LinkedHashMap<>();
    private final Map<String, String> stored = new LinkedHashMap<>();
    private final AtomicBoolean pinned = new AtomicBoolean(true);
    private final List<AuditEntry> audit = new ArrayList<>();
    private final AlwaysAskPatterns patterns = InMemoryAlwaysAsk.patterns();

    private ServersController controller;
    private String privateKey;

    @BeforeEach
    void setUp() throws Exception {
        Path dir = Files.createDirectory(tmp.resolve("domains"));
        Files.writeString(dir.resolve(".env.acme"), "TARGET_HOST=192.0.2.50\nTARGET_DIR=/srv/acme\nSHIP_AGENT_ALLOWED=true\n"
                + "SHIP_AUTH=password\nJUMP_HOST=192.0.2.9\n");
        Files.writeString(dir.resolve(".env.beta"), "TARGET_HOST=192.0.2.60\nTARGET_DIR=/srv/beta\nSHIP_AGENT_ALLOWED=true\n");
        Path reachFile = tmp.resolve("ssh-reach.json");
        Files.writeString(reachFile, """
                {"generated_at": "2026-12-21T00:00:00Z", "people": {
                  "person@example.com": [{"host": "box-1", "address": "192.0.2.40", "port": 22, "user": "person", "route": "vpn", "tier": 2}]
                }}
                """);
        RemoteDirSettings settings = new RemoteDirSettings(reachFile.toString(), dir.toString(), "", List.of());
        ReachFileReader reach = new ReachFileReader(settings, new ObjectMapper());
        CustomerDomainStore domains = new CustomerDomainStore(settings);

        for (String p : List.of(DM, BM, PERSON)) {
            when(accounts.usable(p)).thenReturn(Optional.of(new Account(p, p, Set.of(), List.of(), null)));
        }
        when(accounts.usableNames()).thenReturn(Map.of());
        when(permissions.holds(anyString(), anyString())).thenReturn(false);
        when(permissions.holds(DM, RemoteDirPermissions.DOMAIN_MANAGE)).thenReturn(true);
        when(permissions.holds(BM, RemoteDirPermissions.BOX_MANAGE)).thenReturn(true);
        when(permissions.admit(anyString(), anyString())).thenAnswer(i -> permissions.holds(i.getArgument(0), i.getArgument(1)));
        when(permissions.holders(RemoteDirPermissions.DOMAIN_MANAGE)).thenReturn(List.of(DM));
        // 사람이 도메인 acme 를 쓸 수 있게 목록에 있다.
        QuringDomainUser listed = new QuringDomainUser("acme", PERSON, DM, null);
        when(domainUsers.existsById(any())).thenAnswer(i -> new QuringDomainUser.Key("acme", PERSON).equals(i.getArgument(0)));
        when(domainUsers.findByDomainNameOrderByAddedAtAscUserIdAsc(anyString()))
                .thenAnswer(i -> "acme".equals(i.getArgument(0)) ? List.of(listed) : List.of());
        when(boxSwitches.findAll()).thenReturn(List.of());
        when(boxSwitches.findById(anyString())).thenReturn(Optional.empty());
        when(personSwitches.findAll()).thenReturn(List.of());
        when(personSwitches.findById(anyString())).thenReturn(Optional.empty());

        when(accountRows.findById(any())).thenAnswer(i -> Optional.ofNullable(kept.get(i.<QuringDomainAccount.Key>getArgument(0))));
        when(accountRows.existsById(any())).thenAnswer(i -> kept.containsKey(i.<QuringDomainAccount.Key>getArgument(0)));
        when(accountRows.save(any())).thenAnswer(i -> {
            QuringDomainAccount a = i.getArgument(0);
            kept.put(new QuringDomainAccount.Key(a.getDomainName(), a.getAccountKind()), a);
            return a;
        });
        doAnswer(i -> kept.remove(i.<QuringDomainAccount.Key>getArgument(0))).when(accountRows).deleteById(any());
        doAnswer(i -> stored.put(i.getArgument(0) + "|" + i.getArgument(1) + "|" + i.getArgument(2), i.getArgument(3)))
                .when(texts).write(anyString(), anyString(), anyString(), anyString());
        when(texts.read(anyString(), anyString(), anyString()))
                .thenAnswer(i -> stored.get(i.getArgument(0) + "|" + i.getArgument(1) + "|" + i.getArgument(2)));
        doAnswer(i -> stored.keySet().removeIf(k -> k.startsWith(i.getArgument(0) + "|" + i.getArgument(1) + "|")))
                .when(texts).delete(anyString(), anyString());
        when(hostKeys.pinned(anyString())).thenAnswer(i -> pinned.get());
        when(hostKeys.forget(anyString(), anyString())).thenAnswer(i -> pinned.getAndSet(false));

        KeptAccounts keptAccounts = new KeptAccounts(accountRows, texts, AtRestCipher.withKey(new byte[32]), domains);
        CustomerDomainAccess access = new CustomerDomainAccess(domains, reach, accounts, permissions, domainUsers);
        ServerManagers managers = new ServerManagers(reach, domains, access, accounts, permissions, domainUsers, boxSwitches,
                personSwitches, keptAccounts, hostKeys, patterns, new UnkeptLimits(),
                mock(Allowances.class), audit::add);
        controller = new ServersController(TestPeople.verifier(), managers, mock(SealedAccounts.class));

        KeyPair pair = KeyPair.genKeyPair(new JSch(), KeyPair.RSA, 2048);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        pair.writePrivateKey(out, PASSPHRASE.getBytes(StandardCharsets.UTF_8));
        pair.dispose();
        privateKey = out.toString(StandardCharsets.US_ASCII);
    }

    private static JsonNode body(ResponseEntity<?> r) {
        return JSON.valueToTree(r.getBody());
    }

    private ServersController.AccountInput shared() {
        return new ServersController.AccountInput("deploy", PASSWORD, null, null,
                new ServersController.LegInput("jumper", JUMP_PASSWORD, null, null), SUDO);
    }

    private ServersController.AccountInput agent() {
        return new ServersController.AccountInput("agent", null, privateKey, PASSPHRASE,
                new ServersController.LegInput("jumper", JUMP_PASSWORD, null, null), null);
    }

    private void assertNoSecretIn(Object anything) {
        String text = anything instanceof String s ? s : JSON.valueToTree(anything).toString();
        for (String secret : List.of(PASSWORD, JUMP_PASSWORD, SUDO, PASSPHRASE, "PRIVATE KEY")) {
            assertThat(text).as("no secret is answered back").doesNotContain(secret);
        }
    }

    @Test
    void aKeptAccountsSecretsAreWriteOnly_theScreenShowsUserNamesAndKindsAndTheSummaryOnlyToADomainManager() {
        ResponseEntity<?> set = controller.setAccount(AS_DM, "acme", shared());
        assertThat(set.getStatusCode().value()).isEqualTo(200);
        JsonNode domain = body(set).path("domain");
        assertThat(domain.path("hasAccount").asBoolean()).isTrue();
        assertThat(domain.path("account").path("username").asText()).isEqualTo("deploy");
        assertThat(domain.path("account").path("auth").asText()).isEqualTo("password");
        assertThat(domain.path("account").path("jumpUsername").asText()).isEqualTo("jumper");
        assertThat(domain.path("account").path("sudo").asBoolean()).isTrue();
        assertNoSecretIn(set.getBody());

        ResponseEntity<?> agentSet = controller.setAgentAccount(AS_DM, "acme", agent());
        assertThat(body(agentSet).path("domain").path("agentAccount").toString()).isEqualTo("{\"username\":\"agent\",\"auth\":\"key\"}");
        assertNoSecretIn(agentSet.getBody());

        JsonNode managerView = body(controller.view(AS_DM));
        assertNoSecretIn(managerView);
        JsonNode personView = body(controller.view(AS_PERSON));
        assertNoSecretIn(personView);
        JsonNode acme = personView.path("rows").findValues("customer").stream().filter(c -> "acme".equals(c.path("name").asText()))
                .findFirst().orElseThrow();
        assertThat(acme.path("hasAccount").asBoolean()).isTrue();
        assertThat(acme.path("account").isNull()).as("the shared account's summary is a domain manager's").isTrue();
        assertThat(acme.path("agentAccount").path("username").asText()).isEqualTo("agent");
        assertThat(acme.path("hostKeyPinned").asBoolean()).isTrue();

        // 거절도 보낸 것을 되돌리지 않는다.
        ResponseEntity<?> badKey = controller.setAccount(AS_DM, "acme", new ServersController.AccountInput("deploy", null,
                privateKey, "wrong-" + PASSPHRASE, new ServersController.LegInput("jumper", JUMP_PASSWORD, null, null), SUDO));
        assertThat(badKey.getStatusCode().value()).isEqualTo(400);
        assertThat(body(badKey).path("reason").asText()).isEqualTo("bad-key");
        assertNoSecretIn(badKey.getBody());
        assertThat(shared().toString() + agent().toString() + shared().input().toString()).doesNotContain(PASSWORD, JUMP_PASSWORD,
                SUDO, PASSPHRASE);

        assertThat(stored.values()).as("stored only sealed").allSatisfy(v -> assertThat(v).startsWith(AtRestCipher.MARKER));
        assertNoSecretIn(audit.stream().map(AuditEntry::toString).toList().toString());
    }

    @Test
    void onlyADomainManagerSetsRemovesAndForgets_eachChangeOneAuditLine_andAWriteThatChangesNothingNone() {
        for (String who : List.of(AS_PERSON, AS_BM)) {
            assertThat(controller.setAccount(who, "acme", shared()).getStatusCode().value()).isEqualTo(403);
            assertThat(controller.removeAccount(who, "acme").getStatusCode().value()).isEqualTo(403);
            assertThat(controller.forgetHostKeys(who, "acme").getStatusCode().value()).isEqualTo(403);
        }
        assertThat(kept).isEmpty();
        assertThat(pinned).isTrue();
        assertThat(audit).isEmpty();

        controller.setAccount(AS_DM, "acme", shared());
        controller.setAgentAccount(AS_DM, "acme", agent());
        controller.removeAgentAccount(AS_DM, "acme");
        controller.removeAgentAccount(AS_DM, "acme");
        controller.forgetHostKeys(AS_DM, "acme");
        controller.forgetHostKeys(AS_DM, "acme");
        assertThat(audit).extracting(AuditEntry::actor, AuditEntry::action, AuditEntry::tool, AuditEntry::code).containsExactly(
                tuple(DM, AuditEntry.Action.SERVER_ACCESS_CHANGED, "domain-account:acme:shared", "set"),
                tuple(DM, AuditEntry.Action.SERVER_ACCESS_CHANGED, "domain-account:acme:agent", "set"),
                tuple(DM, AuditEntry.Action.SERVER_ACCESS_CHANGED, "domain-account:acme:agent", "remove"),
                tuple(DM, AuditEntry.Action.SERVER_ACCESS_CHANGED, "domain-host-key:acme", "forget"));

        assertThat(body(controller.setAgentAccount(AS_DM, "beta", agent())).path("reason").asText())
                .as("a domain whose authentication is not password keeps no agent account").isEqualTo("not-password");
        assertThat(body(controller.setAccount(AS_DM, "beta", shared())).path("reason").asText())
                .as("nor the people's shared account — the screen would never show it").isEqualTo("not-password");
        assertThat(body(controller.setAccount(AS_DM, "nowhere", shared())).path("reason").asText()).isEqualTo("not-found");
        assertThat(body(controller.setAccount(AS_DM, "acme", new ServersController.AccountInput("deploy", PASSWORD, null, null, null,
                null))).path("reason").asText()).as("the domain names a jump host").isEqualTo("jump-required");
        assertThat(audit).hasSize(4);
    }

    @Test
    void aDomainsPatternsAreADomainManagers_aBoxsABoxManagers_atMost200Characters_eachChangeOneLineWithoutItsWords() {
        String words = "conf/" + "가".repeat(195);
        assertThat(controller.addDomainPattern(AS_BM, "acme", new ServersController.PatternInput("/data")).getStatusCode().value())
                .isEqualTo(403);
        assertThat(controller.addBoxPattern(AS_DM, "box-1", new ServersController.PatternInput("/etc")).getStatusCode().value())
                .isEqualTo(403);
        assertThat(controller.addBoxPattern(AS_PERSON, "box-1", new ServersController.PatternInput("/etc")).getStatusCode().value())
                .isEqualTo(403);
        assertThat(patterns.of(RuleKind.CUSTOMER, "acme")).isEmpty();
        assertThat(patterns.of(RuleKind.FLEET, "box-1")).isEmpty();

        ResponseEntity<?> added = controller.addDomainPattern(AS_DM, "acme", new ServersController.PatternInput(words));
        assertThat(body(added).path("alwaysAsk").toString()).isEqualTo("[\"" + words + "\"]");
        assertThat(body(controller.addDomainPattern(AS_DM, "acme", new ServersController.PatternInput(words + "x"))).path("reason")
                .asText()).isEqualTo("too-long");
        assertThat(body(controller.addDomainPattern(AS_DM, "acme", new ServersController.PatternInput(words))).path("reason").asText())
                .isEqualTo("duplicate");
        JsonNode boxes = body(controller.addBoxPattern(AS_BM, "box-1", new ServersController.PatternInput("/etc")));
        assertThat(boxes.path("boxes").get(0).path("alwaysAsk").toString()).isEqualTo("[\"/etc\"]");
        assertThat(body(controller.addBoxPattern(AS_BM, "no-box", new ServersController.PatternInput("/etc"))).path("reason").asText())
                .isEqualTo("not-found");
        controller.removeDomainPattern(AS_DM, "acme", new ServersController.PatternInput(words));
        assertThat(body(controller.removeDomainPattern(AS_DM, "acme", new ServersController.PatternInput(words))).path("reason")
                .asText()).isEqualTo("not-found");

        assertThat(audit).extracting(AuditEntry::actor, AuditEntry::tool, AuditEntry::code).containsExactly(
                tuple(DM, "always-ask:customer:acme", "add"),
                tuple(BM, "always-ask:fleet:box-1", "add"),
                tuple(DM, "always-ask:customer:acme", "remove"));
        assertThat(audit).allSatisfy(e -> assertThat(e.toString()).doesNotContain("conf/").doesNotContain("/etc"));
        assertThat(audit.get(0).argBytes()).as("only the pattern's size").isEqualTo(words.getBytes(StandardCharsets.UTF_8).length);

        JsonNode seen = body(controller.view(AS_PERSON));
        assertThat(seen.path("rows").findValues("customer").stream().filter(c -> "acme".equals(c.path("name").asText())).findFirst()
                .orElseThrow().path("alwaysAsk").toString()).as("whoever may use the domain reads its patterns").isEqualTo("[]");
    }
}
