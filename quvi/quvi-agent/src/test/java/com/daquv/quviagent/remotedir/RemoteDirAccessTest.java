package com.daquv.quviagent.remotedir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.daquv.quviagent.account.Account;
import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.allowance.Allowances;
import com.daquv.quviagent.commandrule.AlwaysAskPatterns;
import com.daquv.quviagent.commandrule.CommandRulesService;
import com.daquv.quviagent.nativeapp.NativeLinks;
import com.daquv.quviagent.pccall.PcCalls;
import com.daquv.quviagent.permission.Permissions;
import com.daquv.quviagent.store.SessionOwners;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * invariant — a person may use a customer domain only while quring's list on it lets them: every domain manager, the
 * people a domain manager added, and — for a domain on another jump project — those the reach file grants that project.
 * Nobody else sees the domain or its target; an account that cannot sign in uses none, and a reach file that cannot be
 * read now lets nobody use any. An internal box whose box switch is off is offered dimmed, not attachable, and so is every
 * internal box of a person whose person switch is off — a switch never set is on. The list, the reach file and both switches are
 * asked again when the app takes a call up, the person's switch said first. An alias is
 * lower-case letters, digits and '-', starting with a letter or digit, at most 32 characters.
 *
 * Rule: RD-I29, RD-I30, RD-I8, RD-C1
 */
class RemoteDirAccessTest {

    private static final String MANAGER = "manager@example.com";
    private static final String ADDED = "added@example.com";
    private static final String GRANTEE = "grantee@example.com";
    private static final String STRANGER = "stranger@example.com";
    private static final String GONE = "gone@example.com";

    @TempDir
    Path tmp;

    private final Accounts accounts = mock(Accounts.class);
    private final Permissions permissions = mock(Permissions.class);
    private final QuringDomainUserRepository domainUsers = mock(QuringDomainUserRepository.class);
    private final QuringBoxSwitchRepository switches = mock(QuringBoxSwitchRepository.class);
    private final QuringPersonBoxSwitchRepository personSwitches = mock(QuringPersonBoxSwitchRepository.class);
    private final QuringSessionRemoteDirRepository rows = mock(QuringSessionRemoteDirRepository.class);
    private final NativeLinks links = mock(NativeLinks.class);

    private Path reachFile;
    private RemoteDirSettings settings;
    private CustomerDomainStore domains;
    private CustomerDomainAccess access;
    private SessionRemoteDirs remoteDirs;

