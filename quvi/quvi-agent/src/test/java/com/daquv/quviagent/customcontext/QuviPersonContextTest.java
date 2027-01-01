package com.daquv.quviagent.customcontext;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.identity.TestPeople;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * boundary — quring writes a person's items and commits into quvi-data's own tables on the shared database, in quvi-data's
 * shape: a new item is a user-owned row with quvi-data's columns, an id from quvi-data's sequence in a block quvi-data never hands out,
 * a body in quvi-data's text store chunked as quvi-data chunks it, and target agents and loading nodes quvi-data reads as reaching the
 * Orchestrator. A commit quvi-data took is listed and restorable on quring, one quring took is written in the
 * shape quvi-data reads, and the two are one history: the state quvi-data committed is "nothing changed" to quring.
 *
 * Rule: ACC-A8, ACC-I18, ACC-I25
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestPeople.Identity.class)
class QuviPersonContextTest {

    private static final String COMMITS = "/api/custom-context/personal/commits";
    private static final ObjectMapper JSON = new ObjectMapper();

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PersonContexts persons;
    @Autowired
    private PlatformTransactionManager transactions;

    private CustomContextApiCalls api;

    @BeforeEach
    void setUp() {
        CustomContextApiCalls.clean(jdbc);
        CustomContextApiCalls.person(jdbc, "ann", 1L);
        api = new CustomContextApiCalls(mvc);
    }

    private long nextQuviValue() {
        return jdbc.queryForObject("SELECT NEXT VALUE FOR seq_quvi_agent_context", Long.class);
    }

    @Test
    void anItemMadeOnTheQuringIsAUserOwnedRowAsQuviWritesIt() throws Exception {
        long quviBefore = nextQuviValue();
        String body = "나".repeat(1400) + " end";

        long id = Long.parseLong(api.personal("ann", "MEMORY", "Answers", null, body));

        long quviAfter = nextQuviValue();
        // quvi-data 는 increment 50 의 pooled 로 받는다 — 값 v 의 묶음은 v-49..v 다. quring 의 id 는 그 어느 묶음에도 들지 않는다.
        assertThat(id >= quviBefore - 49 && id <= quviBefore).as("in quvi's block of " + quviBefore).isFalse();
        assertThat(id >= quviAfter - 49 && id <= quviAfter).as("in quvi's block of " + quviAfter).isFalse();
        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM quvi_agent_custom_context WHERE id = ?", id);
        assertThat(row).containsEntry("VERSION_ID", null).containsEntry("OWNER_TYPE", "USER")
                .containsEntry("OWNER_KEY", "ann").containsEntry("KIND", "MEMORY").containsEntry("TITLE", "Answers")
                .containsEntry("DESCRIPTION", null).containsEntry("PRIORITY", 0).containsEntry("STATUS", "ACTIVE")
                .containsEntry("CREATED_BY", "ann").containsEntry("AGENT_TYPES", "ORCHESTRATOR")
                .containsEntry("NODES", "ORCHESTRATOR");
        assertThat(row.get("CREATED_AT")).isNotNull();
        assertThat(QuviRows.body(jdbc, id)).isEqualTo(body);
        List<String> pieces = jdbc.queryForList("SELECT content FROM quvi_text_store WHERE entity_type ="
                + " 'AGENT_CUSTOM_CONTEXT' AND entity_id = ? AND field_name = 'body' ORDER BY seq", String.class,
                String.valueOf(id));
        assertThat(pieces).hasSize(2).allSatisfy(p -> assertThat(p.getBytes(StandardCharsets.UTF_8)).hasSizeLessThanOrEqualTo(4000));
        assertThat(pieces.get(0).getBytes(StandardCharsets.UTF_8)).as("filled to quvi's piece size").hasSize(3999);
    }

    @Test
    void aCommitQuviTookIsTheSameStateToQuring_andIsListedAndRestorable() throws Exception {
        QuviRows.memory(jdbc, 9_400_001L, "ann", "keep", "ORCHESTRATOR", "ORCHESTRATOR", true, "v1");
        QuviRows.memory(jdbc, 9_400_051L, "ann", "query only", "NL2SQL", "SCHEMA_LINKING,SQL_AGENT,LABEL", true, "q");
        QuviRows.text(jdbc, "CUSTOM_CONTEXT_COMMIT", "ann", "log", "[{\"id\":1,\"at\":\"2026-12-16T10:00:00\","
                + "\"trigger\":\"MANUAL\",\"revertedTo\":null,\"titles\":[\"keep\",\"query only\"]}]");
        QuviRows.text(jdbc, "CUSTOM_CONTEXT_COMMIT", "ann", "snap:1", "[{\"title\":\"keep\",\"kind\":\"MEMORY\","
                + "\"description\":null,\"body\":\"v1\",\"status\":\"ACTIVE\",\"priority\":0,"
                + "\"agentTypes\":\"ORCHESTRATOR\",\"nodes\":\"ORCHESTRATOR\"},{\"title\":\"query only\",\"kind\":\"MEMORY\","
                + "\"description\":null,\"body\":\"q\",\"status\":\"ACTIVE\",\"priority\":0,\"agentTypes\":\"NL2SQL\","
                + "\"nodes\":\"SCHEMA_LINKING,SQL_AGENT,LABEL\"}]");

        assertThat(api.ok(api.post("ann", COMMITS, null)).has("commit")).as("nothing changed since quvi's commit")
                .isFalse();
        JsonNode listed = api.ok(api.get("ann", COMMITS)).path("commits");
        assertThat(listed).hasSize(1);
        assertThat(listed.get(0).path("trigger").asText()).isEqualTo("MANUAL");
        assertThat(listed.get(0).path("names")).extracting(JsonNode::asText).containsExactly("keep", "query only");

        api.ok(api.post("ann", "/api/custom-context/personal/9400001", Map.of("body", "v2")));
        jdbc.update("DELETE FROM quvi_text_store WHERE entity_id = '9400051'");
        jdbc.update("DELETE FROM quvi_agent_custom_context WHERE id = 9400051");
        JsonNode restored = api.ok(api.post("ann", COMMITS + "/1/restore", null));

        assertThat(restored.path("commit").path("trigger").asText()).isEqualTo("RESTORE");
        assertThat(QuviRows.body(jdbc, 9_400_001L)).isEqualTo("v1");
        Map<String, Object> revived = jdbc.queryForMap("SELECT id, agent_types, nodes, status FROM"
                + " quvi_agent_custom_context WHERE owner_key = 'ann' AND title = 'query only'");
        assertThat(revived).containsEntry("AGENT_TYPES", "NL2SQL").containsEntry("NODES", "SCHEMA_LINKING,SQL_AGENT,LABEL")
                .containsEntry("STATUS", "ACTIVE");
        assertThat(QuviRows.body(jdbc, ((Number) revived.get("ID")).longValue())).isEqualTo("q");
        // quvi-data 가 읽는 목록 — 되돌리기 직전과 되돌린 결과가 quvi-data 의 이름으로 이어 찍힌다.
        JsonNode log = JSON.readTree(QuviRows.read(jdbc, "CUSTOM_CONTEXT_COMMIT", "ann", "log"));
        List<String> triggers = new ArrayList<>();
        log.forEach(h -> triggers.add(h.path("id").asLong() + " " + h.path("trigger").asText() + " "
                + h.path("revertedTo").asText()));
        assertThat(triggers).containsExactly("1 MANUAL null", "2 BEFORE_REVERT null", "3 REVERT 1");
    }

