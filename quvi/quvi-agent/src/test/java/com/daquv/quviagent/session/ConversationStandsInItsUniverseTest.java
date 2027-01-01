package com.daquv.quviagent.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.adapter.OpenRequest;
import com.daquv.quviagent.group.GroupRows;
import com.daquv.quviagent.group.Memberships;
import com.daquv.quviagent.identity.PersonRuns;
import com.daquv.quviagent.identity.SessionUniverse;
import com.daquv.quviagent.permission.TestPermissions;
import com.daquv.quviagent.store.SessionStore;

/**
 * invariant — one person who reaches two Universes through two Groups opens two conversations, each standing in the
 * Universe it named, and each conversation's turns run in that Universe, not the person's default. A conversation names
 * only one of its opener's Universes, and with none named stands in the opener's default one. Once the person leaves the
 * Group that reached a conversation's Universe, its next turn is refused before it exists and no work in that Universe
 * starts for them any more. The tools the Groups that apply turn off are
 * turned off in the conversation's turns, and a Group applies only in its own Universe.
 *
 * Rule: PID-I30, PID-I31
 */
@SpringBootTest(properties = {"quvi.agent.issuer.url=https://quring.example",
        "test.mcp-server.url=http://127.0.0.1:1/mcp", "test.llm.model-type=vllm",
        "test.llm.model=test-model"})
class ConversationStandsInItsUniverseTest {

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
    private PersonRuns runs;
    @Autowired
    private SessionStore store;
    @Autowired
    private Memberships memberships;

    private long finance;

    @BeforeEach
    void ada() {
        adapter.drain();
        TestPermissions.clear(jdbc);
        GroupRows.clear(jdbc);
        TestPermissions.account(jdbc, "ada");
        // 기본으로 고른 것은 9 — 그 사람의 Universe 가 아니므로 가장 작은 id(7)가 기본이 된다.
        jdbc.update("UPDATE quvi_user SET universe_id = 9 WHERE user_id = 'ada'");
        GroupRows.reach(jdbc, "ada", 7);
        finance = GroupRows.reach(jdbc, "ada", 8);
    }

    @Test
    void eachConversationsTurnsCarryTheUniverseItStandsIn() throws Exception {
        String inSales = sessions.create("ada", "Ada", null, null, null, null, 7L).id();
        String inFinance = sessions.create("ada", "Ada", null, null, null, null, 8L).id();

        assertThat(sessions.universe(inSales)).isEqualTo(7L);
        assertThat(sessions.universe(inFinance)).isEqualTo(8L);
        sessions.say(inSales, "ada", "hi", null);
        sessions.say(inFinance, "ada", "hi", null);
        adapter.step(6);

        assertThat(openedIn(inSales)).isEqualTo(7L);
        assertThat(openedIn(inFinance)).isEqualTo(8L);
    }

    @Test
    void aConversationNamesOnlyOneOfItsOpenersUniversesAndOtherwiseStandsInTheDefault() throws Exception {
        Integer before = jdbc.queryForObject("SELECT COUNT(*) FROM quring_session", Integer.class);
        assertThatThrownBy(() -> sessions.create("ada", "Ada", null, null, null, null, 9L))
                .isInstanceOf(SessionService.Rejected.class).extracting("code").isEqualTo("universe.notYours");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_session", Integer.class))
                .as("the conversation does not open").isEqualTo(before);

        String plain = sessions.create("ada", "Ada", null, null, null, null).id();
        assertThat(sessions.universe(plain)).isEqualTo(7L);
        assertThat(openedIn(plain)).isEqualTo(7L);

        // 기본을 Finance 로 고르면 다음 대화가 거기 선다.
        jdbc.update("UPDATE quvi_user SET universe_id = 8 WHERE user_id = 'ada'");
        assertThat(sessions.universe(sessions.create("ada", "Ada", null, null, null, null).id())).isEqualTo(8L);
    }

    @Test
    void leavingTheGroupThatReachedTheUniverseStopsTheConversationsNextTurn() throws Exception {
        String inFinance = sessions.create("ada", "Ada", null, null, null, null, 8L).id();
        sessions.say(inFinance, "ada", "hi", null);
        adapter.step(3);
        waitIdle(inFinance);

        GroupRows.leave(jdbc, finance, "ada");

        assertThatThrownBy(() -> sessions.say(inFinance, "ada", "again", null))
                .isInstanceOf(SessionService.Rejected.class).extracting("code").isEqualTo("session.universeChanged");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_workflow WHERE session_id = ?",
                Integer.class, inFinance)).isEqualTo(1);
        // 그 Universe 에 선 다음 일은 시작하지 않는다.
        assertThat(runs.startRun("ada", SessionUniverse.of(8L))).isFalse();

        // 남은 Universe 의 대화는 그대로 이어진다.
        String inSales = sessions.create("ada", "Ada", null, null, null, null, 7L).id();
        assertThat(sessions.say(inSales, "ada", "hi", null).mode()).isEqualTo("started");
        adapter.step(3);
        assertThat(openedIn(inSales)).isEqualTo(7L);
    }

    @Test
    void theToolsTheGroupsThatApplyTurnOffReachTheConversationsTurns() {
        GroupRows.restrict(jdbc, finance, "TOOL_OFF", "ExecuteSql");

        String inFinance = sessions.create("ada", "Ada", null, null, null, null, 8L).id();
        String inSales = sessions.create("ada", "Ada", null, null, null, null, 7L).id();

        assertThat(turnedOff("ada", inFinance)).contains("ExecuteSql");
        assertThat(turnedOff("ada", inSales)).as("Finance does not apply in Sales").doesNotContain("ExecuteSql");
    }

    // 자체 루프는 턴마다 그 턴의 사람과, 대화가 열릴 때 받은 Universe 로 끈 도구를 잰다.
    private Set<String> turnedOff(String person, String sessionId) {
        return memberships.restrictions(person, openedIn(sessionId)).toolsOff();
    }

    // 대화가 열릴 때 어댑터가 받은 Universe — 그 대화의 턴이 그 안에서 돈다.
    private Long openedIn(String sessionId) {
        OpenRequest opened = adapter.opened.stream().filter(r -> r.sessionId().equals(sessionId))
                .reduce((a, b) -> b).orElseThrow();
        return opened.universeId();
    }

    private void waitIdle(String sessionId) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 20_000;
        while (System.currentTimeMillis() < deadline) {
            List<String> running = jdbc.queryForList("SELECT workflow_id FROM quring_workflow WHERE"
                    + " session_id = ? AND workflow_status = 'running'", String.class, sessionId);
            if (running.isEmpty() && sessions.find(sessionId, "ada").map(s -> "idle".equals(s.state()))
                    .orElse(false)) {
                return;
            }
            Thread.sleep(25);
        }
        throw new AssertionError("the turn did not end");
    }
}