    @BeforeEach
    void setUp() throws Exception {
        Path domainsDir = Files.createDirectory(tmp.resolve("domains"));
        // "acme" rides its own name; "hub-a" rides the jump project "hub"; "beta" has nobody's jump row.
        Files.writeString(domainsDir.resolve(".env.acme"), "TARGET_HOST=192.0.2.50\nTARGET_DIR=/srv/acme\nSHIP_AGENT_ALLOWED=true\n");
        Files.writeString(domainsDir.resolve(".env.hub-a"),
                "TARGET_HOST=10.0.0.5\nTARGET_DIR=/srv/a\nSHIP_AGENT_ALLOWED=true\nJUMP_PROJECT=hub\n");
        Files.writeString(domainsDir.resolve(".env.beta"), "TARGET_HOST=192.0.2.60:2222\nTARGET_DIR=~/work\n");
        reachFile = tmp.resolve("ssh-reach.json");
        Files.writeString(reachFile, """
                {"generated_at": "2026-12-21T00:00:00Z", "people": {
                  "grantee@example.com": [
                    {"host": "hub", "address": "192.0.2.30", "port": 22, "user": null, "route": "jump",
                     "targets": [{"address": "192.0.2.30", "port": 22}],
                     "jump": {"host": "jump-1", "address": "192.0.2.1", "port": 22, "user": "grantee"}},
                    {"host": "box-on", "address": "192.0.2.40", "port": 22, "user": "grantee", "route": "vpn", "tier": 2},
                    {"host": "box-off", "address": "192.0.2.41", "port": 22, "user": "grantee", "route": "vpn", "tier": 1}
                  ],
                  "added@example.com": [
                    {"host": "acme", "address": "192.0.2.31", "port": 22, "user": null, "route": "jump",
                     "targets": [{"address": "192.0.2.31", "port": 22}],
                     "jump": {"host": "jump-1", "address": "192.0.2.1", "port": 22, "user": "added"}}
                  ]
                }}
                """);
        settings = new RemoteDirSettings(reachFile.toString(), domainsDir.toString(), "", List.of());
        ReachFileReader reach = new ReachFileReader(settings, new ObjectMapper());
        domains = new CustomerDomainStore(settings);

        for (String person : List.of(MANAGER, ADDED, GRANTEE, STRANGER)) {
            when(accounts.usable(person)).thenReturn(Optional.of(new Account(person, person, Set.of(), List.of(), null)));
        }
        when(accounts.usable(GONE)).thenReturn(Optional.empty());
        when(permissions.holds(anyString(), anyString())).thenReturn(false);
        when(permissions.holds(MANAGER, RemoteDirPermissions.DOMAIN_MANAGE)).thenReturn(true);
        when(domainUsers.existsById(any())).thenReturn(false);
        when(domainUsers.existsById(new QuringDomainUser.Key("beta", ADDED))).thenReturn(true);
        when(domainUsers.existsById(new QuringDomainUser.Key("beta", GONE))).thenReturn(true);
        when(switches.findById(anyString())).thenReturn(Optional.empty());
        when(switches.findById("box-off")).thenReturn(Optional.of(new QuringBoxSwitch("box-off", false, MANAGER, null)));
        when(personSwitches.findById(anyString())).thenReturn(Optional.empty());
        when(rows.findBySessionIdOrderByAttachedAtAscAliasAsc(anyString())).thenReturn(List.of());
        when(links.devicesAnywhere(anyString())).thenReturn(List.of());

        access = new CustomerDomainAccess(domains, reach, accounts, permissions, domainUsers);
        remoteDirs = new SessionRemoteDirs(rows, reach, domains, access, new BoxSwitches(switches, personSwitches), links);
    }

    @Test
    void aDomainManagerUsesEveryDomain() {
        assertThat(names(MANAGER)).containsExactly("acme", "beta", "hub-a");
    }

    @Test
    void aPersonAManagerAddedUsesThatDomainOnly() {
        assertThat(names(ADDED)).containsExactly("beta");
    }

    @Test
    void aPersonGrantedTheDomainsOtherJumpProjectUsesIt_butAJumpRowOfADomainsOwnNameGrantsNothing() {
        assertThat(names(GRANTEE)).containsExactly("hub-a");
        // ADDED has a jump row named "acme", the domain's own name: the route, not a grant.
        assertThat(names(ADDED)).doesNotContain("acme");
    }

    @Test
    void anyoneElseAndAnAccountThatCannotSignInUseNone() {
        assertThat(names(STRANGER)).isEmpty();
        assertThat(names(GONE)).as("an account that can no longer sign in reaches nothing").isEmpty();
        assertThat(remoteDirs.candidates(STRANGER)).isEmpty();
    }

    @Test
    void aReachFileThatCannotBeReadNowLetsNobodyUseAnyDomain() throws Exception {
        Files.writeString(reachFile, "{broken");
        assertThat(names(MANAGER)).isEmpty();
    }

    @Test
    void theRouteIsTheReachFiles_andTheRowCarriesNoAccount() {
        Map<String, CustomerDomainAccess.UsableDomain> byName = byName(MANAGER);
        assertThat(byName.get("acme").route()).isEqualTo("jump");
        assertThat(byName.get("acme").row().address()).isEqualTo("192.0.2.31");
        assertThat(byName.get("hub-a").route()).isEqualTo("jump");
        assertThat(byName.get("beta").route()).isEqualTo("customer_vpn");
        assertThat(byName.get("beta").row().address()).isEqualTo("192.0.2.60");
        assertThat(byName.get("beta").row().port()).isEqualTo(2222);
        assertThat(byName.values()).allSatisfy(u -> assertThat(u.row().user()).isNull());
    }

