package com.daquv.quviagent.remotedir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.env.MockEnvironment;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * invariant — the deployment's remote-directory settings are each optional, and only a value that is present and
 * malformed stops the start: an issuer address that is not a plain https URL, a trusted git organisation that is not one
 * host and one owner, or more than one. A reach file that breaks after the start reads as no rows; customer domains are
 * read from the deployer's files in their q-play form.
 *
 * Rule: RD-C8, RD-I25, RD-I28, RD-I32
 */
class RemoteDirSourcesTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void settingsDefaultsAndValidValues() {
        RemoteDirSettings empty = RemoteDirSettings.read(new MockEnvironment());
        assertFalse(empty.hasReachFile());
        assertFalse(empty.hasDomainsDir());
        assertFalse(empty.hasSshIssuer());
        assertEquals(List.of(), empty.trustedGitOrgs());

        MockEnvironment env = new MockEnvironment()
                .withProperty("quvi.agent.remote.reach-file", "/etc/quring/ssh-reach.json")
                .withProperty("quvi.agent.remote.domains-dir", "/etc/quring/domains")
                .withProperty("quvi.agent.remote.ssh-issuer-url", "https://issuer.example.com/")
                .withProperty("quvi.agent.remote.trusted-git-orgs", "github.com/acme, github.com/acme");
        RemoteDirSettings s = RemoteDirSettings.read(env);
        assertEquals("https://issuer.example.com", s.sshIssuerUrl());
        assertEquals(List.of("github.com/acme"), s.trustedGitOrgs());

