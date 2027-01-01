package com.daquv.quviagent.trigger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.daquv.quviagent.identity.PersonMcpTokens;
import com.daquv.quviagent.identity.PersonRuns;
import com.daquv.quviagent.identity.TestPeople;
import com.daquv.quviagent.mcp.AttachedServers;
import com.daquv.quviagent.mcp.McpServer;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.ToolRules;
import com.daquv.quviagent.session.WaitSource;

/**
 * boundary — what a conversation waits for is read from a registered MCP Server as the person who waits, with no one asked:
 * so only a tool the server says is read-only is called, one their Group closed is not, and whatever goes wrong is a reason
 * and never a value.
 *
 * Rule: SWT-I2, SWT-I5
 */
class McpWaitSourceTest {

    private static final String PERSON = "owner1";
    private TestSourceServer server;

    @BeforeEach
    void start() throws Exception {
        server = new TestSourceServer(TestSourceServer.Speaks.TOOL_ONLY);
        server.add(PERSON, "{\"id\":7,\"state\":\"open\"}");
        server.add("user2", "{\"id\":8,\"state\":\"merged\"}");
    }

    @AfterEach
    void stop() {
        server.close();
    }

    @Test
    void onlyAToolThatSaysItReadsIsTaken() {
        WaitSource source = source(ToolRules.NONE);
        source.check(PERSON, "test", "ListItems");
        assertThatThrownBy(() -> source.check(PERSON, "test", "CloseItem")).isInstanceOf(WaitSource.Unread.class)
                .hasMessageContaining("only reads");
        assertThatThrownBy(() -> source.check(PERSON, "test", "Nothing")).hasMessageContaining("lists no tool");
        assertThatThrownBy(() -> source.check(PERSON, "elsewhere", "ListItems")).isInstanceOf(WaitSource.Unread.class)
                .hasMessageContaining("elsewhere");
    }

    @Test
    void itReadsAsThePersonWithTheArgumentsGiven() {
        assertThat(source(ToolRules.NONE).read(PERSON, 7L, "test", "ListItems", "{\"number\":7}").at("/items/0/state")
                .asText()).isEqualTo("open");
        assertThat(server.lastArguments.path("number").asInt()).isEqualTo(7);
    }

    @Test
    void aServerKeptToAGroupThePersonIsNotInIsNotRegisteredForThem() {
        WaitSource source = source(new ToolRules(Set.of(), Set.of(), Set.of("test")));
        assertThatThrownBy(() -> source.check(PERSON, "test", "ListItems")).isInstanceOf(WaitSource.Unread.class)
                .hasMessageContaining("no MCP Server is registered as test");
    }

    @Test
    void aRefusalAClosedToolAndAServerThatFailsAreReasons() {
        assertThatThrownBy(() -> source(new ToolRules(Set.of("ListItems"), Set.of())).read(PERSON, 7L, "test", "ListItems",
                "{}")).isInstanceOf(WaitSource.Unread.class).hasMessageContaining("turned the tool");
        server.failing = "try later";
        assertThatThrownBy(() -> source(ToolRules.NONE).read(PERSON, 7L, "test", "ListItems", "{}"))
                .isInstanceOf(WaitSource.Unread.class).hasMessageContaining("try later");
    }

    private WaitSource source(ToolRules rules) {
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
        PersonMcpTokens tokens = (person, address) -> TestPeople.MINTED + person;
        return new McpWaitSource(new SourceServers(new Relay(), runs, tokens,
                new AttachedServers(() -> List.of(new McpServer("test", server.url(), false, false))),
                (person, universe) -> rules));
    }
}
