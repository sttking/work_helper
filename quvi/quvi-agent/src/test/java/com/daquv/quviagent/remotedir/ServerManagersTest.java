package com.daquv.quviagent.remotedir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.groups.Tuple.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.daquv.quviagent.account.Account;
import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.allowance.Allowances;
import com.daquv.quviagent.commandrule.AlwaysAskPatterns;
import com.daquv.quviagent.limit.UnkeptLimits;
import com.daquv.quviagent.permission.Permissions;
import com.daquv.quviagent.relay.AuditEntry;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * invariant — on the 서버 screen only a domain manager changes who may use a customer domain and only a box manager sets a
 * box's or a person's switch; anyone else is refused as forbidden and nothing changes. A domain manager is always on every
 * list, so adding one is a duplicate; a person never sets their own switch. Each change leaves exactly one Audit Log line,
 * and a write that changes nothing leaves none. Whoever reads the screen sees only the domains they may use; a domain
 * manager sees every domain, and who may use each is shown with it.
 *
 * Rule: RD-I29, RD-I30, RD-C6
 */
class ServerManagersTest {

    private static final String DOMAINS = "dm@example.com";
    private static final String BOXES = "bm@example.com";
    private static final String PERSON = "person@example.com";
    private static final String OTHER = "other@example.com";

    @TempDir
    Path tmp;

    private final Accounts accounts = mock(Accounts.class);
    private final Permissions permissions = mock(Permissions.class);
    private final QuringDomainUserRepository domainUsers = mock(QuringDomainUserRepository.class);
    private final QuringBoxSwitchRepository boxSwitches = mock(QuringBoxSwitchRepository.class);
    private final QuringPersonBoxSwitchRepository personSwitches = mock(QuringPersonBoxSwitchRepository.class);
    private final List<AuditEntry> audit = new ArrayList<>();
    private final Map<QuringDomainUser.Key, QuringDomainUser> listed = new LinkedHashMap<>();
    private final Map<String, QuringBoxSwitch> boxRows = new LinkedHashMap<>();
    private final Map<String, QuringPersonBoxSwitch> personRows = new LinkedHashMap<>();

    private ServerManagers managers;

    @BeforeEach
    void setUp() throws Exception {
        Path dir = Files.createDirectory(tmp.resolve("domains"));
        Files.writeString(dir.resolve(".env.acme"), "TARGET_HOST=192.0.2.50\nTARGET_DIR=/srv/acme\nSHIP_AGENT_ALLOWED=true\n");
        Files.writeString(dir.resolve(".env.beta"), "TARGET_HOST=192.0.2.60:2222\nTARGET_DIR=~/work\n");
        Path reachFile = tmp.resolve("ssh-reach.json");
        Files.writeString(reachFile, """
                {"generated_at": "2026-12-21T00:00:00Z", "people": {
                  "person@example.com": [
                    {"host": "box-1", "address": "192.0.2.40", "port": 22, "user": "person", "route": "vpn", "tier": 2},
                    {"host": "box-1", "address": "192.0.2.41", "port": 22, "user": "person", "route": "vpn", "tier": 2}
                  ],
                  "other@example.com": [
                    {"host": "box-2", "address": "192.0.2.42", "port": 22, "user": "other", "route": "vpn", "tier": 1}
                  ]
                }}
                """);
        RemoteDirSettings settings = new RemoteDirSettings(reachFile.toString(), dir.toString(), "", List.of());
        ReachFileReader reach = new ReachFileReader(settings, new ObjectMapper());
        CustomerDomainStore domains = new CustomerDomainStore(settings);

        for (String p : List.of(DOMAINS, BOXES, PERSON, OTHER)) {
            when(accounts.usable(p)).thenReturn(Optional.of(new Account(p, p.substring(0, p.indexOf('@')), Set.of(), List.of(), null)));
        }
        // 대소문자를 가리지 않는 collation 의 DB 처럼 — 다른 표기의 id 도 그 계정을 찾는다.
        when(accounts.known(any())).thenAnswer(i -> {
            Map<String, Accounts.Known> found = new LinkedHashMap<>();
            for (String typed : i.<Collection<String>>getArgument(0)) {
                List.of(DOMAINS, BOXES, PERSON, OTHER).stream().filter(typed::equalsIgnoreCase)
                        .forEach(p -> found.put(p, new Accounts.Known(p, true)));
            }
            return found;
        });
        when(accounts.usable("nobody@example.com")).thenReturn(Optional.empty());
        when(accounts.usableNames()).thenReturn(Map.of());
        when(permissions.holds(anyString(), anyString())).thenReturn(false);
        when(permissions.holds(DOMAINS, RemoteDirPermissions.DOMAIN_MANAGE)).thenReturn(true);
        when(permissions.holds(BOXES, RemoteDirPermissions.BOX_MANAGE)).thenReturn(true);
        when(permissions.admit(anyString(), anyString())).thenAnswer(i -> permissions.holds(i.getArgument(0), i.getArgument(1)));
        when(permissions.holders(RemoteDirPermissions.DOMAIN_MANAGE)).thenReturn(List.of(DOMAINS));

        when(domainUsers.existsById(any())).thenAnswer(i -> listed.containsKey(i.<QuringDomainUser.Key>getArgument(0)));
        when(domainUsers.save(any())).thenAnswer(i -> {
            QuringDomainUser u = i.getArgument(0);
            listed.put(new QuringDomainUser.Key(u.getDomainName(), u.getUserId()), u);
            return u;
        });
        doAnswer(i -> listed.remove(i.<QuringDomainUser.Key>getArgument(0))).when(domainUsers).deleteById(any());
        when(domainUsers.findByDomainNameOrderByAddedAtAscUserIdAsc(anyString())).thenAnswer(i -> listed.values().stream()
                .filter(u -> u.getDomainName().equals(i.getArgument(0))).sorted(Comparator.comparing(QuringDomainUser::getUserId)).toList());
        when(boxSwitches.findById(anyString())).thenAnswer(i -> Optional.ofNullable(boxRows.get(i.<String>getArgument(0))));
        when(boxSwitches.findAll()).thenAnswer(i -> List.copyOf(boxRows.values()));
        when(boxSwitches.save(any())).thenAnswer(i -> {
            QuringBoxSwitch s = i.getArgument(0);
            boxRows.put(s.getBoxName(), s);
            return s;
        });
        when(personSwitches.findById(anyString())).thenAnswer(i -> Optional.ofNullable(personRows.get(i.<String>getArgument(0))));
        when(personSwitches.findAll()).thenAnswer(i -> List.copyOf(personRows.values()));
        when(personSwitches.save(any())).thenAnswer(i -> {
            QuringPersonBoxSwitch s = i.getArgument(0);
            personRows.put(s.getUserId(), s);
            return s;
        });

        CustomerDomainAccess access = new CustomerDomainAccess(domains, reach, accounts, permissions, domainUsers);
        managers = new ServerManagers(reach, domains, access, accounts, permissions, domainUsers, boxSwitches, personSwitches,
                mock(KeptAccounts.class), mock(DomainHostKeys.class), mock(AlwaysAskPatterns.class), new UnkeptLimits(),
                mock(Allowances.class), audit::add);
    }

