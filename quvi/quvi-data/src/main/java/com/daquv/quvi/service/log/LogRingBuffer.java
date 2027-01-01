package com.daquv.quvi.service.log;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * source 별 최근 로그 이벤트를 in-memory 로 보관하는 bounded ring buffer. 한 항목이 로그 이벤트 하나다 — 예외가 딸린
 * 이벤트는 원인 예외부터 적힌 여러 줄이 한 항목이다.
 *
 * <p>운영 경로는 {@link #shared()} 하나를 쓴다: logback appender(Spring 미관리)와 Spring 서비스가 같은 저장소를
 * 공유해야 한다. 멀티호스트 전제에서 공유 파일시스템을 쓸 수 없어, 각 프로세스가 자기 로그를 여기에 쌓고 quvi-data 가
 * getLog 로 읽거나(자기 로그) push 받는다.
 *
 * <p>재시작 시 소실 + 최근 {@code capacity} 항목·{@code maxChars} 글자 안쪽만 보관 — 의도된 트레이드오프.
 * 로그 영속화(quvi_log 테이블·searchWorkflowLog 도구)는 제거돼 대체 이력이 없다.
 */
public final class LogRingBuffer {

    /** 한 항목의 글자 수 상한 — ERROR 보기가 싣는 원문 상한(4000)과 같다. */
    public static final int MAX_ENTRY_CHARS = 4000;

    private static final String TRUNCATED_MARK = "...[truncated]";

    private static final LogRingBuffer SHARED = new LogRingBuffer();

    private final Map<String, Ring> rings = new ConcurrentHashMap<>();
    private volatile int capacity = 5000;
    private volatile long maxChars = 2_000_000;

    /** 운영 경로는 {@link #shared()} 만 쓴다 — 따로 만든 instance 에는 appender 가 쌓은 로그가 없다(테스트용). */
    public LogRingBuffer() {}

    public static LogRingBuffer shared() {
        return SHARED;
    }

    public void setCapacity(int newCapacity) {
        if (newCapacity > 0) {
            capacity = newCapacity;
        }
    }

    public void setMaxChars(long newMaxChars) {
        if (newMaxChars > 0) {
            maxChars = newMaxChars;
        }
    }

    /** source ring 에 한 항목 추가. 항목 수나 글자 수가 넘치면 가장 오래된 항목부터 제거. */
    public void append(String source, String line) {
        if (source == null || line == null) {
            return;
        }
        rings.computeIfAbsent(source, k -> new Ring()).add(capped(line), capacity, maxChars);
    }

    public int size(String source) {
        Ring ring = rings.get(source);
        return ring == null ? 0 : ring.size();
    }

    /** 현재 보관된 항목을 oldest→newest 순으로 복사 반환. */
    public List<String> snapshot(String source) {
        Ring ring = rings.get(source);
        return ring == null ? List.of() : ring.snapshot();
    }

    // 뒤를 자른다 — appender 가 원인 예외를 맨 앞에 적으므로 잘려 나가는 것은 바깥 wrapper 쪽이다.
    static String capped(String line) {
        if (line.length() <= MAX_ENTRY_CHARS) {
            return line;
        }
        return line.substring(0, MAX_ENTRY_CHARS - TRUNCATED_MARK.length()) + TRUNCATED_MARK;
    }

    /** 항목 수와 글자 수 둘 다로 묶이는 한 source 의 ring. 상한은 매 add 가 받는다. */
    static final class Ring {

        private final Deque<String> entries = new ArrayDeque<>();
        private long chars;

        synchronized void add(String entry, int maxEntries, long maxTotalChars) {
            entries.addLast(entry);
            chars += entry.length();
            // 방금 넣은 항목은 남긴다 — 항목 하나는 MAX_ENTRY_CHARS 로 이미 묶여 있다.
            while (entries.size() > 1 && (entries.size() > maxEntries || chars > maxTotalChars)) {
                chars -= entries.pollFirst().length();
            }
        }

        synchronized int size() {
            return entries.size();
        }

        synchronized long chars() {
            return chars;
        }

        synchronized List<String> snapshot() {
            return new ArrayList<>(entries);
        }
    }
}