        RemoteDirSettings other = RemoteDirSettings.read(new MockEnvironment()
                .withProperty("quvi.agent.remote.trusted-git-orgs", "git.example.com/platform-team"));
        assertEquals(List.of("git.example.com/platform-team"), other.trustedGitOrgs());
    }

    @Test
    void settingsRejectsMalformedIssuerAndOrgs() {
        MockEnvironment badScheme = new MockEnvironment()
                .withProperty("quvi.agent.remote.ssh-issuer-url", "http://issuer.example.com");
        assertThrows(IllegalStateException.class, () -> RemoteDirSettings.read(badScheme));

        MockEnvironment badQuery = new MockEnvironment()
                .withProperty("quvi.agent.remote.ssh-issuer-url", "https://issuer.example.com?x=1");
        assertThrows(IllegalStateException.class, () -> RemoteDirSettings.read(badQuery));

        for (String org : List.of("acme", "github.com", "github.com/acme/tools", "https://github.com/acme", "github.com/.*",
                "github.com:22/acme", "github.com/-acme")) {
            MockEnvironment badOrg = new MockEnvironment().withProperty("quvi.agent.remote.trusted-git-orgs", org);
            assertThrows(IllegalStateException.class, () -> RemoteDirSettings.read(badOrg), org);
        }
        MockEnvironment twoOrgs = new MockEnvironment()
                .withProperty("quvi.agent.remote.trusted-git-orgs", "github.com/acme, git.example.com/team");
        assertEquals(List.of("github.com/acme", "git.example.com/team"), RemoteDirSettings.read(twoOrgs).trustedGitOrgs());
    }

    @Test
    void theMcpServersAddressIsTheComposeServiceUnlessTheDeploymentNamesAnother() {
        assertEquals("http://quring-agent:8020/mcp/remote", RemoteDirSettings.read(new MockEnvironment()).mcpAddress());
        assertEquals("http://quring-agent:9020/mcp/remote", RemoteDirSettings.read(new MockEnvironment()
                .withProperty("server.port", "9020").withProperty("quvi.agent.remote.mcp-address", "")).mcpAddress());
        assertEquals("https://agent.example.com/mcp/remote", RemoteDirSettings.read(new MockEnvironment()
                .withProperty("quvi.agent.remote.mcp-address", "https://agent.example.com/mcp/remote/")).mcpAddress());
        for (String bad : List.of("agent:8020/mcp/remote", "http://agent:8020", "http://agent:8020/mcp/remote?x=1", "not a url")) {
            MockEnvironment env = new MockEnvironment().withProperty("quvi.agent.remote.mcp-address", bad);
            assertThrows(IllegalStateException.class, () -> RemoteDirSettings.read(env), bad);
        }
    }

    @Test
    void reachFileReaderParsesAndValidates(@TempDir Path tmp) throws Exception {
        Path file = tmp.resolve("ssh-reach.json");
        Files.writeString(file, """
                {
                  "generated_at": "2026-12-21T00:00:00Z",
                  "people": {
                    "alice@example.com": [
                      {"host": "box-1", "address": "192.0.2.10", "port": 22, "user": "alice", "route": "vpn", "tier": 2},
                      {"host": "acme", "address": "192.0.2.20", "port": 22, "user": null, "route": "jump",
                       "targets": [{"address": "192.0.2.20", "port": 22}],
                       "jump": {"host": "jump-1", "address": "192.0.2.1", "port": 22, "user": "jump"}},
                      {"host": "broken"}
                    ]
                  }
                }
                """);
        RemoteDirSettings settings = new RemoteDirSettings(file.toString(), "", "", List.of());
        ReachFileReader reader = new ReachFileReader(settings, mapper);
        reader.validateOnStart();

        ReachFileReader.HostsAnswer answer = reader.forPerson("ALICE@example.com");
        assertTrue(answer.available());
        assertEquals("2026-12-21T00:00:00Z", answer.generatedAt());
        assertEquals(2, answer.hosts().size());
        assertTrue(answer.hosts().get(0).isInternalBox());
        assertFalse(answer.hosts().get(1).isInternalBox());
        assertEquals("192.0.2.20", reader.read().jumpRowOf("acme").address());
        assertNull(reader.read().jumpRowOf("other"));

        Path badFile = tmp.resolve("bad.json");
        Files.writeString(badFile, "{not json");
        ReachFileReader badReader = new ReachFileReader(new RemoteDirSettings(badFile.toString(), "", "", List.of()), mapper);
        assertThrows(IllegalStateException.class, badReader::validateOnStart);

        Files.writeString(file, "{broken after the start");
        assertFalse(reader.read().readable(), "a read that fails after the start reads as no rows");
        assertFalse(reader.forPerson("alice@example.com").available());
        assertTrue(reader.forPerson("alice@example.com").hosts().isEmpty());
    }

    @Test
    void customerDomainStoreReadsEnvFiles(@TempDir Path tmp) throws Exception {
        Files.writeString(tmp.resolve(".env.acme"), """
                # a deployer's file, copied as it was
                TARGET_HOST=192.0.2.50:2222
                TARGET_DIR=/srv/acme
                JUMP_HOST=192.0.2.1
                SHIP_AUTH=password
                SHIP_AGENT_ALLOWED=true
                JUMP_PROJECT=acme-hub
                """);
        Files.writeString(tmp.resolve(".env.beta"), """
                TARGET_HOST=192.0.2.60
                TARGET_DIR=~/work
                SHIP_AGENT_ALLOWED=yes
                """);
        Files.writeString(tmp.resolve(".env.example"), """
                TARGET_HOST=192.0.2.70
                TARGET_DIR=/srv
                """);
        Files.writeString(tmp.resolve(".env.Bad_Name"), """
                TARGET_HOST=192.0.2.80
                TARGET_DIR=/srv
                """);
        CustomerDomainStore store = new CustomerDomainStore(new RemoteDirSettings("", tmp.toString(), "", List.of()));
        List<CustomerDomainStore.CustomerDomain> list = store.list();
        assertEquals(2, list.size());

        CustomerDomainStore.CustomerDomain acme = list.get(0);
        assertEquals("acme", acme.name());
        assertEquals("password", acme.auth());
        assertEquals("192.0.2.50", acme.targetHost());
        assertEquals(2222, acme.targetPort());
        assertEquals("/srv/acme", acme.targetDir());
        assertEquals("192.0.2.1", acme.jump().host());
        assertTrue(acme.agentEnabled());
        assertEquals("acme-hub", acme.jumpProject());

        CustomerDomainStore.CustomerDomain beta = list.get(1);
        assertEquals("beta", beta.name());
        assertEquals("key", beta.auth());
        assertEquals(22, beta.targetPort());
        assertNull(beta.jump());
        assertFalse(beta.agentEnabled(), "the agent switch is on only for the literal true");
        assertEquals("beta", beta.jumpProject(), "no jump project names the domain's own");
    }

    @Test
    void aDomainsAddressIsReadInEveryFormTheSettingsMayHave_andTheUserIsStatedOnlyWhereTheAppLogsInWithIt(@TempDir Path tmp) throws Exception {
        record Case(String raw, String host, int port, String password, String key) {}
        for (Case c : List.of(
                new Case("ops@192.0.2.50:22", "192.0.2.50", 22, "192.0.2.50", "ops@192.0.2.50"),
                new Case("ops@192.0.2.50:2222", "192.0.2.50", 2222, "192.0.2.50", "ops@192.0.2.50"),
                new Case("ssh://ops@db.example.com:2222/", "db.example.com", 2222, "db.example.com", "ops@db.example.com"),
                new Case("ops@[2001:db8::1]:2222", "2001:db8::1", 2222, "[2001:db8::1]", "ops@[2001:db8::1]"),
                new Case("2001:db8::1", "2001:db8::1", 22, "[2001:db8::1]", "[2001:db8::1]"),
                new Case("db.example.com", "db.example.com", 22, "db.example.com", "db.example.com"),
                new Case("ops@host:abc", "ops@host:abc", 22, "ops@host:abc", "ops@host:abc"),
                new Case("a:2222,ops@b:2200", "a:2222,ops@b:2200", 22, "a:2222,ops@b:2200", "a:2222,ops@b:2200"))) {
            for (String auth : List.of("password", "key")) {
                Files.writeString(tmp.resolve(".env.acme"), "TARGET_HOST=" + c.raw() + "\nTARGET_DIR=/srv\nJUMP_HOST=" + c.raw() + "\nSHIP_AUTH="
                        + auth + "\n");
                CustomerDomainStore.CustomerDomain d = new CustomerDomainStore(new RemoteDirSettings("", tmp.toString(), "", List.of()))
                        .find("acme").orElseThrow();
                assertEquals(c.host(), d.targetHost(), c.raw());
                assertEquals(c.port(), d.targetPort(), c.raw());
                assertEquals(d.target(), d.jump(), c.raw());
                assertEquals("key".equals(auth) ? c.key() : c.password(), d.statedHost(d.target()), c.raw());
            }
        }
        for (String unreadable : List.of("ops@host:abc", "host:70000", "@", "a b", "[2001:db8::1")) {
            Files.writeString(tmp.resolve(".env.acme"), "TARGET_HOST=" + unreadable + "\nTARGET_DIR=/srv\nSHIP_AUTH=password\n");
            CustomerDomainStore.CustomerDomain d = new CustomerDomainStore(new RemoteDirSettings("", tmp.toString(), "", List.of()))
                    .find("acme").orElseThrow();
            assertThrows(KeptSessions.SessionRefused.class, () -> KeptSessions.endpointsOf(d), unreadable);
        }
    }

    @Test
    void normalizeDirChecksBoundsAndPrefix() {
        assertEquals("/srv/app", SessionRemoteDirs.normalizeDir("/srv/app/"));
        assertEquals("/", SessionRemoteDirs.normalizeDir("/"));
        assertEquals("~", SessionRemoteDirs.normalizeDir("~"));
        assertEquals("~/work", SessionRemoteDirs.normalizeDir("~/work/"));
        assertNull(SessionRemoteDirs.normalizeDir("relative/path"));
        assertNull(SessionRemoteDirs.normalizeDir(""));
        assertNull(SessionRemoteDirs.normalizeDir("/bad\0path"));
    }

    @Test
    void theFilesLimitIsNoneUnlessSetAndAValueThatIsNoSizeStopsTheStart() {
        MockEnvironment env = new MockEnvironment();
        assertEquals(0, RemoteDirSettings.read(env).filesMaxBytes());
        assertEquals(2147483648L,
                RemoteDirSettings.read(env.withProperty("quvi.agent.remote.files-max-bytes", "2147483648")).filesMaxBytes());
        for (String bad : List.of("1GB", "-1")) {
            assertThrows(IllegalStateException.class,
                    () -> RemoteDirSettings.read(env.withProperty("quvi.agent.remote.files-max-bytes", bad)));
        }
    }
}
