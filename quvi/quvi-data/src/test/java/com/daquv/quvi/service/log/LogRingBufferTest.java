package com.daquv.quvi.service.log;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: property — ring 의 한 항목은 {@link LogRingBuffer#MAX_ENTRY_CHARS} 글자를, 한 source 의 ring 은 정한 항목 수와
 * 글자 수를 넘지 않는다. 스택이 딸린 이벤트나 긴 SQL 메시지가 몰려도 힙에 무한정 쌓이지 않게 하는 상한을 잠근다.
 *
 * Rule: OBS-I11
 */
class LogRingBufferTest {

    @Test
    void entryLongerThanTheCapIsTruncatedAndShortOnesAreKeptWhole() {
        LogRingBuffer ring = new LogRingBuffer();
        String source = "ring-buffer-test-cap";
        String shortLine = "2026-10-22 09:00:01.100 ERROR short";
        String huge = "head\n" + "\tat x.Y.z(Y.java:2)\n".repeat(2000);

        ring.append(source, shortLine);
        ring.append(source, huge);

        var lines = ring.snapshot(source);
        assertThat(lines).hasSize(2);
        assertThat(lines.get(0)).isEqualTo(shortLine);
        assertThat(lines.get(1)).hasSize(LogRingBuffer.MAX_ENTRY_CHARS)
                .startsWith("head\n\tat x.Y.z").endsWith("[truncated]");
    }

    @Test
    void theRingDropsOldestEntriesOnceEitherItsCountOrItsCharacterBudgetIsFull() {
        LogRingBuffer.Ring bySize = new LogRingBuffer.Ring();
        bySize.add("aaaa", 100, 10);
        bySize.add("bbbb", 100, 10);
        bySize.add("cccc", 100, 10);
        assertThat(bySize.snapshot()).containsExactly("bbbb", "cccc");
        assertThat(bySize.chars()).isEqualTo(8);

        LogRingBuffer.Ring byCount = new LogRingBuffer.Ring();
        byCount.add("a", 2, 1_000);
        byCount.add("b", 2, 1_000);
        byCount.add("c", 2, 1_000);
        assertThat(byCount.snapshot()).containsExactly("b", "c");
    }
}
