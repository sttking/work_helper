package com.daquv.quviagent.mcpregistry;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.allowance.AllowanceSource;
import com.daquv.quviagent.contract.McpServersApi;
import com.daquv.quviagent.group.GroupRows;
import com.daquv.quviagent.mcp.AttachedServers;
import com.daquv.quviagent.mcp.McpAuthMode;
import com.daquv.quviagent.mcp.McpClientException;
import com.daquv.quviagent.mcp.McpServer;
import com.daquv.quviagent.mcp.PersonalServers;
import com.daquv.quviagent.permission.TestPermissions;
import com.daquv.quviagent.support.JsonMappers;

/**
 * invariant — a person with no permission registers an MCP Server for themselves and nobody else has it: it is saved only
 * after the server answered, its key is sealed and in no read, it stands under a name no server for everybody can have, and
 * the deployment's setting or a Group closes it at once. The link to sign in at it matches a connection in its owner's own
 * read, and in nobody else's.
 *
 * Rule: MSV-I17 · MSV-I18 · MSV-I20 · MSV-I6 · PID-I37
 */
@SpringBootTest(properties = {"test.llm.model-type=vllm", "test.llm.model=test-model"})
@Import({OutsideMcpServers.class, OutsidePersonalServers.class})
class PersonalMcpServersTest {

    private static final String KEY = OutsidePersonalServers.KEY;
    private static final String ADDRESS = OutsidePersonalServers.ADDRESS;

    @Autowired
    private PersonalMcpServers personal;
    @Autowired
    private MyConnections connections;
    @Autowired
    private QuringPersonalMcpServerRepository servers;
    @Autowired
    private OutsidePersonalServers.Handle outside;
    @Autowired
    private McpServersApiTest.Servers declared;
    @Autowired
    private AttachedServers everybodys;
    @Autowired
    private McpServers shared;
    @Autowired
    private List<AllowanceSource> allowances;
    @Autowired
    private PlatformTransactionManager transactions;
    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void anInternalServerThatTakesAKey() {
        TestPermissions.clear(jdbc);
        TestPermissions.account(jdbc, "ann");
        TestPermissions.account(jdbc, "bo");
        GroupRows.clear(jdbc);
        outside.reset();
        outside.setting("privateAddresses", "true");
        outside.accepts = KEY;
        declared.reset();
        // GitHub 의 것과 같은 모양 — 인가 서버를 밝히지만 그 인가 서버는 client 를 스스로 받지 않는다.
        declared.answer = a -> new ProtectedResources.Metadata(a.toString(), List.of("https://login.example/oauth"), List.of());
        declared.authorization = issuer -> new ProtectedResources.AuthorizationServer(true, true, false);
        jdbc.update("DELETE FROM quring_mcp_client_grant");
        jdbc.update("DELETE FROM quring_mcp_client_auth");
        jdbc.update("DELETE FROM quring_audit_log");
    }

    @AfterEach
    void leaveNothing() {
        outside.clear();
        GroupRows.clear(jdbc);
        jdbc.update("DELETE FROM quring_mcp_server WHERE server_nm = 'notes'");
        jdbc.update("DELETE FROM quring_mcp_client_grant");
        jdbc.update("DELETE FROM quring_mcp_client_auth");
    }

    private List<String> attachedTo(String person) {
        return personal.of(person).stream().map(a -> a.server().name()).toList();
    }

    @Test
    void aServerWhoseSignInQuringCannotJoinIsRegisteredWithTheKeyAndIsTheirsAlone() {
        assertThatThrownBy(() -> personal.register("ann", "notes", ADDRESS, null))
                .isInstanceOf(PersonalMcpServers.Refused.class).hasMessageContaining("It takes a key");
        assertThat(personal.list("ann")).isEmpty();

        assertThat(personal.register("ann", "notes", ADDRESS, " Bearer " + KEY + "\n")).isEmpty();

        assertThat(attachedTo("ann")).containsExactly("my_notes");
        assertThat(personal.of("ann").get(0).token().get()).isEqualTo(KEY);
        assertThat(outside.authorizations).last().isEqualTo("Bearer " + KEY);
        assertThat(attachedTo("bo")).isEmpty();
        assertThat(everybodys.all()).extracting(McpServer::name).doesNotContain("my_notes", "notes");
        assertThat(everybodys.inConversation()).extracting(McpServer::name).doesNotContain("my_notes", "notes");
    }

