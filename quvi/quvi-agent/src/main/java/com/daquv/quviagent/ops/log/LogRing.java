package com.daquv.quviagent.ops.log;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * source 별 최근 로그 이벤트를 메모리에 두는 bounded ring. 한 항목이 로그 이벤트 하나다 — 예외가 딸린 이벤트는 원인 예외부터 적힌
 * 여러 줄이 한 항목이다. 항목 수와 글자 수 둘 중 먼저 닿는 쪽에서 가장 오래된 항목부터 밀려난다.
 *
 * <p>logback appender(Spring 미관리)와 Spring 서비스가 같은 저장소를 써야 해서 {@link #shared()} 하나를 쓴다. 재시작하면 비고
 * 인스턴스마다 따로다 — 사고 뒤의 정본은 컨테이너 stdout 이고, 며칠 뒤의 턴 이력은 {@code quring_workflow} 가 가진다.
 */
public final class LogRing {

    /** 한 항목의 글자 수 상한 — 뒤를 자른다. appender 가 원인 예외를 맨 앞에 적으므로 잘려 나가는 것은 바깥 wrapper 쪽이다. */
    public static final int MAX_ENTRY_CHARS = 4000;

    private static final String TRUNCATED_MARK = "...[truncated]";

    private static final LogRing SHARED = new LogRing();

    private final Map<String, Ring> rings = new ConcurrentHashMap<>();
    private volatile int capacity = 5000;
    private volatile long maxChars = 2_000_000;

    /** 운영 경로는 {@link #shared()} 만 쓴다 — 따로 만든 instance 에는 appender 가 쌓은 로그가 없다(시험용). */
    public LogRing() {
    }

    public static LogRing shared() {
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

    public int capacity() {
        return capacity;
    }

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

    /** 현재 보관된 항목을 오래된 것부터 복사해 돌려준다. */
    public List<String> snapshot(String source) {
        Ring ring = rings.get(source);
        return ring == null ? List.of() : ring.snapshot();
    }

    public static String capped(String line) {
        if (line.length() <= MAX_ENTRY_CHARS) {
            return line;
        }
        return line.substring(0, MAX_ENTRY_CHARS - TRUNCATED_MARK.length()) + TRUNCATED_MARK;
    }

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

        synchronized List<String> snapshot() {
            return new ArrayList<>(entries);
        }
    }
}
