package com.daquv.quviagent.trigger;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import com.daquv.quviagent.permission.TestPermissions;
import com.daquv.quviagent.runtime.tool.ToolResponse;
import com.daquv.quviagent.store.RoomStore;
import com.daquv.quviagent.store.SessionStore.Member;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * invariant — ReadTurns gives a person only the finished turns they may read (their own; another person's only as a
 * System Admin or a Universe Admin reaching its Universe), and a turn out of their sight answers exactly as one that
 * does not exist. It returns what the turn ran — the SQL, whether it succeeded and how many rows — but never a result
 * row. Turns a Conversation Trigger opened never appear. A turn of a room people talk in is its own person's alone, and
 * only while they are in the room: no role opens it. RecordTurnJudgement writes onto such a turn once and keeps what is
 * already recorded.
 *
 * Rule: MSG-I19, PTG-C3, PTG-C4
 */
@SpringBootTest
class ReadTurnsTest extends TriggerRig {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    @Autowired
    private RoomStore rooms;

    private TurnSight sight;

    @BeforeEach
    void fresh() {
        clean();
        sight = new TurnSight(finished, store, accounts);
    }

    @Test
    void aTurnReadsWithItsSqlAndRowCountButNoRow() throws Exception {
        String turn = turn(OWNER, UNIVERSE, "branch sales last month", true, null);

        JsonNode read = data(read(OWNER, Map.of("workflowId", turn)));

        JsonNode t = read.path("turns").get(0);
        assertThat(t.path("question").asText()).isEqualTo("branch sales last month");
        assertThat(t.path("answer").asText()).isEqualTo("Seoul sold the most.");
        assertThat(t.path("sql").get(0).path("sql").asText()).contains("SUM(amount)");
        assertThat(t.path("sql").get(0).path("succeeded").asBoolean()).isTrue();
        assertThat(t.path("sql").get(0).path("rowCount").asInt()).isEqualTo(3);
        assertThat(read.toString()).doesNotContain("Busan").doesNotContain("Daegu");
    }

    @Test
    void anotherPersonsTurnIsOutOfSight_unlessTheReaderAdministersItsUniverse() throws Exception {
        String others = turn(OTHER, UNIVERSE, "branch sales last month", true, null);

        String refused = read(OWNER, Map.of("workflowId", others));
        String missing = read(OWNER, Map.of("workflowId", "turn-none"));
        assertThat(ToolResponse.errorCode(refused)).isEqualTo(ToolResponse.errorCode(missing));
        assertThat(ToolResponse.errorMessage(refused).replace(others, "X"))
                .isEqualTo(ToolResponse.errorMessage(missing).replace("turn-none", "X"));
        assertThat(ToolResponse.errorCode(read(OWNER, Map.of("scope", "universe"))))
                .isEqualTo(ToolResponse.NOT_AUTHORIZED);
        assertThat(ToolResponse.errorCode(judge(OWNER, others, "analysis"))).isEqualTo(ToolResponse.errorCode(missing));

        TestPermissions.role(jdbc, OWNER, "UNIVERSE_ADMIN");
        assertThat(data(read(OWNER, Map.of("workflowId", others))).path("count").asInt()).isEqualTo(1);
        List<String> window = ids(data(read(OWNER, Map.of("scope", "universe"))));
        assertThat(window).contains(others);
    }

    @Test
    void aTurnInARoomIsItsOwnPersonsAlone_andNoRoleOpensIt() throws Exception {
        String room = rooms.openGroup(person(OTHER), List.of(person("user3"), person("user4")), "Launch", true);
        String asked = turnIn(room, OTHER, "branch sales last month", true, null);
        String missing = read(OWNER, Map.of("workflowId", "turn-none"));
        // 방은 Universe 에 서지 않지만, 서더라도 창으로 새지 않는다.
        store.stampUniverse(room, UNIVERSE);

        for (String role : List.of("UNIVERSE_ADMIN", "SYSTEM_ADMIN")) {
            TestPermissions.role(jdbc, OWNER, role);
            String refused = read(OWNER, Map.of("workflowId", asked));
            assertThat(refused.replace(asked, "turn-none")).as(role).isEqualTo(missing);
            assertThat(ids(data(read(OWNER, Map.of("scope", "universe"))))).as(role).doesNotContain(asked);
            assertThat(ToolResponse.isError(judge(OWNER, asked, "analysis"))).as(role).isTrue();
        }
        assertThat(data(read(OTHER, Map.of("workflowId", asked))).path("turns").get(0).path("question").asText())
                .isEqualTo("branch sales last month");
        assertThat(ids(data(read(OTHER, Map.of())))).contains(asked);

        rooms.leave(room, OTHER);
        assertThat(ToolResponse.isError(read(OTHER, Map.of("workflowId", asked)))).as("left the room").isTrue();
        assertThat(ids(data(read(OTHER, Map.of())))).as("left the room").doesNotContain(asked);
    }

    private static Member person(String id) {
        return new Member(id, Member.PERSON, id, 0);
    }

    @Test
    void turnsATriggerOpenedNeverAppear() throws Exception {
        String asked = turn(OWNER, UNIVERSE, "branch sales", true, null);
        String opened = turn(OWNER, UNIVERSE, "This turn was opened by the Conversation Trigger", true, 42L);

        assertThat(ids(data(read(OWNER, Map.of())))).contains(asked).doesNotContain(opened);
        assertThat(ToolResponse.isError(read(OWNER, Map.of("workflowId", opened)))).isTrue();
    }

    @Test
    void aJudgementIsWrittenOnce() throws Exception {
        String turn = turn(OWNER, UNIVERSE, "branch sales last month", true, null);

        assertThat(data(judge(OWNER, turn, "analysis")).path("analysisIntent").asText()).isEqualTo("recorded");
        assertThat(data(judge(OWNER, turn, "not_analysis")).path("analysisIntent").asText())
                .isEqualTo("already recorded: analysis");
        assertThat(data(read(OWNER, Map.of("workflowId", turn))).path("turns").get(0).path("analysisIntent")
                .asText()).isEqualTo("analysis");
    }

    private String read(String person, Map<String, Object> args) {
        return new ReadTurnsTool(sight, person, UNIVERSE, SEOUL, Clock.systemUTC()).execute(null, "c1",
                ReadTurnsTool.NAME, args);
    }

    private String judge(String person, String workflowId, String intent) {
        return new RecordTurnJudgementTool(sight, store, person).execute(null, "c1", RecordTurnJudgementTool.NAME,
                Map.of("workflowId", workflowId, "analysisIntent", intent));
    }

    private static JsonNode data(String response) throws Exception {
        assertThat(ToolResponse.isError(response)).as(response).isFalse();
        return JsonMappers.DEFAULT.readTree(response).path("data");
    }

    private static List<String> ids(JsonNode data) {
        return data.path("turns").findValuesAsText("workflowId");
    }
}