    @Test
    void theKeyIsSealedAndInNoReadOrRecord() {
        personal.register("ann", "notes", ADDRESS, KEY);

        assertThat(outside.storedWith(KEY)).isEmpty();
        assertThat(personal.list("ann").toString()).doesNotContain(KEY);
        assertThat(jdbc.queryForList("SELECT * FROM quring_audit_log").toString()).contains("mcp-server:my_notes")
                .doesNotContain(KEY).doesNotContain(OutsidePersonalServers.HOST);
    }

    @Test
    void aKeyTheServerRefusesIsNotSavedAndTheOneInUseStays() {
        assertThatThrownBy(() -> personal.register("ann", "notes", ADDRESS, "wrong"))
                .isInstanceOf(PersonalMcpServers.Refused.class).hasMessageContaining("401");
        assertThat(personal.list("ann")).isEmpty();

        personal.register("ann", "notes", ADDRESS, KEY);
        assertThatThrownBy(() -> personal.replaceKey("ann", "my_notes", "wrong")).isInstanceOf(PersonalMcpServers.Refused.class);
        assertThat(personal.of("ann").get(0).token().get()).isEqualTo(KEY);

        outside.accepts = "next-key";
        personal.replaceKey("ann", "my_notes", "next-key");
        assertThat(personal.of("ann").get(0).token().get()).isEqualTo("next-key");
    }

    @Test
    void aServerThatSignsPeopleInIsAttachedOnlyOnceTheyConnected() {
        declared.authorization = issuer -> new ProtectedResources.AuthorizationServer(true, true, true);

        Optional<String> connect = personal.register("ann", "notes", ADDRESS, null);

        assertThat(connect.orElseThrow()).startsWith("https://quring.example/api/mcp-oauth/authorize?ticket=");
        assertThat(personal.list("ann")).singleElement().matches(s -> s.signIn() == McpAuthMode.OAUTH && !s.connected());
        assertThat(attachedTo("ann")).as("no conversation is asked to connect first").isEmpty();
    }

    @Test
    void theLinkToSignInMatchesItsOwnersOwnConnectionUnlessItIsClosed() throws Exception {
        declared.authorization = issuer -> new ProtectedResources.AuthorizationServer(true, true, true);
        String ref = refIn(personal.register("ann", "notes", ADDRESS, null).orElseThrow());
        personal.register("bo", "notes", ADDRESS, null);

        assertThat(connections.of("ann")).filteredOn(c -> c.ref().equals(ref)).containsExactly(
                new McpServersApi.PersonalConnection("my_notes", ref, false, null));
        assertThat(connections.of("bo")).extracting(McpServersApi.PersonalConnection::ref).isNotEmpty().doesNotContain(ref);

        jdbc.update("INSERT INTO quring_mcp_client_grant (grant_id, user_id, server_url, client_id, access_token,"
                + " refresh_token, created_at, updated_at) VALUES ('g1', 'ann', ?, 'c', 'sealed-access', 'sealed-refresh', ?, ?)",
                ADDRESS, Timestamp.valueOf("2026-12-28 02:09:00"), Timestamp.valueOf("2026-12-28 05:00:00"));
        assertThat(connections.of("ann")).contains(
                new McpServersApi.PersonalConnection("my_notes", ref, true, "2026-12-28T02:09:00Z"));

        outside.setting("hosts", "api.example.com");
        assertThat(connections.of("ann")).extracting(McpServersApi.PersonalConnection::ref).doesNotContain(ref);
        outside.setting("hosts", "-");
        outside.setting("enabled", "false");
        assertThat(connections.of("ann")).extracting(McpServersApi.PersonalConnection::ref).doesNotContain(ref);
    }

    private static String refIn(String link) throws Exception {
        String ticket = link.split("ticket=")[1];
        return JsonMappers.DEFAULT.readTree(Base64.getUrlDecoder().decode(ticket.split("\\.")[1])).path("c").asText();
    }

    @Test
    void aServerWithAKeyIsNoConnectionToSignInTo() {
        personal.register("ann", "notes", ADDRESS, KEY);

        assertThat(connections.of("ann")).extracting(McpServersApi.PersonalConnection::serverName).doesNotContain("my_notes");
    }

