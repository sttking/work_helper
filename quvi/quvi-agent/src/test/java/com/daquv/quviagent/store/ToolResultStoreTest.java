package com.daquv.quviagent.store;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import com.daquv.quviagent.relay.AuditLog;
import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.toolscreen.ToolResultStore;
import com.daquv.quviagent.toolscreen.ToolResultStore.Call;
import com.daquv.quviagent.toolscreen.ToolResultStore.Kept;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * invariant — a kept tool result comes back to the letter whatever its length, script and empty values, belongs to exactly one call
 * and one person even where the database compares names without case, and leaves neither row nor text behind once its preview card
 * ends, its person deletes the conversation or its turn passes retention.
 *
 * Rule: TSC-I2, TSC-I3
 */
@SpringBootTest
class ToolResultStoreTest {

    private static final String OLD = "trs-old";
    private static final String NOW = "trs-now";

    @PersistenceContext
    private EntityManager em;
    @Autowired
    private ToolResultStore results;
    @Autowired
    private QuringSessionRepository sessions;
    @Autowired
    private QuringWorkflowRepository workflows;
    @Autowired
    private QuringSessionMemberRepository members;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private AuditLog audit;
    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void conversations() {
        clean();
        conversation(OLD, 400);
        conversation(NOW, 0);
    }

    // 같은 context 를 쓰는 다른 시험에 줄을 남기지 않는다.
    @AfterEach
    void clean() {
        jdbc.update("DELETE FROM quring_tool_result");
        jdbc.update("DELETE FROM quring_text_store WHERE entity_type = 'tool_result'");
        for (String table : List.of("quring_workflow", "quring_session_member", "quring_session")) {
            jdbc.update("DELETE FROM " + table + " WHERE session_id IN (?, ?)", OLD, NOW);
        }
    }

    private void conversation(String id, int daysAgo) {
        LocalDateTime then = LocalDateTime.now(ZoneOffset.UTC).minusDays(daysAgo).withNano(0);
        sessions.save(QuringSession.builder().sessionId(id).userId("ada").sessionStatus("active").orchestratorAdapter("a")
                .orchestratorSessionId("o-" + id).now(then).build());
        workflows.save(QuringWorkflow.builder().workflowId(id + "-w").sessionId(id).workflowSeq(1).workflowType("AGENT")
                .workflowStatus("completed").workflowStart(then).userId("ada").build());
        jdbc.update("UPDATE quring_workflow SET workflow_end = ? WHERE workflow_id = ?", then, id + "-w");
        for (String person : List.of("ada", "bob")) {
            members.save(QuringSessionMember.builder().sessionId(id).memberId(person).kind("person").joinedAt(then).build());
        }
    }

    private static Call call(String session, String id, String person) {
        return new Call(session, session + "-w", id, person, "erp", "ListOrders");
    }

    private static JsonNode json(Object value) {
        return JsonMappers.DEFAULT.valueToTree(value);
    }

    private static JsonNode text(String text) {
        return json(List.of(Map.of("type", "text", "text", text)));
    }

    private Kept found(String session, String id, String person) {
        return results.find(session, session + "-w", id, person).orElse(null);
    }

