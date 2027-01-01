package com.daquv.quviagent.stream;

import java.io.IOException;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;

/**
 * A {@link FeedSink} that takes nothing more once the sign-in that opened it has ended. It asks as it sends, so a feed is cut
 * within {@link #ASK_EVERY_MS} plus the longest silence between two of its events (a ping ends every silence).
 */
public final class StandingSink implements FeedSink {

    // An answer arrives in many small pieces; asking the database at each of them would cost more than the seconds it saves.
    static final long ASK_EVERY_MS = 10_000L;

    private final FeedSink sink;
    private final BooleanSupplier standing;
    private final LongSupplier nanos;
    private long askedAt;

    public StandingSink(FeedSink sink, BooleanSupplier standing) {
        this(sink, standing, System::nanoTime);
    }

    StandingSink(FeedSink sink, BooleanSupplier standing, LongSupplier nanos) {
        this.sink = sink;
        this.standing = standing;
        this.nanos = nanos;
        this.askedAt = nanos.getAsLong();
    }

    @Override
    public void send(String id, String event, String data) throws IOException {
        long now = nanos.getAsLong();
        if (now - askedAt >= TimeUnit.MILLISECONDS.toNanos(ASK_EVERY_MS)) {
            if (!stands()) {
                throw new IOException("the sign-in that opened this stream has ended");
            }
            askedAt = now;
        }
        sink.send(id, event, data);
    }

    // No answer ends the stream too: the reader opens it again, and that request is judged anew.
    private boolean stands() throws IOException {
        try {
            return standing.getAsBoolean();
        } catch (RuntimeException e) {
            throw new IOException(e);
        }
    }

    @Override
    public void complete() {
        sink.complete();
    }

    @Override
    public void fail(Throwable cause) {
        sink.fail(cause);
    }
}
