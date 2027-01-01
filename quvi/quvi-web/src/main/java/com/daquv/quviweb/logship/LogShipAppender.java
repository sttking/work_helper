package com.daquv.quviweb.logship;

import ch.qos.logback.classic.PatternLayout;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.UnsynchronizedAppenderBase;

/**
 * Puts logback events into {@link LogShipQueue}; {@link LogPusher} drains them in batches to quring-agent. This appender writes an
 * exception root cause first, {@link #FRAMES_PER_THROWABLE} frames per exception, and cuts an entry at {@link #MAX_ENTRY_CHARS} —
 * ⛔ an exception converter ({@code %ex}, {@code %xEx}, {@code %rEx}) in {@code <pattern>} would write the exception twice.
 * With either of {@code <url>}, {@code <key>} empty, push is off (the same test {@link LogPusher} uses) and no
 * line is built or queued.
 */
public class LogShipAppender extends UnsynchronizedAppenderBase<ILoggingEvent> {

    static final int FRAMES_PER_THROWABLE = 10;

    // quring-agent cuts again at the same size when it stores the entry; cutting here bounds the queue and the push body.
    static final int MAX_ENTRY_CHARS = 4000;

    private static final String TRUNCATED_MARK = "...[truncated]";

    // logback writes the outermost exception first, so the cause comes last; an entry is cut from its end, so the cause goes
    // first. The full stack stays on stdout (CONSOLE).
    private static final String EXCEPTION = "%rEx{" + FRAMES_PER_THROWABLE + "}";

    private String pattern = "%d{yyyy-MM-dd HH:mm:ss.SSS} %-5level [%thread] %logger{36} - %msg%n";
    private PatternLayout layout;
    private String url = "";
    private String key = "";

    public void setPattern(String pattern) {
        this.pattern = pattern;
    }

    public void setUrl(String url) {
        this.url = url;
    }

    public void setKey(String key) {
        this.key = key;
    }

    @Override
    public void start() {
        layout = new PatternLayout();
        layout.setContext(getContext());
        layout.setPattern(pattern + EXCEPTION);
        layout.start();
        super.start();
    }

    @Override
    public void stop() {
        if (layout != null) {
            layout.stop();
        }
        super.stop();
    }

    @Override
    protected void append(ILoggingEvent event) {
        // Off means nobody drains the queue — every thread's every line would run the layout only to pile up.
        if (!isStarted() || !LogShipSettings.on(url, key)) {
            return;
        }
        String line = render(event);
        if (line != null) {
            LogShipQueue.offer(line);
        }
    }

    String render(ILoggingEvent event) {
        String line = layout.doLayout(event);
        return line == null ? null : capped(stripTrailingNewline(line));
    }

    static String capped(String line) {
        if (line.length() <= MAX_ENTRY_CHARS) {
            return line;
        }
        return line.substring(0, MAX_ENTRY_CHARS - TRUNCATED_MARK.length()) + TRUNCATED_MARK;
    }

    private String stripTrailingNewline(String s) {
        int end = s.length();
        while (end > 0 && (s.charAt(end - 1) == '\n' || s.charAt(end - 1) == '\r')) {
            end--;
        }
        return s.substring(0, end);
    }
}