    @Test
    void aDomainManagerAddsAndRemovesAPerson_eachChangeOneAuditLine() {
        ServerManagers.Outcome<ServerManagers.DomainUsers> added = managers.addDomainUser(DOMAINS, "acme", PERSON);
        assertThat(added.isOk()).isTrue();
        assertThat(added.value().added()).extracting(ServerManagers.AddedPerson::userId).containsExactly(PERSON);
        assertThat(added.value().always()).extracting(ServerManagers.Person::userId).containsExactly(DOMAINS);

        assertThat(managers.addDomainUser(DOMAINS, "acme", PERSON).reason()).isEqualTo(ServerManagers.DUPLICATE);
        assertThat(managers.addDomainUser(DOMAINS, "acme", DOMAINS).reason()).as("a domain manager is always on the list")
                .isEqualTo(ServerManagers.DUPLICATE);

        ServerManagers.Outcome<ServerManagers.DomainUsers> removed = managers.removeDomainUser(DOMAINS, "acme", PERSON);
        assertThat(removed.isOk()).isTrue();
        assertThat(removed.value().added()).isEmpty();
        assertThat(managers.removeDomainUser(DOMAINS, "acme", PERSON).reason()).isEqualTo(ServerManagers.NOT_FOUND);

        assertThat(audit).extracting(AuditEntry::action).containsOnly(AuditEntry.Action.SERVER_ACCESS_CHANGED);
        assertThat(audit).extracting(AuditEntry::tool, AuditEntry::code).containsExactly(
                tuple("domain-user:acme:person_example.com", "add"),
                tuple("domain-user:acme:person_example.com", "remove"));
    }

    @Test
    void aDomainWriteIsRefusedForAnyoneElseAndForWhatIsNotThere() {
        assertThat(managers.addDomainUser(BOXES, "acme", PERSON).forbidden()).isTrue();
        assertThat(managers.removeDomainUser(PERSON, "acme", PERSON).forbidden()).isTrue();
        assertThat(managers.addDomainUser(DOMAINS, "nowhere", PERSON).reason()).isEqualTo(ServerManagers.NOT_FOUND);
        assertThat(managers.addDomainUser(DOMAINS, "acme", "nobody@example.com").reason()).isEqualTo(ServerManagers.NOT_FOUND);
        assertThat(managers.addDomainUser(DOMAINS, "acme", " ").reason()).isEqualTo(ServerManagers.EMPTY);
        assertThat(managers.addDomainUser(DOMAINS, "acme", "x".repeat(101)).reason()).isEqualTo(ServerManagers.TOO_LONG);
        assertThat(listed).isEmpty();
        assertThat(audit).isEmpty();
    }

