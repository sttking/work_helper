package com.daquv.quviagent.stream;

/**
 * One stream a person may open, whatever carries it. {@link #run} blocks until the stream ends or its thread is interrupted,
 * and ends the sink before it returns.
 */
@FunctionalInterface
public interface Feed {

    void run(FeedSink sink);
}
