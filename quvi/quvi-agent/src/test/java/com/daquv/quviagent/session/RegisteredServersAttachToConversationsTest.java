package com.daquv.quviagent.session;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.adapter.McpEntry;
import com.daquv.quviagent.adapter.OpenRequest;
import com.daquv.quviagent.mcp.AttachedServers;
import com.daquv.quviagent.mcp.McpServer;
import com.daquv.quviagent.permission.TestPermissions;
import com.daquv.quviagent.store.SessionStore;

/**
 * invariant — a conversation attaches to every MCP Server registered on quring the same way, quvi-data (a server
 * like any other) and another server alike, and to none that is not: a server registered while the deployment runs is in
 * the next turn, a conversation already open included, one removed is gone from it, and no deployment setting names a
 * server. One only a PC can reach is attached to conversations with that conversation's way through the PC, and to nothing else.
 *
 * Rule: AGH-I29
 */
@SpringBootTest(properties = {"quvi.agent.issuer.url=https://quring.example",
        "test.mcp-server.url=https://data.example/mcp/data", "test.llm.model-type=vllm",
        "test.llm.model=test-model"})
class RegisteredServersAttachToConversationsTest {

    @TestConfiguration
    static class Beans {
        @Bean
        @Primary
        StubAdapter stubAdapter(SessionStore store) {
            return new StubAdapter(store);
        }
    }

    @Autowired
    private SessionService sessions;
    @Autowired
    private StubAdapter adapter;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private AttachedServers attachedServers;

    @BeforeEach
    void ada() {
        adapter.drain();
        TestPermissions.clear(jdbc);
        TestPermissions.account(jdbc, "ada");
    }

    @AfterEach
    void removeTickets() {
        jdbc.update("DELETE FROM quring_mcp_server WHERE server_nm = 'tickets'");
    }

    @Test
    void everyRegisteredServerIsAttachedToTheNextConversationAndARemovedOneIsNot() {
        assertThat(attached(openedConversation())).containsExactly("quvi-data=https://data.example/mcp/data");

        registerTickets();
        assertThat(attached(openedConversation())).containsExactly("quvi-data=https://data.example/mcp/data",
                "tickets=https://tickets.example/mcp");

        removeTickets();
        assertThat(attached(openedConversation())).containsExactly("quvi-data=https://data.example/mcp/data");
    }

    // 열린 대화는 열 때의 서버 목록을 쥐고 있어, 등록·삭제가 다음 턴에 닿지 않고 새 대화에만 닿았다.
    @Test
    void aServerRegisteredOrRemovedReachesTheNextTurnOfAConversationAlreadyOpen() throws InterruptedException {
        String id = openedConversation();
        awaitIdle(id);
        int openedBefore = adapter.opened.size();

        registerTickets();
        nextTurn(id);
        assertThat(adapter.opened).hasSize(openedBefore + 1);
        assertThat(attached(id)).containsExactly("quvi-data=https://data.example/mcp/data",
                "tickets=https://tickets.example/mcp");

        removeTickets();
        nextTurn(id);
        assertThat(adapter.opened).hasSize(openedBefore + 2);
        assertThat(attached(id)).containsExactly("quvi-data=https://data.example/mcp/data");

        // 목록이 그대로면 다음 턴은 세션을 다시 열지 않는다.
        nextTurn(id);
        assertThat(adapter.opened).hasSize(openedBefore + 2);
    }

    @Test
    void aServerOnlyAPcReachesIsAttachedWithTheConversationsWayAndOthersWithNone() {
        registerTickets();
        jdbc.update("UPDATE quring_mcp_server SET reached_via_pc = 1 WHERE server_nm = 'tickets'");
        String id = openedConversation();

        List<McpEntry> servers = adapter.opened.stream().filter(r -> r.sessionId().equals(id)).findFirst().orElseThrow().servers();
        assertThat(servers).filteredOn(e -> e.name().equals("quvi-data")).singleElement().matches(e -> e.route() == null);
        assertThat(servers).filteredOn(e -> e.name().equals("tickets")).singleElement()
                .satisfies(e -> assertThat(e.route().sessionId()).isEqualTo(id));
        assertThat(attachedServers.all()).extracting(McpServer::name).as("nothing outside a conversation meets it")
                .doesNotContain("tickets");
    }

    private void registerTickets() {
        jdbc.update("INSERT INTO quring_mcp_server (server_nm, address, asks_before_writes, quring_issued,"
                + " registered_by, registered_at) VALUES ('tickets', 'https://tickets.example/mcp', 0, 0, 'admin', ?)",
                Timestamp.from(Instant.now()));
    }

    private String openedConversation() {
        String id = sessions.create("ada", "Ada", null, null, null, null).id();
        sessions.say(id, "ada", "hi", null);
        adapter.step(3);
        return id;
    }

    private void nextTurn(String sessionId) throws InterruptedException {
        sessions.say(sessionId, "ada", "again", null);
        adapter.step(3);
        awaitIdle(sessionId);
    }

    private void awaitIdle(String sessionId) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (sessions.turnRunning(sessionId)) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("the turn did not end within 20 seconds");
            }
            Thread.sleep(25);
        }
    }

    private List<String> attached(String sessionId) {
        OpenRequest opened = adapter.opened.stream().filter(r -> r.sessionId().equals(sessionId))
                .reduce((a, b) -> b).orElseThrow();
        return opened.servers().stream().map(this::describe).toList();
    }

    private String describe(McpEntry entry) {
        return entry.name() + "=" + URI.create(entry.address().toString());
    }
}
