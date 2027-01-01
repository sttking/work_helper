package com.daquv.quvi.util;

import ch.qos.logback.classic.PatternLayout;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.UnsynchronizedAppenderBase;
import com.daquv.quvi.service.log.LogRingBuffer;

/**
 * logback 이벤트를 {@link LogRingBuffer} 의 {@code sourceName} ring 에 적재하는 appender.
 * quvi 자기 로그를 in-process 로 보관해 getLog 가 읽게 한다 (파일/네트워크 불필요).
 *
 * <p>logback-spring.xml 에서 {@code <sourceName>} 와 (선택) {@code <pattern>} 을 주입한다. 예외는 이 appender 가
 * 원인부터, 예외마다 {@link #FRAMES_PER_THROWABLE} frame 까지 적는다 — ⛔ {@code <pattern>} 에 예외 변환자
 * ({@code %ex}·{@code %xEx}·{@code %rEx})를 넣으면 예외가 두 번 적힌다.
 */
public class RingBufferLogAppender extends UnsynchronizedAppenderBase<ILoggingEvent> {

    static final int FRAMES_PER_THROWABLE = 10;

    // logback 기본은 바깥 예외부터 적어 원인(Caused by)이 맨 뒤에 온다. ring 항목은 뒤가 잘리므로 원인을 앞에 둔다.
    // 전체 스택은 stdout(CONSOLE)에 그대로 남는다.
    private static final String EXCEPTION = "%rEx{" + FRAMES_PER_THROWABLE + "}";

    private String sourceName;
    private String pattern = "%d{yyyy-MM-dd HH:mm:ss.SSS} %-5level [%thread] %logger{36} - %msg%n";
    private PatternLayout layout;

    public void setSourceName(String sourceName) {
        this.sourceName = sourceName;
    }

    public void setPattern(String pattern) {
        this.pattern = pattern;
    }

    @Override
    public void start() {
        if (sourceName == null || sourceName.isBlank()) {
            addError("RingBufferLogAppender requires <sourceName>");
            return;
        }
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
            LogRingBuffer.shared().append(sourceName, line);
        }
    }

    String render(ILoggingEvent event) {
        String line = layout.doLayout(event);
        return line == null ? null : stripTrailingNewline(line);
    }

    private String stripTrailingNewline(String s) {
        int end = s.length();
        while (end > 0 && (s.charAt(end - 1) == '\n' || s.charAt(end - 1) == '\r')) {
            end--;
        }
        return s.substring(0, end);
    }
}