    @Test
    void candidatesListOnlyUsableDomains_thenInternalBoxes_aSwitchedOffBoxDimmed() {
        List<SessionRemoteDirs.Candidate> candidates = remoteDirs.candidates(GRANTEE);

        assertThat(candidates).extracting(SessionRemoteDirs.Candidate::host).containsExactly("hub-a", "box-on", "box-off");
        SessionRemoteDirs.Candidate on = candidates.get(1);
        SessionRemoteDirs.Candidate off = candidates.get(2);
        assertThat(on.kind()).isEqualTo("fleet");
        assertThat(on.usable()).isTrue();
        assertThat(on.account()).isEqualTo("grantee");
        assertThat(off.usable()).isFalse();
        assertThat(off.reason()).contains("박스 관리자");
    }

    @Test
    void aSwitchedOffBoxAndADomainThePersonMayNotUseCannotBeAttached() {
        assertThat(remoteDirs.add("s1", GRANTEE, "logs", "box-off", "/var/log").ok()).isFalse();
        assertThat(remoteDirs.add("s1", STRANGER, "app", "acme", "/srv/acme").ok()).isFalse();
        assertThat(remoteDirs.add("s1", GRANTEE, "logs", "box-on", "/var/log").ok()).isTrue();
    }

    @Test
    void aPersonWhoseSwitchIsOffGetsNoInternalBox_customerDomainsUntouched() {
        when(personSwitches.findById(GRANTEE)).thenReturn(Optional.of(new QuringPersonBoxSwitch(GRANTEE, false, MANAGER, null)));

        List<SessionRemoteDirs.Candidate> candidates = remoteDirs.candidates(GRANTEE);
        assertThat(candidates).filteredOn(c -> c.kind().equals("fleet")).extracting(SessionRemoteDirs.Candidate::host)
                .containsExactly("box-on", "box-off");
        assertThat(candidates).filteredOn(c -> c.kind().equals("fleet")).noneMatch(SessionRemoteDirs.Candidate::usable);
        assertThat(candidates.get(1).reason()).as("the box's own switch is on: the person's is the reason").contains("이 사람의");
        assertThat(candidates.get(2).reason()).as("the box's switch is said first").contains("이 사내 서버를");
        assertThat(candidates.get(0).usable()).as("a customer domain is not an internal box").isTrue();
        assertThat(remoteDirs.add("s1", GRANTEE, "logs", "box-on", "/var/log").ok()).isFalse();
    }

    @Test
    void aCallOnAnAttachedBoxIsRefusedAtCallTimeOnceThePersonSwitchIsOff() {
        when(rows.findById(new QuringSessionRemoteDir.Key("s1", "box")))
                .thenReturn(Optional.of(new QuringSessionRemoteDir("s1", "box", "box-on", "~/app", LocalDateTime.now())));
        when(links.isReachable(GRANTEE)).thenReturn(true);
        PcCalls calls = mock(PcCalls.class);
        when(calls.create(any(), any())).thenReturn("0123abcd");
        RemoteCalls remote = new RemoteCalls(mock(RemoteCallToken.class), mock(SessionOwners.class), rows, remoteDirs, domains, links,
                new CommandRulesService(settings), mock(AlwaysAskPatterns.class), mock(Allowances.class), calls);
        RemoteCalls.Caller turn = new RemoteCalls.Caller("s1", GRANTEE, GRANTEE);
        ObjectNode ls = JsonMappers.DEFAULT.createObjectNode().put("alias", "box").put("command", "ls");

        assertThat(remote.make(turn, RemoteCalls.Op.EXEC, ls).status()).isEqualTo(200);

        when(personSwitches.findById(GRANTEE)).thenReturn(Optional.of(new QuringPersonBoxSwitch(GRANTEE, false, MANAGER, null)));
        RemoteCalls.Answer refused = remote.make(turn, RemoteCalls.Op.EXEC, ls);
        assertThat(refused.status()).isEqualTo(403);
        assertThat(refused.body().path("refused").asText()).contains("이 사람의 사내 서버 사용");
        verify(calls, times(1)).create(any(), any());
    }

