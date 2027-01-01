package com.daquv.quviagent.apps;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.net.URI;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import com.daquv.quviagent.atrest.DeploymentSecrets;
import com.daquv.quviagent.atrest.SignedPayloads;
import com.daquv.quviagent.identity.PersonMcpTokens;
import com.daquv.quviagent.identity.PersonRuns;
import com.daquv.quviagent.mcp.AttachedServers;
import com.daquv.quviagent.mcp.McpAuthMode;
import com.daquv.quviagent.mcp.McpKeyRequired;
import com.daquv.quviagent.mcp.McpServer;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.RelaySettings;

/**
 * invariant — an app calls an MCP Server registered on quring by the name it is registered under, as the
 * person, with the token the person holds for the registered address. quring asks before every tool that does not
 * declare itself read-only, even one whose server would ask on its own, unless the registration says the server asks for
 * itself. An approval holds only for the server it was asked about: removed, or registered again at another address, it
 * runs nothing. A name that is not registered reaches nothing, and neither does a server registered to be called with a
 * credential that is not the calling person's own, or one closed to that person's apps, by either of its names. A key
 * the person has not given for one server stops no call to another; a call to that server itself tells the person to
 * register the key.
 *
 * Rule: QAP-I2, QAP-I3, QAP-I4, QAP-C1
 */
class RegisteredServerAppCallsTest {

    private AppToolCallsTest.FakeServer erp;
    private AppToolCallsTest.FakeServer elsewhere;
    private final Map<String, URI> registered = new ConcurrentSkipListMap<>();
    private final Set<URI> withoutKey = ConcurrentHashMap.newKeySet();
    private final List<String> minted = new CopyOnWriteArrayList<>();
    private final Map<String, Set<String>> closed = new ConcurrentHashMap<>();
    private McpAuthMode authMode = McpAuthMode.OAUTH;
    private AppToolCalls calls;

    @BeforeEach
    void setUp() throws IOException {
        erp = new AppToolCallsTest.FakeServer("erp-itself");
        elsewhere = new AppToolCallsTest.FakeServer("elsewhere-itself");
        DeploymentSecrets secrets = mock(DeploymentSecrets.class);
        when(secrets.derive(anyString(), anyString())).thenReturn(new byte[32]);
        PersonRuns runs = new PersonRuns() {
            @Override
            public boolean startRun(String userId) {
                return true;
            }

            @Override
            public boolean isUsable(String userId) {
                return true;
            }
        };
        PersonMcpTokens tokens = new PersonMcpTokens() {
            @Override
            public String token(String person, URI server) {
                if (withoutKey.contains(server)) {
                    throw new McpKeyRequired("a-keyed");
                }
                minted.add(person + "@" + server);
                return "tok-" + person;
            }
        };
        registered.put("erp", erp.address());
        AttachedServers servers = new AttachedServers(() -> registered.entrySet().stream()
                .map(e -> new McpServer(e.getKey(), e.getValue(), false, false, authMode, null, null)).toList());
        calls = new AppToolCalls(new Relay(RelaySettings.DEFAULT, Clock.systemUTC(), entry -> { }), runs, tokens,
                new SignedPayloads(secrets, Clock.systemUTC()), servers,
                person -> closed.getOrDefault(person, Set.of()), new InMemoryAppConfirmationUses(Clock.systemUTC()),
                new DeploymentReads(List.of(), entry -> { }));
    }

    @AfterEach
    void tearDown() {
        erp.close();
        elsewhere.close();
    }

    @Test
    void aReadOnlyToolRunsAtOnceAsThePersonWithTheTokenForTheRegisteredAddress() {
        assertThat(calls.call("ada", "orders", "erp", "ListThings", Map.of("q", "x")))
                .isEqualTo(new AppToolCalls.Outcome.Done("things for x", null));

        assertThat(minted).as("only that server's address is asked for").containsOnly("ada@" + erp.address());
        assertThat(erp.authorizations).allMatch("Bearer tok-ada"::equals);
    }

    @Test
    void theRegisteredServerIsAskedAboutByTheQuringEvenWhenItWouldAskItself() {
        Map<String, Object> args = Map.of("rows", 3);
        AppToolCalls.Outcome.Confirm quring = (AppToolCalls.Outcome.Confirm) calls.call("ada", "orders", "erp",
                "write_rows", args);
        assertThat(quring.asker()).isEqualTo("quring");
        assertThat(quring.summary()).containsExactly("write_rows (erp)", "rows: 3");
        assertThat(erp.ran).isEmpty();

        // Approved, the call goes out, and the server's own question is put to the person as well.
        AppToolCalls.Outcome.Confirm server = (AppToolCalls.Outcome.Confirm) calls.answer("ada", "orders", "erp",
                "write_rows", args, quring.confirmation(), AppToolCalls.Decision.APPROVE);
        assertThat(server.asker()).isEqualTo("server");
        assertThat(calls.answer("ada", "orders", "erp", "write_rows", args, server.confirmation(),
                AppToolCalls.Decision.APPROVE)).isEqualTo(new AppToolCalls.Outcome.Done("wrote 3 rows", null));
        assertThat(erp.ran).containsExactly("write_rows");
    }

