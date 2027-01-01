package com.daquv.quviagent.stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;

/**
 * invariant — a stream open when its login session ends delivers nothing once it has asked again, and it asks within
 * seconds of its events, not at each of them; a question that cannot be answered ends the stream too.
 *
 * Rule: PID-I9
 */
class StandingSinkTest {

    private final List<String> delivered = new ArrayList<>();
    private final AtomicLong nanos = new AtomicLong();

    @Test
    void anEndedSignInCutsTheOpenStreamAtTheNextAsking() throws Exception {
        AtomicBoolean signedIn = new AtomicBoolean(true);
        AtomicLong asked = new AtomicLong();
        StandingSink sink = new StandingSink(new Kept(), () -> {
            asked.incrementAndGet();
            return signedIn.get();
        }, nanos::get);

        pass(StandingSink.ASK_EVERY_MS);
        sink.send("1", null, "a");
        sink.send("2", null, "b");
        assertThat(asked).as("not at every event").hasValue(1);

        signedIn.set(false);
        pass(StandingSink.ASK_EVERY_MS);
        assertThatThrownBy(() -> sink.send("3", null, "c")).isInstanceOf(IOException.class);
        assertThatThrownBy(() -> sink.send("4", null, "d")).isInstanceOf(IOException.class);
        assertThat(delivered).containsExactly("a", "b");
    }

    @Test
    void aQuestionThatCannotBeAnsweredEndsTheStream() {
        StandingSink sink = new StandingSink(new Kept(), () -> {
            throw new IllegalArgumentException("no database");
        }, nanos::get);
        pass(StandingSink.ASK_EVERY_MS);

        assertThatThrownBy(() -> sink.send("1", null, "a")).isInstanceOf(IOException.class);
        assertThat(delivered).isEmpty();
    }

    private void pass(long ms) {
        nanos.addAndGet(TimeUnit.MILLISECONDS.toNanos(ms));
    }

    private final class Kept implements FeedSink {
        @Override
        public void send(String id, String event, String data) {
            delivered.add(data);
        }

        @Override
        public void complete() {
        }

        @Override
        public void fail(Throwable cause) {
        }
    }
}
