package com.daquv.quviagent.session;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.adapter.Answer;
import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.relay.TestCards;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * invariant — the voice is started by one card and by nothing without it: no card comes for what is on already or cannot be done, no page
 * is told to open a microphone unless the person approved, it is told which card they pressed, and the agent hears how it ended.
 *
 * Rule: QAP-C34
 */
class StartVoiceToolTest {

    private static final String OFF = "{\"voice\":\"off\",\"recording\":false}";
    private static final String RECORDS = "{\"voice\":\"on\",\"recording\":true}";

    private final TestCards desk = new TestCards("ada", Duration.ofMillis(400));
    private final List<Entry.Confirmation> cards = new CopyOnWriteArrayList<>();
    private final List<Map<String, Object>> steps = new CopyOnWriteArrayList<>();

    @Test
    void oneCard_thenThePageOnWhichItWasPressedIsTold_andTheAnswerSaysWhatRuns() throws Exception {
        JsonNode told = call(Map.of("meeting", true, "about", "Stock count,  minutes to issue 12"), true,
                step -> step.containsKey("card") ? RECORDS : OFF);

        assertThat(cards).hasSize(1);
        assertThat(String.join("\n", cards.get(0).summary())).contains("마이크").contains("이 대화에").contains("회의록: Stock count, minutes to issue 12");
        assertThat(steps).hasSize(2);
        assertThat(steps.get(1)).containsEntry("card", cards.get(0).id()).containsEntry("meeting", true)
                .containsEntry("about", "Stock count, minutes to issue 12");
        assertThat(told.at("/data/recording").asBoolean()).isTrue();
        assertThat(told.at("/data/voice").asText()).isEqualTo("on");
        assertThat(told.at("/data/already").isMissingNode()).isTrue();
        assertThat(told.at("/data/message").asText()).contains("have pressed the card").contains("is being written down now");
    }

    @Test
    void theVoiceAloneSaysNothingOfAMeeting() throws Exception {
        call(Map.of("about", "left over"), true, step -> step.containsKey("card") ? "{\"voice\":\"on\",\"recording\":false}" : OFF);
        assertThat(String.join("\n", cards.get(0).summary())).contains("마이크").doesNotContain("회의").doesNotContain("left over");
    }

    @Test
    void whatIsOnAlready_orCannotBeDone_putsUpNoCard() throws Exception {
        assertThat(call(Map.of("meeting", true), true, step -> "{\"voice\":\"off\",\"recording\":true,\"already\":true}")
                .at("/data/message").asText()).contains("on already").doesNotContain("pressed");
        assertThat(call(Map.of("meeting", true), true, step -> "{\"voice\":\"off\",\"recording\":false,\"reason\":\"denied\"}")
                .at("/error/message").asText()).contains("does not give this page the microphone");
        assertThat(call(Map.of(), true, step -> "{\"did\":{\"ok\":false}}").at("/error/message").asText()).contains("before an update");
        assertThat(call(Map.of(), true, step -> null).at("/error/code").asText()).isEqualTo("SCREEN_DID_NOT_ANSWER");
        assertThat(cards).isEmpty();
        assertThat(steps).noneMatch(step -> step.containsKey("card"));
    }

    @Test
    void withoutAnApprovalNoPageIsToldToOpenAnything() throws Exception {
        assertThat(call(Map.of("meeting", true), false, step -> OFF).at("/error/code").asText()).isEqualTo("CONFIRMATION_REJECTED");
        assertThat(call(Map.of("meeting", true), null, step -> OFF).at("/error/code").asText()).isEqualTo("CONFIRMATION_EXPIRED");
        assertThat(cards).hasSize(4);
        assertThat(steps).noneMatch(step -> step.containsKey("card"));
    }

    @Test
    void afterTheApproval_whatDidNotStartIsNotToldAsStarted() throws Exception {
        JsonNode refused = call(Map.of("meeting", true), true,
                step -> step.containsKey("card") ? "{\"voice\":\"off\",\"recording\":false,\"reason\":\"Say it records\"}" : OFF);
        assertThat(refused.at("/error/code").asText()).isEqualTo("VOICE_NOT_STARTED");
        assertThat(refused.toString()).doesNotContain("Say it records");

        // Approved some other way than by a press on a page: there is none to answer.
        JsonNode silent = call(Map.of("meeting", true), true, step -> step.containsKey("card") ? null : OFF);
        assertThat(silent.at("/error/code").asText()).isEqualTo("SCREEN_DID_NOT_ANSWER");
        assertThat(silent.at("/error/message").asText()).contains("not known");
    }

    /** @param page what the person's page answers to a step; null when none does */
    private JsonNode call(Map<String, Object> arguments, Boolean approve, Function<Map<String, Object>, String> page) throws Exception {
        WorkflowControl[] control = new WorkflowControl[1];
        control[0] = new WorkflowControl("wf-1", event -> {
            Entry node = event instanceof OrchestratorEvent.EntryStarted s ? s.entry()
                    : event instanceof OrchestratorEvent.EntryCompleted c ? c.entry() : null;
            if (event instanceof OrchestratorEvent.EntryStarted && node instanceof Entry.CanvasLook look) {
                steps.add(look.actions().get(0));
                String shape = page.apply(look.actions().get(0));
                if (shape != null) {
                    control[0].answer(look.id(), Answer.ofText("{\"ok\":true,\"shape\":" + shape + "}"));
                }
            } else if (node instanceof Entry.Confirmation card && !"done".equals(card.state())) {
                if ("waiting".equals(card.state())) {
                    cards.add(card);
                    if (approve != null) {
                        new Thread(() -> desk.decide(card.id(), approve, "ada")).start();
                    }
                } else if (!"approved".equals(card.state())) {
                    cards.add(card);
                }
            }
        });
        return JsonMappers.DEFAULT.readTree(new StartVoiceTool(desk.gate, SubSessionMessages.in("ko"), 100, 100)
                .execute(control[0], "call-1", StartVoiceTool.NAME, arguments));
    }
}
