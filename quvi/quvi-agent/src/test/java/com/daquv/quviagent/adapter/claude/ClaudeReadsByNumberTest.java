package com.daquv.quviagent.adapter.claude;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Flow;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.daquv.quviagent.adapter.EventPosition;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * boundary — how the adapter reads a sidecar that numbers its events: which number an event may be written down under, and when the
 * sidecar is told that it was.
 *
 * Rule: AGH-C10b, AGH-C10d
 */
class ClaudeReadsByNumberTest {

    private final ScenarioRunner run = new ScenarioRunner();
    private final List<String> read = new CopyOnWriteArrayList<>();

    @BeforeEach
    void aNumberedSession() throws Exception {
        open("life-1");
    }

    private void open(String life) throws Exception {
        List<JsonNode> steps = new ArrayList<>(WireScenarios.read("takeover").subList(0, 2));
        ObjectNode opened = steps.get(1).deepCopy();
        if (life == null) {
            ((ObjectNode) opened.get("out")).remove("life");
        }
        steps.set(1, opened);
        run.run(steps);
        read.clear();
        ClaudeSession session = run.session;
        session.events().subscribe(new Flow.Subscriber<>() {
            @Override
            public void onSubscribe(Flow.Subscription subscription) {
                subscription.request(Long.MAX_VALUE);
            }

            @Override
            public void onNext(OrchestratorEvent event) {
                read.add(event.getClass().getSimpleName() + " " + session.position().map(p -> p.turn() + "/" + p.seq()).orElse("-"));
            }

            @Override
            public void onError(Throwable throwable) {
            }

            @Override
            public void onComplete() {
            }
        });
    }

    private void told(String... lines) throws Exception {
        for (String line : lines) {
            run.process.feed(line.replace('\'', '"'));
            run.fed++;
        }
        run.settle();
    }

    private void recorded(String life, long seq) {
        run.session.recorded(new EventPosition(life, "t1", seq));
    }

    private List<Long> acked() throws Exception {
        List<Long> seqs = new ArrayList<>();
        while (!run.process.nothingWritten()) {
            JsonNode line = JsonMappers.DEFAULT.readTree(run.process.awaitWritten());
            assertThat(line.path("op").asText()).isEqualTo("ack");
            seqs.add(line.path("seq").asLong());
        }
        return seqs;
    }

    @Test
    void aLineThatGivesTwoEventsIsWrittenDownOnlyWithTheSecond() throws Exception {
        told("{'type':'turn.started','turnId':'t1','seq':1}",
                "{'type':'turn.completed','turnId':'t1','status':'failed','error':'over the limit','apiErrorStatus':429,'seq':2}");
        assertThat(read).containsExactly("WorkflowStarted t1/1", "Limit -", "WorkflowCompleted t1/2");
    }

    @Test
    void anEndTheAdapterMakesUpItselfHasNoNumber() throws Exception {
        told("{'type':'turn.started','turnId':'t1','seq':1}");
        run.process.endOfStream();
        long deadline = System.nanoTime() + 5_000_000_000L;
        while (read.size() < 2 && System.nanoTime() < deadline) {
            Thread.sleep(5);
        }
        assertThat(read).containsExactly("WorkflowStarted t1/1", "WorkflowCompleted -");
    }

    @Test
    void theSidecarIsToldNowAndThenWhileATurnRuns_andAtOnceWhenItEnded() throws Exception {
        told("{'type':'turn.started','turnId':'t1','seq':1}");
        for (int seq = 1; seq < ClaudeSession.ACK_EVERY; seq++) {
            recorded("life-1", seq);
        }
        assertThat(acked()).isEmpty();
        recorded("life-1", ClaudeSession.ACK_EVERY);
        recorded("life-1", ClaudeSession.ACK_EVERY + 1);
        assertThat(acked()).containsExactly((long) ClaudeSession.ACK_EVERY);
        told("{'type':'turn.completed','turnId':'t1','status':'completed','seq':70}");
        recorded("life-1", 70);
        recorded("life-1", 70);
        assertThat(acked()).containsExactly(70L);
    }

    @Test
    void aNumberOfAnotherLifeIsNeverConfirmed() throws Exception {
        recorded("life-0", 500);
        assertThat(acked()).isEmpty();
    }

    @Test
    void whatTheSidecarNoLongerHasIsNotAnEventOfTheTurn() throws Exception {
        told("{'type':'gap','from':1,'to':4}");
        assertThat(read).isEmpty();
    }

    @Test
    void aSidecarThatDoesNotNumberIsReadAsBefore() throws Exception {
        run.closeSession();
        open(null);
        told("{'type':'turn.started','turnId':'t1'}", "{'type':'turn.completed','turnId':'t1','status':'completed'}");
        recorded("life-1", 2);
        assertThat(read).containsExactly("WorkflowStarted -", "WorkflowCompleted -");
        assertThat(acked()).isEmpty();
    }
}