    @Test
    void removingAConnectedServerRecordsTheDroppedConnectionByItsNameAndNotItsAddress() {
        declared.authorization = issuer -> new ProtectedResources.AuthorizationServer(true, true, true);
        personal.register("ann", "notes", ADDRESS, null);
        Timestamp now = Timestamp.from(Instant.now());
        jdbc.update("INSERT INTO quring_mcp_client_grant (grant_id, user_id, server_url, client_id, created_at, updated_at)"
                + " VALUES ('g-notes', 'ann', ?, 'client', ?, ?)", ADDRESS, now, now);
        assertThat(personal.nameAt("ann", ADDRESS + "/")).contains("my_notes");
        assertThat(personal.nameAt("bo", ADDRESS)).isEmpty();

        assertThat(personal.remove("ann", "ann", "my_notes")).isTrue();

        assertThat(jdbc.queryForList("SELECT user_id FROM quring_mcp_client_grant", String.class)).isEmpty();
        assertThat(jdbc.queryForList("SELECT target || ' ' || reason FROM quring_audit_log", String.class))
                .containsExactlyInAnyOrder("mcp-server:my_notes register", "mcp-server:my_notes remove",
                        "mcp-server:my_notes disconnect");
    }

    @Test
    void aServerThatAsksForNothingNeedsNoKey() {
        outside.accepts = null;

        assertThat(personal.register("ann", "notes", ADDRESS, null)).isEmpty();
        assertThat(personal.of("ann").get(0).token().get()).isNull();
    }

    @Test
    void aServerThatTrustsThisDeploymentsSignInIsNotOnesOwn() {
        declared.answer = a -> new ProtectedResources.Metadata(a.toString(), List.of("https://quring.example"), List.of());

        assertThatThrownBy(() -> personal.register("ann", "notes", ADDRESS, null))
                .isInstanceOf(PersonalMcpServers.Refused.class).hasMessageContaining("own sign-in");
        assertThat(personal.list("ann")).isEmpty();
    }

    @Test
    void aServerForEverybodyUnderTheSameNameAndOnesOwnStandApart() {
        personal.register("ann", "notes", ADDRESS, KEY);
        jdbc.update("INSERT INTO quring_mcp_server (server_nm, address, asks_before_writes, quring_issued,"
                + " registered_by, registered_at) VALUES ('notes', 'https://notes.example/mcp', 0, 0, 'admin', ?)",
                Timestamp.from(Instant.now()));

        assertThat(attachedTo("ann")).containsExactly("my_notes");
        assertThat(shared.attachable()).extracting(McpServer::name).contains("notes");
        assertThat(AttachedServers.NAME.matcher(PersonalServers.PREFIX + "notes").matches())
                .as("no server for everybody can be registered under it").isFalse();
        assertThatThrownBy(() -> personal.admissible("ann", "other", "https://notes.example/mcp/"))
                .hasMessageContaining("already registered here for everybody");
    }

    @Test
    void theSettingAndAGroupCloseItAtOnceEvenForAConversationHoldingIt() {
        personal.register("ann", "notes", ADDRESS, KEY);
        PersonalServers.Attached held = personal.of("ann").get(0);

        outside.setting("enabled", "false");
        assertThat(attachedTo("ann")).isEmpty();
        assertThatThrownBy(() -> held.token().get()).isInstanceOf(McpClientException.class);
        assertThatThrownBy(() -> personal.admissible("ann", "x", "https://x.example/mcp")).hasMessageContaining("System Admin");
        outside.setting("enabled", "true");
        assertThat(attachedTo("ann")).containsExactly("my_notes");

        outside.setting("hosts", "api.example.com,*.partner.example");
        assertThat(attachedTo("ann")).isEmpty();
        assertThatThrownBy(() -> personal.admissible("ann", "x", "https://evil-partner.example/mcp")).hasMessageContaining("only at");
        assertThat(personal.admissible("ann", "x", "https://mcp.partner.example/mcp")).isNotNull();
        outside.setting("hosts", "-");

        long guests = GroupRows.group(jdbc, "Guests");
        GroupRows.member(jdbc, guests, "ann");
        GroupRows.restrict(jdbc, guests, "FEATURE_OFF", "PERSONAL_MCP_SERVERS");
        assertThat(attachedTo("ann")).isEmpty();
        assertThat(personal.closedBecause("ann")).isPresent();
        assertThat(personal.closedBecause("bo")).isEmpty();
        assertThat(personal.remove("ann", "ann", "notes")).as("what was registered can still be removed").isTrue();
    }

