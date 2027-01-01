package com.daquv.quviagent.stream;

import java.io.IOException;

import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** A {@link FeedSink} that writes an SSE response. */
public final class SseSink implements FeedSink {

    private final SseEmitter emitter;

    public SseSink(SseEmitter emitter) {
        this.emitter = emitter;
    }

    @Override
    public void send(String id, String event, String data) throws IOException {
        SseEmitter.SseEventBuilder frame = SseEmitter.event();
        if (id != null) {
            frame.id(id);
        }
        if (event != null) {
            frame.name(event);
        }
        try {
            emitter.send(frame.data(data));
        } catch (IllegalStateException e) {
            // The response already completed — the browser went away.
            throw new IOException(e);
        }
    }

    @Override
    public void complete() {
        emitter.complete();
    }

    @Override
    public void fail(Throwable cause) {
        emitter.completeWithError(cause);
    }
}
