package com.daquv.quviagent.remotedir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.allowance.Allowances;
import com.daquv.quviagent.allowance.Scope;
import com.daquv.quviagent.commandrule.AlwaysAskPatterns;
import com.daquv.quviagent.limit.LimitVersions;
import com.daquv.quviagent.permission.Permissions;
import com.daquv.quviagent.permission.TestPermissions;
import com.daquv.quviagent.relay.AuditLog;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * invariant — an Allowance on a server that a box switch, a person switch or a domain's list closes is ended by that change, one
 * Audit Log line each, and does not stand again when the limit is lifted. What the change leaves open keeps standing: another
 * box, another person, another kind of server, and a domain the person may still use in another way.
 *
 * Rule: BND-I4
 */
@SpringBootTest(properties = {"quvi.agent.issuer.url=https://quring.example"})
class ClosedServerEndsAllowancesTest {

    private static final String MANAGER = "root";
    private static final String ADA = "ada@example.com";
    private static final String EVE = "eve@example.com";
    private static final Scope ADA_BOX_1 = scope(ADA, "fleet", "box-1");
    private static final Scope ADA_BOX_2 = scope(ADA, "fleet", "box-2");
    private static final Scope EVE_BOX_1 = scope(EVE, "fleet", "box-1");
    private static final Scope ADA_ACME = scope(ADA, "ship", "acme");
    private static final Scope EVE_ACME = scope(EVE, "ship", "acme");
    private static final Scope ADA_BETA = scope(ADA, "ship", "beta");

    @TempDir
    Path tmp;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private Allowances allowances;
    @Autowired
    private Accounts accounts;
    @Autowired
    private Permissions permissions;
    @Autowired
    private QuringDomainUserRepository domainUsers;
    @Autowired
    private QuringBoxSwitchRepository boxSwitches;
    @Autowired
    private QuringPersonBoxSwitchRepository personSwitches;
    @Autowired
    private LimitVersions limits;
    @Autowired
    private AuditLog audit;
    private ServerManagers managers;

    @BeforeEach
    void setUp() throws Exception {
        TestPermissions.clear(jdbc);
        for (String t : List.of("quring_audit_log", "quring_allowance", "quring_limit_version", "quring_text_store")) {
            jdbc.update("DELETE FROM " + t);
        }
        jdbc.update("DELETE FROM quring_deployment_setting WHERE setting_key LIKE 'allowance.%'");
        clearLimits();
        TestPermissions.account(jdbc, ADA);
        TestPermissions.account(jdbc, EVE);
        TestPermissions.grant(jdbc, MANAGER, RemoteDirPermissions.DOMAIN_MANAGE);
        TestPermissions.grant(jdbc, MANAGER, RemoteDirPermissions.BOX_MANAGE);

        Path dir = Files.createDirectory(tmp.resolve("domains"));
        Files.writeString(dir.resolve(".env.acme"), "TARGET_HOST=192.0.2.50\nTARGET_DIR=/srv/app\nSHIP_AGENT_ALLOWED=true\n");
        Files.writeString(dir.resolve(".env.beta"),
                "TARGET_HOST=192.0.2.60\nTARGET_DIR=/srv/app\nSHIP_AGENT_ALLOWED=true\nJUMP_PROJECT=shared\n");
        Path reachFile = tmp.resolve("ssh-reach.json");
        Files.writeString(reachFile, """
                {"generated_at": "2026-12-21T00:00:00Z", "people": {
                  "ada@example.com": [
                    {"host": "box-1", "address": "192.0.2.40", "port": 22, "user": "ada", "route": "vpn", "tier": 2},
                    {"host": "shared", "address": "192.0.2.61", "port": 22, "user": null, "route": "jump",
                     "jump": {"host": "hub", "address": "192.0.2.9", "port": 22, "user": "ada"}}
                  ]
                }}
                """);
        RemoteDirSettings settings = new RemoteDirSettings(reachFile.toString(), dir.toString(), "", List.of());
        ReachFileReader reach = new ReachFileReader(settings, new ObjectMapper());
        CustomerDomainStore domains = new CustomerDomainStore(settings);
        managers = new ServerManagers(reach, domains, new CustomerDomainAccess(domains, reach, accounts, permissions, domainUsers),
                accounts, permissions, domainUsers, boxSwitches, personSwitches, mock(KeptAccounts.class), mock(DomainHostKeys.class),
                mock(AlwaysAskPatterns.class), limits, allowances, audit);
        for (Scope s : List.of(ADA_BOX_1, ADA_BOX_2, EVE_BOX_1, ADA_ACME, EVE_ACME, ADA_BETA)) {
            allowances.give(s, "laptop", "call-1");
        }
        jdbc.update("DELETE FROM quring_audit_log");
    }

    // 같은 context 를 쓰는 다른 class 에 목록과 스위치를 남기지 않는다.
    @AfterEach
    void clearLimits() {
        domainUsers.deleteAll();
        boxSwitches.deleteAll();
        personSwitches.deleteAll();
    }

    @Test
    void aBoxSwitchedOffEndsEverybodysOnThatBox() {
        assertThat(managers.setBoxSwitch(MANAGER, "box-1", false).isOk()).isTrue();
        assertThat(managers.setBoxSwitch(MANAGER, "box-1", true).isOk()).isTrue();

        assertThat(standing()).containsExactly(ADA_BOX_2, ADA_ACME, EVE_ACME, ADA_BETA);
        assertThat(lines()).containsExactly("root|allowance:command:box-1|closed", "root|allowance:command:box-1|closed");
        allowances.give(ADA_BOX_1, "laptop", "call-2");
        assertThat(allowances.standsOn(ADA_BOX_1)).as("chosen anew").containsExactly("laptop");
    }

    @Test
    void aPersonSwitchedOffEndsTheirsOnEveryBox() {
        assertThat(managers.setPersonSwitch(MANAGER, ADA, false).isOk()).isTrue();
        assertThat(managers.setPersonSwitch(MANAGER, ADA, true).isOk()).isTrue();

        assertThat(standing()).containsExactly(EVE_BOX_1, ADA_ACME, EVE_ACME, ADA_BETA);
        assertThat(lines()).containsExactlyInAnyOrder("root|allowance:command:box-1|closed", "root|allowance:command:box-2|closed");
    }

    @Test
    void aPersonTakenOffADomainsListLosesTheirsThereUnlessAnotherWayStillOpensIt() {
        for (String domain : List.of("acme", "beta")) {
            assertThat(managers.addDomainUser(MANAGER, domain, ADA).isOk()).isTrue();
            assertThat(managers.removeDomainUser(MANAGER, domain, ADA).isOk()).isTrue();
        }
        assertThat(managers.addDomainUser(MANAGER, "acme", ADA).isOk()).isTrue();

        assertThat(standing()).containsExactly(ADA_BOX_1, ADA_BOX_2, EVE_BOX_1, EVE_ACME, ADA_BETA);
        assertThat(lines()).containsExactly("root|allowance:command:acme|closed");
    }

    private List<Scope> standing() {
        return List.of(ADA_BOX_1, ADA_BOX_2, EVE_BOX_1, ADA_ACME, EVE_ACME, ADA_BETA).stream().filter(s -> !allowances.standsOn(s).isEmpty()).toList();
    }

    private List<String> lines() {
        return jdbc.queryForList("SELECT actor || '|' || target || '|' || reason FROM quring_audit_log WHERE verb = 'ALLOWANCE_CHANGED'",
                String.class);
    }

    private static Scope scope(String person, String server, String host) {
        return new Scope(person, "s-1", server, host, "/srv/app", "systemctl restart app");
    }
}
