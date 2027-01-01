package com.daquv.quviagent.stream;

import java.io.IOException;

/**
 * Where one stream's events go — an SSE response or one subscription of a socket. A {@link #send} that throws means the
 * receiver is gone and the stream must end. A feed ends its sink exactly once, with {@link #complete} or {@link #fail}.
 */
public interface FeedSink {

    /**
     * @param id the event's resume number, null when it has none
     * @param event the event's name, null for a plain data event (a {@code ping} is named)
     * @param data the event as JSON text
     */
    void send(String id, String event, String data) throws IOException;

    void complete();

    void fail(Throwable cause);
}