    @Test
    void closingInternalAddressesTakesOutTheServersThatCanOnlyBeThereAndTheOwnersListSaysSo() {
        personal.register("ann", "name", ADDRESS, KEY);
        // 시험의 서버는 https 로 답하지 않아 등록을 거치지 않고 둔다.
        Map.of("ipv4", "https://10.0.0.5/mcp", "ipv6", "https://[fd00::5]/mcp", "public", "https://mcp.example.com/mcp")
                .forEach((name, address) -> servers.save(new QuringPersonalMcpServer("ann", name, address, McpAuthMode.NONE,
                        null, LocalDateTime.now())));
        PersonalServers.Attached held = personal.of("ann").stream().filter(a -> a.server().name().equals("my_ipv4"))
                .findFirst().orElseThrow();
        assertThat(personal.list("ann")).hasSize(4).allMatch(s -> s.connected() && s.closed() == null);

        outside.setting("privateAddresses", "false");

        assertThat(attachedTo("ann")).containsExactly("my_public");
        assertThatThrownBy(() -> held.token().get()).isInstanceOf(McpClientException.class);
        assertThat(personal.list("ann")).filteredOn(s -> !s.name().equals("my_public")).hasSize(3)
                .allMatch(s -> !s.connected() && s.closed().contains("internal network"));

        outside.setting("privateAddresses", "true");
        assertThat(attachedTo("ann")).containsExactly("my_ipv4", "my_ipv6", "my_name", "my_public");
    }

    @Test
    void anInternalAddressIsRefusedWhereTheDeploymentDoesNotAllowItAndNothingIsSent() {
        outside.setting("privateAddresses", "false");
        outside.named("looks-public.example", "10.1.2.3");

        assertThatThrownBy(() -> personal.register("ann", "notes", "https://looks-public.example/mcp", KEY))
                .isInstanceOf(PersonalMcpServers.Refused.class).hasMessageContaining("internal network");
        assertThat(outside.authorizations).isEmpty();
        assertThat(personal.list("ann")).isEmpty();
    }

    @Test
    void anAddressOrNameThatCannotStandIsRefusedBeforeAnythingIsSent() {
        for (String address : List.of("https://a:b@x.example/mcp", "file:///etc/passwd", "x.example", "https://x.example/#a")) {
            assertThatThrownBy(() -> personal.admissible("ann", "x", address)).as(address)
                    .isInstanceOf(PersonalMcpServers.Refused.class);
        }
        for (String name : List.of("", "Notes", "a__b", "-a", "a".repeat(30))) {
            assertThatThrownBy(() -> personal.admissible("ann", name, "https://x.example/mcp")).as(name)
                    .isInstanceOf(PersonalMcpServers.Refused.class);
        }
        assertThat(personal.admissible("ann", "a".repeat(29), "https://x.example/mcp")).isEqualTo(URI.create("https://x.example/mcp"));
        assertThat(outside.authorizations).isEmpty();
    }

    @Test
    void whoManagesPeopleSeesItAsAnAllowanceAndWithdrawsIt() {
        personal.register("ann", "notes", ADDRESS, KEY);
        AllowanceSource source = allowances.stream().filter(a -> a.kind().equals("mcp-server")).findFirst().orElseThrow();

        assertThat(source.of("ann", false)).singleElement().satisfies(a -> assertThat(a.toString()).contains("my_notes")
                .doesNotContain(OutsidePersonalServers.HOST).doesNotContain(KEY));
        assertThat(source.withdraw("bo", "bo", "my_notes")).isFalse();
        assertThat(source.withdraw("bo", "ann", "my_notes")).isTrue();
        assertThat(attachedTo("ann")).isEmpty();
    }

    @Test
    void anAccountThatIsDeletedLeavesNone() {
        personal.register("ann", "notes", ADDRESS, KEY);
        personal.register("bo", "notes", ADDRESS, KEY);

        new TransactionTemplate(transactions).executeWithoutResult(s -> personal.accountDeleted("ann"));

        assertThat(personal.list("ann")).isEmpty();
        assertThat(attachedTo("bo")).containsExactly("my_notes");
    }

    // 등록을 지운 뒤에 연 동의 링크도 보지 않은 주소로 나가지 않는다.
    @Test
    void theWayToSignInAtAServerNobodyRegisteredIsTheGuardedOne() {
        assertThat(personal.routeFor("ann", ADDRESS)).isNotNull();
        jdbc.update("INSERT INTO quring_mcp_server (server_nm, address, asks_before_writes, quring_issued,"
                + " registered_by, registered_at) VALUES ('notes', ?, 0, 0, 'admin', ?)", ADDRESS, Timestamp.from(Instant.now()));
        assertThat(personal.routeFor("ann", ADDRESS)).isNull();
    }
}
