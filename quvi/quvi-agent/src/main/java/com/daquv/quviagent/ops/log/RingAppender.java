package com.daquv.quviagent.ops.log;

import ch.qos.logback.classic.PatternLayout;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.UnsynchronizedAppenderBase;

/**
 * logback 이벤트를 한 항목으로 {@link LogRing} 의 {@code <source>} 에 넣는 appender. 예외는 이 appender 가 원인부터, 예외마다
 * {@link #FRAMES_PER_THROWABLE} frame 까지 적고 항목을 {@link LogRing#MAX_ENTRY_CHARS} 로 자른다 — ⛔ {@code <pattern>} 에 예외
 * 변환자({@code %ex}·{@code %xEx}·{@code %rEx})를 넣으면 예외가 두 번 적힌다.
 */
public class RingAppender extends UnsynchronizedAppenderBase<ILoggingEvent> {

    static final int FRAMES_PER_THROWABLE = 10;

    // logback 기본은 바깥 예외부터 적어 원인(Caused by)이 맨 뒤에 온다. 항목은 뒤가 잘리므로 원인을 앞에 둔다.
    // 전체 스택은 stdout(CONSOLE)에 그대로 남는다.
    private static final String EXCEPTION = "%rEx{" + FRAMES_PER_THROWABLE + "}";

    private String pattern = "%d{yyyy-MM-dd HH:mm:ss.SSS} %-5level [%thread] %logger{36} - %msg%n";
    private String source = LogSources.AGENT;
    private PatternLayout layout;

    public void setPattern(String pattern) {
        this.pattern = pattern;
    }

    public void setSource(String source) {
        this.source = source;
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
        if (!isStarted()) {
            return;
        }
        String line = render(event);
        if (line != null) {
            LogRing.shared().append(source, line);
        }
    }

    String render(ILoggingEvent event) {
        String line = layout.doLayout(event);
        return line == null ? null : LogRing.capped(stripTrailingNewline(line));
    }

    private static String stripTrailingNewline(String s) {
        int end = s.length();
        while (end > 0 && (s.charAt(end - 1) == '\n' || s.charAt(end - 1) == '\r')) {
            end--;
        }
        return s.substring(0, end);
    }
}