    @Test
    void aCommitTheQuringTookIsWrittenInQuvisShape() throws Exception {
        api.personal("ann", "SKILL", "Totals", "when totals", "add a total row");
        QuviRows.memory(jdbc, 9_400_101L, "ann", "Answers", "NL2SQL", "SQL_AGENT,RESPONDENT", false, "a");

        api.ok(api.post("ann", COMMITS, null));

        JsonNode log = JSON.readTree(QuviRows.read(jdbc, "CUSTOM_CONTEXT_COMMIT", "ann", "log"));
        assertThat(log).hasSize(1);
        assertThat(fields(log.get(0))).containsExactly("id", "at", "trigger", "revertedTo", "titles");
        assertThat(log.get(0).path("at").asText()).matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}");
        assertThat(log.get(0).path("trigger").asText()).isEqualTo("MANUAL");
        assertThat(log.get(0).path("revertedTo").isNull()).isTrue();
        JsonNode snapshot = JSON.readTree(QuviRows.read(jdbc, "CUSTOM_CONTEXT_COMMIT", "ann", "snap:1"));
        assertThat(snapshot).hasSize(2);
        assertThat(fields(snapshot.get(0))).containsExactly("title", "kind", "description", "body", "status", "priority",
                "agentTypes", "nodes");
        // 이름순이고, 읽히는 node 는 quvi-data 의 저장 형태(선언 순서, 답 작성 node 는 ORCHESTRATOR)로 담긴다.
        assertThat(snapshot.get(0).path("title").asText()).isEqualTo("Answers");
        assertThat(snapshot.get(0).path("status").asText()).isEqualTo("DEACTIVE");
        assertThat(snapshot.get(0).path("nodes").asText()).isEqualTo("SQL_AGENT,ORCHESTRATOR");
        assertThat(snapshot.get(1).path("title").asText()).isEqualTo("Totals");
        assertThat(snapshot.get(1).path("kind").asText()).isEqualTo("SKILL");
        assertThat(snapshot.get(1).path("description").asText()).isEqualTo("when totals");
        assertThat(snapshot.get(1).path("agentTypes").asText()).isEqualTo("ORCHESTRATOR");
        assertThat(snapshot.get(1).path("priority").asInt()).isZero();
    }

    @Test
    void anEditOnTheQuringKeepsTheLoadingNodesQuviChangedAfterTheRowWasRead() {
        QuviRows.memory(jdbc, 9_400_201L, "ann", "Answers", "ORCHESTRATOR", "ORCHESTRATOR", true, "v1");

        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            persons.require("ann", 9_400_201L);
            // quvi-data 의 소유자 화면이 그 사이 실릴 자리를 바꾸고 커밋한다 — 다른 연결이다.
            CompletableFuture.runAsync(() -> jdbc.update("UPDATE quvi_agent_custom_context SET agent_types = ?,"
                    + " nodes = ? WHERE id = ?", "ORCHESTRATOR,NL2SQL", "ORCHESTRATOR,SQL_AGENT", 9_400_201L)).join();
            persons.edit("ann", 9_400_201L, "Answers 2", null, "v2", LocalDateTime.now(ZoneOffset.UTC));
        });

        Map<String, Object> row = jdbc.queryForMap("SELECT title, agent_types, nodes FROM quvi_agent_custom_context"
                + " WHERE id = ?", 9_400_201L);
        assertThat(row).containsEntry("TITLE", "Answers 2").containsEntry("AGENT_TYPES", "ORCHESTRATOR,NL2SQL")
                .containsEntry("NODES", "ORCHESTRATOR,SQL_AGENT");
    }

    private static List<String> fields(JsonNode node) {
        List<String> out = new ArrayList<>();
        node.fieldNames().forEachRemaining(out::add);
        return out;
    }
}