    private int rows() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM quring_tool_result", Integer.class);
    }

    private int texts() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM quring_text_store WHERE entity_type = 'tool_result'", Integer.class);
    }

    @Test
    void aLongKoreanResultComesBackToTheLetter() {
        String korean = "납기 지연 품목 — '베어링' 😀 \\ \"100%\"  \n".repeat(400);
        // 조각의 경계가 글자 한가운데와 빈칸에 걸리게 한 바이트씩 민다.
        for (int shift = 0; shift < 4; shift++) {
            String value = "x".repeat(shift) + korean + " ".repeat(9000) + "끝 ";
            assertThat(results.keep(call(NOW, "long-" + shift, "ada"), Map.of("지역", korean), text(value),
                    json(Map.of("메모", value)))).isTrue();

            Kept kept = found(NOW, "long-" + shift, "ada");
            assertThat(kept.content().get(0).path("text").asText()).isEqualTo(value);
            assertThat(kept.structuredContent().path("메모").asText()).isEqualTo(value);
            assertThat(kept.input().path("지역").asText()).isEqualTo(korean);
        }
        String nearLimit = "가".repeat((ToolResultStore.MAX_BYTES - 1000) / "가".getBytes(StandardCharsets.UTF_8).length);
        assertThat(results.keep(call(NOW, "big", "ada"), Map.of(), text(nearLimit), null)).isTrue();
        assertThat(found(NOW, "big", "ada").content().get(0).path("text").asText()).isEqualTo(nearLimit);
    }

    @Test
    void emptyValuesStayEmptyAndAMissingOneStaysMissing() {
        Map<String, Object> given = new LinkedHashMap<>();
        given.put("blank", "");
        given.put("space", " ");
        given.put("none", null);
        given.put("list", List.of());
        given.put("items", Arrays.asList("", null));

        results.keep(call(NOW, "empty", "ada"), given, text(""), json(given));
        results.keep(call(NOW, "nothing", "ada"), null, null, null);

        Kept kept = found(NOW, "empty", "ada");
        assertThat(kept.input()).isEqualTo(json(given));
        assertThat(kept.structuredContent()).isEqualTo(json(given));
        assertThat(kept.content()).isEqualTo(text(""));
        Kept nothing = found(NOW, "nothing", "ada");
        assertThat(nothing.input()).isEqualTo(json(Map.of()));
        assertThat(nothing.content()).isEqualTo(json(List.of()));
        assertThat(nothing.structuredContent()).isNull();
        assertThat(nothing.html()).isNull();
    }

    @Test
    void aPreviewKeepsItsLongPageAndIsGoneWithBothItsTextsWhenDropped() {
        String page = "<p>" + "마감 순 ".repeat(3000) + "</p>";
        results.keep(call(NOW, "call", "ada"), Map.of(), text("kept"), null);
        results.keepPreview(call(NOW, "preview", "ada"), json(Map.of()), text("sample"), null, page);

        assertThat(found(NOW, "preview", "ada").html()).isEqualTo(page);
        assertThat(found(NOW, "preview", "bob")).isNull();
        results.drop(NOW + "-w", "preview");

        assertThat(found(NOW, "preview", "ada")).isNull();
        assertThat(found(NOW, "call", "ada").content()).isEqualTo(text("kept"));
        assertThat(rows()).isEqualTo(1);
        assertThat(texts()).as("only the other call's text is left").isEqualTo(1);
    }

    @Test
    void namesThatDifferOnlyInCaseAreDifferentCallsAndPeople() {
        members.save(QuringSessionMember.builder().sessionId(NOW).memberId("carol").kind("person")
                .joinedAt(LocalDateTime.now(ZoneOffset.UTC).withNano(0)).build());
        results.keep(call(NOW, "call_aB", "ada"), Map.of(), text("first"), null);
        results.keep(call(NOW, "call_Ab", "ada"), Map.of(), text("second"), null);
        results.keep(call(NOW, "carols", "carol"), Map.of(), text("third"), null);

        assertThat(found(NOW, "call_aB", "ada").content()).isEqualTo(text("first"));
        assertThat(found(NOW, "call_Ab", "ada").content()).isEqualTo(text("second"));
        assertThat(found(NOW, "CALL_AB", "ada")).isNull();
        assertThat(found(NOW, "carols", "Carol")).isNull();

        results.drop(NOW + "-w", "call_aB");
        results.forget(NOW, "Carol");

        assertThat(found(NOW, "call_Ab", "ada")).isNotNull();
        assertThat(found(NOW, "carols", "carol")).isNotNull();
    }

    @Test
    void deletingAConversationTakesThatPersonsResultsThereAndNothingElse() {
        for (String session : List.of(OLD, NOW)) {
            for (String person : List.of("ada", "bob")) {
                results.keep(call(session, "c-" + person, person), Map.of(), text("가나다".repeat(2000)), null);
            }
        }
        int each = texts() / 4;

        results.forget(NOW, "ada");

        assertThat(found(NOW, "c-ada", "ada")).isNull();
        assertThat(found(NOW, "c-bob", "bob")).isNotNull();
        assertThat(found(OLD, "c-ada", "ada")).isNotNull();
        assertThat(rows()).isEqualTo(3);
        assertThat(each).as("the text takes several pieces").isGreaterThan(1);
        assertThat(texts()).isEqualTo(3 * each);
    }

    @Test
    void aTurnPastRetentionTakesItsResultsWithEveryPieceOfTheirText() {
        results.keep(call(OLD, "c", "ada"), Map.of(), text("가나다".repeat(2000)), null);
        int each = texts();
        results.keepPreview(call(OLD, "preview-left", "ada"), json(Map.of()), text("sample"), null, "<p>남은 카드</p>");
        results.keep(call(NOW, "c", "ada"), Map.of(), text("가나다".repeat(2000)), null);

        new ConversationRetention(em, audit, transactionManager, Clock.systemUTC(), () -> 30, Duration.ZERO, Duration.ZERO)
                .sweep();

        assertThat(found(OLD, "c", "ada")).isNull();
        assertThat(found(OLD, "preview-left", "ada")).isNull();
        assertThat(found(NOW, "c", "ada")).isNotNull();
        assertThat(rows()).isEqualTo(1);
        assertThat(texts()).isEqualTo(each);
    }
}
