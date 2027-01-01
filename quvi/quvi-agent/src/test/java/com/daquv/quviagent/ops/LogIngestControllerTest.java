package com.daquv.quviagent.ops;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import com.daquv.quviagent.coordination.AgentInstance;
import com.daquv.quviagent.ops.log.LogRing;
import com.daquv.quviagent.ops.log.LogSources;

/**
 * boundary — what quring-agent takes from quring-web's log push: nothing where no shared key was set, nothing under a key that does
 * not match, and under the key only a bounded list of lines into the web source. The door asks for neither a person's token nor
 * quvi-data's call key.
 *
 * Rule: OBS-I13
 */
class LogIngestControllerTest {

    private LogRing ring;

    @BeforeEach
    void setUp() {
        ring = new LogRing();
    }

    private LogIngestController door(String key) {
        return new LogIngestController(new QuringLogs(ring, new AgentInstance("a", "b"), 100, 1_000_000, key));
    }

    @Test
    void withNoSharedKeySetTheDoorIsClosed() {
        var answer = door("").ingest("Bearer anything", new LogIngestController.Batch(List.of("x")));

        assertThat(answer.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(ring.snapshot(LogSources.WEB)).isEmpty();
    }

    @Test
    void aWrongOrMissingKeyIsRefusedAndNothingIsTaken() {
        LogIngestController door = door("the-key");

        assertThat(door.ingest("Bearer other", new LogIngestController.Batch(List.of("x"))).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(door.ingest(null, new LogIngestController.Batch(List.of("x"))).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(door.ingest("the-key", new LogIngestController.Batch(List.of("x"))).getStatusCode())
                .as("the key is a Bearer").isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(ring.snapshot(LogSources.WEB)).isEmpty();
    }

    @Test
    void underTheKeyTheLinesGoIntoTheWebSourceInOrder() {
        var answer = door("the-key").ingest("Bearer the-key", new LogIngestController.Batch(List.of("one", "two")));

        assertThat(answer.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(ring.snapshot(LogSources.WEB)).containsExactly("one", "two");
    }

    @Test
    void aBatchOverTheLimitIsRefusedWhole() {
        List<String> many = new ArrayList<>();
        for (int i = 0; i <= LogIngestController.MAX_LINES; i++) {
            many.add("l" + i);
        }

        var answer = door("the-key").ingest("Bearer the-key", new LogIngestController.Batch(many));

        assertThat(answer.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(ring.snapshot(LogSources.WEB)).isEmpty();
    }
}
