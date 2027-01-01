package com.daquv.quviagent.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.Test;

/**
 * invariant — the servers conversations and apps attach to are the registry's list as it is at each call: a server
 * registered or removed is attached or gone from the next call, an app finds one by the name the server says itself
 * before the name it was registered under, and a name that cannot head a tool name is not a server name.
 *
 * Rule: AGH-I29
 */
class AttachedServersTest {

    private static final McpServer DATA = new McpServer("data", URI.create("https://data.example/mcp/data/"), true, false);
    private static final McpServer TICKETS = new McpServer("tickets", URI.create("https://tickets.example/mcp"), false, true);

    private final List<McpServer> registry = new CopyOnWriteArrayList<>();

    private AttachedServers servers(Map<String, String> sayingItself) {
        return new AttachedServers(() -> List.copyOf(registry), Clock.systemUTC(), (server, token) -> new McpClient() {
            @Override
            public List<McpToolSpec> listTools() {
                return List.of();
            }

            @Override
            public McpCallResult call(String toolName, Map<String, Object> arguments, McpAnswer answer) {
                throw new McpClientException("not called");
            }

            @Override
            public String serverName() {
                return sayingItself.get(server.url().toString());
            }
        });
    }

    @Test
    void theListIsTheRegistrysAtEachCall() {
        AttachedServers servers = new AttachedServers(() -> List.copyOf(registry));
        assertThat(servers.isEmpty()).isTrue();

        registry.add(DATA);
        registry.add(TICKETS);
        assertThat(servers.all()).containsExactly(DATA, TICKETS);
        assertThat(servers.all().get(0).audience()).isEqualTo("https://data.example/mcp/data");

        registry.remove(DATA);
        assertThat(servers.all()).containsExactly(TICKETS);
    }

    @Test
    void aServerIsFoundByTheNameItSaysItselfElseByItsRegisteredName() {
        registry.add(DATA);
        registry.add(TICKETS);
        AttachedServers servers = servers(Map.of("https://data.example/mcp/data/", "quvi-data",
                "https://tickets.example/mcp", "tracker"));

        assertThat(servers.namedByItself("quvi-data", s -> () -> "t")).contains(DATA);
        assertThat(servers.namedByItself("data", s -> () -> "t")).isEmpty();
        assertThat(servers.registeredAs("DATA")).contains(DATA);
        assertThat(servers.registeredAs("nope")).isEmpty();
    }

    @Test
    void aNameIsOneToThirtyTwoLowercaseLettersDigitsOrHyphensAndNeverHasAnUnderscore() {
        for (String ok : List.of("a", "quvi-data", "erp2", "a".repeat(32))) {
            assertThat(AttachedServers.NAME.matcher(ok).matches()).as(ok).isTrue();
        }
        for (String bad : List.of("", "a__b", "erp_v2", "Erp", "-a", "a-", "a".repeat(33), "a.b")) {
            assertThat(AttachedServers.NAME.matcher(bad).matches()).as(bad).isFalse();
        }
    }
}