    @Test
    void anApprovalRunsNothingOnceTheRegistrationIsRemovedOrMovedToAnotherAddress() {
        Map<String, Object> args = Map.of("text", "a");
        String moved = ((AppToolCalls.Outcome.Confirm) calls.call("ada", "orders", "erp", "SaveThing", args))
                .confirmation();
        String removed = ((AppToolCalls.Outcome.Confirm) calls.call("ada", "orders", "erp", "SaveThing", args))
                .confirmation();

        registered.put("erp", elsewhere.address());
        assertThat(calls.answer("ada", "orders", "erp", "SaveThing", args, moved, AppToolCalls.Decision.APPROVE))
                .isInstanceOf(AppToolCalls.Outcome.ConfirmationInvalid.class);

        registered.remove("erp");
        assertThat(calls.answer("ada", "orders", "erp", "SaveThing", args, removed, AppToolCalls.Decision.APPROVE))
                .isInstanceOf(AppToolCalls.Outcome.ConfirmationInvalid.class);
        assertThat(calls.call("ada", "orders", "erp", "ListThings", Map.of()))
                .isInstanceOf(AppToolCalls.Outcome.NotFound.class);
        assertThat(erp.ran).isEmpty();
        assertThat(elsewhere.ran).isEmpty();
    }

    @Test
    void aServerClosedToAPersonsAppsIsSentNothingForThatPersonAndServesTheOthers() {
        Map<String, Object> args = Map.of("text", "a");
        String asked = ((AppToolCalls.Outcome.Confirm) calls.call("guest", "orders", "erp", "SaveThing", args))
                .confirmation();
        erp.authorizations.clear();
        minted.clear();
        closed.put("guest", Set.of("erp"));

        for (String name : List.of("erp", "ERP", "erp-itself")) {
            assertThat(calls.call("guest", "orders", name, "ListThings", Map.of())).as(name)
                    .isInstanceOf(AppToolCalls.Outcome.NotFound.class);
        }
        assertThat(calls.answer("guest", "orders", "erp", "SaveThing", args, asked, AppToolCalls.Decision.APPROVE))
                .as("an approval asked for before it closed").isInstanceOf(AppToolCalls.Outcome.ConfirmationInvalid.class);
        assertThat(minted).as("no token is made for it").isEmpty();
        assertThat(erp.authorizations).isEmpty();
        assertThat(erp.ran).isEmpty();

        assertThat(calls.call("ada", "orders", "erp", "ListThings", Map.of("q", "x")))
                .isEqualTo(new AppToolCalls.Outcome.Done("things for x", null));
    }

    @Test
    void aPersonWithAClosedServerDoesNotHaveTheOpenOnesAskedTheirNamesAgainOnEveryCall() {
        registered.put("other", elsewhere.address());
        closed.put("guest", Set.of("other"));
        Map<String, Object> args = Map.of("q", "x");

        calls.call("guest", "orders", "erp-itself", "ListThings", args);
        int first = erp.authorizations.size();
        erp.authorizations.clear();
        assertThat(calls.call("guest", "orders", "erp-itself", "ListThings", args))
                .isEqualTo(new AppToolCalls.Outcome.Done("things for x", null));

        assertThat(erp.authorizations).as("the name is remembered from the first call").hasSize(first - 1);
        assertThat(elsewhere.authorizations).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(value = McpAuthMode.class, names = {"SHARED_HEADER", "SERVICE_TOKEN", "NONE", "UNREAD"})
    void aServerNotCalledWithThePersonsOwnCredentialIsSentNothing(McpAuthMode mode) {
        Map<String, Object> args = Map.of("text", "a");
        String asked = ((AppToolCalls.Outcome.Confirm) calls.call("ada", "orders", "erp", "SaveThing", args))
                .confirmation();
        minted.clear();
        erp.authorizations.clear();
        authMode = mode;

        assertThat(calls.call("ada", "orders", "erp", "ListThings", Map.of()))
                .isInstanceOf(AppToolCalls.Outcome.NotFound.class);
        assertThat(calls.call("ada", "orders", "erp-itself", "ListThings", Map.of()))
                .isInstanceOf(AppToolCalls.Outcome.NotFound.class);
        assertThat(calls.answer("ada", "orders", "erp", "SaveThing", args, asked, AppToolCalls.Decision.APPROVE))
                .isInstanceOf(AppToolCalls.Outcome.ConfirmationInvalid.class);
        assertThat(minted).isEmpty();
        assertThat(erp.authorizations).isEmpty();
        assertThat(erp.ran).isEmpty();
    }

    @Test
    void aServerCalledWithThePersonsOwnKeyIsStillReached() {
        authMode = McpAuthMode.PERSONAL_KEY;

        assertThat(calls.call("ada", "orders", "erp", "ListThings", Map.of("q", "x")))
                .isEqualTo(new AppToolCalls.Outcome.Done("things for x", null));
    }

    @Test
    void aMissingKeyForAnEarlierServerStopsOnlyTheCallsToThatServer() {
        authMode = McpAuthMode.PERSONAL_KEY;
        registered.put("a-keyed", elsewhere.address());
        withoutKey.add(elsewhere.address());

        for (String name : List.of("erp-itself", "erp")) {
            assertThat(calls.call("ada", "orders", name, "ListThings", Map.of("q", "x"))).as(name)
                    .isEqualTo(new AppToolCalls.Outcome.Done("things for x", null));
        }
        for (String name : List.of("elsewhere-itself", "a-keyed")) {
            assertThat(calls.call("ada", "orders", name, "ListThings", Map.of())).as(name)
                    .isInstanceOfSatisfying(AppToolCalls.Outcome.ActionRequired.class,
                            a -> assertThat(a.message()).contains("a-keyed", "API Key"));
        }
        assertThat(elsewhere.authorizations).isEmpty();
        assertThat(elsewhere.ran).isEmpty();
    }

    @Test
    void aNameThatIsNotRegisteredReachesNothing() {
        assertThat(calls.call("ada", "orders", "mes", "ListThings", Map.of()))
                .isInstanceOf(AppToolCalls.Outcome.NotFound.class);
    }
}