    @Test
    void takingACallUpAsksTheListTheReachFileAndBothSwitchesAgain() {
        RemoteCallUses uses = new RemoteCallUses(access, new ReachFileReader(settings, new ObjectMapper()),
                new BoxSwitches(switches, personSwitches));

        assertThat(uses.mayUse("fleet", "box-on", GRANTEE)).isTrue();
        assertThat(uses.mayUse("fleet", "box-on", ADDED)).as("not one of their boxes").isFalse();
        assertThat(uses.mayUse("fleet", "hub", GRANTEE)).as("a jump row is not an internal box").isFalse();
        assertThat(uses.mayUse("ship", "hub-a", GRANTEE)).isTrue();
        assertThat(uses.mayUse("ship", "beta", GRANTEE)).as("not on quring's list for them").isFalse();
        assertThat(uses.mayUse("ship", "beta", ADDED)).isTrue();

        assertThat(uses.takeUpRefusal("fleet", "box-on", GRANTEE)).isNull();
        assertThat(uses.takeUpRefusal("fleet", "box-off", GRANTEE)).isEqualTo(RemoteCallUses.boxOff("box-off"));
        assertThat(uses.takeUpRefusal("ship", "hub-a", GRANTEE)).as("a customer domain has no box switch").isNull();
        when(personSwitches.findById(GRANTEE)).thenReturn(Optional.of(new QuringPersonBoxSwitch(GRANTEE, false, MANAGER, null)));
        assertThat(uses.takeUpRefusal("fleet", "box-off", GRANTEE)).as("the person's switch is said first").isEqualTo(RemoteCallUses.PERSON_OFF);
        assertThat(uses.takeUpRefusal("fleet", "box-on", GRANTEE)).isEqualTo(RemoteCallUses.PERSON_OFF);
    }

    @Test
    void aUseEndsOnlyWhenItIsKnownToHaveEnded_notWhileTheReachFileCannotBeRead() throws Exception {
        RemoteCallUses uses = new RemoteCallUses(access, new ReachFileReader(settings, new ObjectMapper()),
                new BoxSwitches(switches, personSwitches));

        assertThat(uses.useEnded("fleet", "box-on", GRANTEE)).isNull();
        assertThat(uses.useEnded("fleet", "box-on", ADDED)).isEqualTo(RemoteCallUses.notTheirs("fleet", "box-on"));
        assertThat(uses.useEnded("ship", "beta", ADDED)).isNull();
        when(domainUsers.existsById(new QuringDomainUser.Key("beta", ADDED))).thenReturn(false);
        assertThat(uses.useEnded("ship", "beta", ADDED)).isEqualTo(RemoteCallUses.notTheirs("ship", "beta"));

        Files.writeString(reachFile, "{broken");
        assertThat(uses.useEnded("ship", "beta", ADDED)).isNull();
        assertThat(uses.useEnded("fleet", "box-on", ADDED)).isNull();
    }

    @Test
    void aPersonSwitchTurnedBackOnGivesTheBoxesBack() {
        when(personSwitches.findById(GRANTEE)).thenReturn(Optional.of(new QuringPersonBoxSwitch(GRANTEE, true, MANAGER, null)));

        assertThat(remoteDirs.add("s1", GRANTEE, "logs", "box-on", "/var/log").ok()).isTrue();
    }

    @Test
    void anAliasIsLowerCaseLettersDigitsAndHyphenAtMost32() {
        for (String ok : List.of("a", "app-1", "9lives", "a".repeat(32))) {
            assertThat(remoteDirs.add("s1", GRANTEE, ok, "box-on", "/srv").ok()).as(ok).isTrue();
        }
        for (String bad : List.of("", "App", "-app", "app_1", "app.1", "a b", "a".repeat(33))) {
            SessionRemoteDirs.MutationResult r = remoteDirs.add("s1", GRANTEE, bad, "box-on", "/srv");
            assertThat(r.ok()).as(bad).isFalse();
            assertThat(r.reason()).as(bad).contains("32자");
        }
    }

    private List<String> names(String person) {
        return access.usableBy(person).stream().map(u -> u.domain().name()).toList();
    }

    private Map<String, CustomerDomainAccess.UsableDomain> byName(String person) {
        return access.usableBy(person).stream()
                .collect(Collectors.toMap(u -> u.domain().name(), u -> u));
    }
}