    @Test
    void aBoxManagerSetsABoxAndAPersonSwitch_butNotTheirOwn_andAnUnchangedSwitchLeavesNoLine() {
        ServerManagers.Outcome<ServerManagers.BoxesView> off = managers.setBoxSwitch(BOXES, "box-2", false);
        assertThat(off.isOk()).isTrue();
        assertThat(off.value().boxes()).filteredOn(b -> b.host().equals("box-2")).singleElement()
                .extracting(ServerManagers.BoxRow::enabled).isEqualTo(false);
        assertThat(managers.setBoxSwitch(BOXES, "box-2", false).isOk()).isTrue();
        assertThat(managers.setBoxSwitch(BOXES, "no-such-box", false).reason()).isEqualTo(ServerManagers.NOT_FOUND);

        assertThat(managers.setPersonSwitch(BOXES, PERSON, false).isOk()).isTrue();
        assertThat(managers.setPersonSwitch(BOXES, BOXES, false).forbidden()).as("nobody sets their own switch").isTrue();
        assertThat(managers.setPersonSwitch(BOXES, "nobody@example.com", false).reason()).isEqualTo(ServerManagers.NOT_FOUND);

        assertThat(audit).extracting(AuditEntry::tool, AuditEntry::code).containsExactly(
                tuple("box-switch:box-2", "off"),
                tuple("person-box-switch:person_example.com", "off"));
    }

    @Test
    void aPersonNamedInAnotherLetterCaseIsTheAccountTheDatabaseFinds() {
        assertThat(managers.setPersonSwitch(BOXES, "BM@example.com", false).forbidden()).as("their own switch").isTrue();
        assertThat(personRows).isEmpty();

        assertThat(managers.setPersonSwitch(BOXES, "Person@example.com", false).isOk()).isTrue();
        assertThat(personRows).as("kept as the account's own id").containsOnlyKeys(PERSON);
    }

    @Test
    void aSwitchWriteIsRefusedForAnyoneButABoxManager() {
        assertThat(managers.setBoxSwitch(DOMAINS, "box-1", false).forbidden()).isTrue();
        assertThat(managers.setPersonSwitch(PERSON, OTHER, false).forbidden()).isTrue();
        assertThat(boxRows).isEmpty();
        assertThat(personRows).isEmpty();
        assertThat(audit).isEmpty();
    }

    @Test
    void thePersonSeesTheirOwnBoxesDimmedWhenTheirSwitchIsOff_theManagerSeesEveryBoxAndPerson() {
        managers.setPersonSwitch(BOXES, PERSON, false);
        ServerManagers.BoxesView mine = managers.boxes(PERSON);
        assertThat(mine.canManage()).isFalse();
        assertThat(mine.mine()).isFalse();
        assertThat(mine.people()).isEmpty();
        assertThat(mine.boxes()).singleElement().satisfies(b -> {
            assertThat(b.host()).isEqualTo("box-1");
            assertThat(b.account()).isEqualTo("person");
            assertThat(b.usable()).isFalse();
            assertThat(b.why()).isEqualTo("person-off");
        });

        ServerManagers.BoxesView all = managers.boxes(BOXES);
        assertThat(all.boxes()).extracting(ServerManagers.BoxRow::host).containsExactly("box-1", "box-2");
        assertThat(all.people()).extracting(ServerManagers.PersonSwitch::userId, ServerManagers.PersonSwitch::enabled)
                .containsExactly(tuple(OTHER, true), tuple(PERSON, false));
    }

    @Test
    void aPersonReadsOnlyTheDomainsTheyMayUse_aDomainManagerReadsEvery_andTheListIsShownWithEach() {
        managers.addDomainUser(DOMAINS, "beta", PERSON);

        ServerManagers.ServersView person = managers.view(PERSON);
        assertThat(person.canManageDomains()).isFalse();
        assertThat(person.candidates()).isEmpty();
        assertThat(person.rows()).extracting(ServerManagers.ServerRow::host, ServerManagers.ServerRow::kind)
                .containsExactly(tuple("box-1", "internal"),
                        tuple("beta", "customer"));
        ServerManagers.CustomerServer beta = person.rows().get(1).customer();
        assertThat(beta.targetHost()).isEqualTo("192.0.2.60:2222");
        assertThat(beta.users().canEdit()).isFalse();
        assertThat(beta.users().added()).extracting(ServerManagers.AddedPerson::userId).containsExactly(PERSON);

        ServerManagers.ServersView manager = managers.view(DOMAINS);
        assertThat(manager.canManageDomains()).isTrue();
        assertThat(manager.rows()).extracting(ServerManagers.ServerRow::host).containsExactly("acme", "beta");
        assertThat(manager.rows()).allSatisfy(r -> assertThat(r.customer().users().canEdit()).isTrue());
    }
}
