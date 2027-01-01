package com.daquv.quviweb.apps;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import org.junit.jupiter.api.Test;

/** property — what the agent's bundles take in memory never passes the limit; the one used longest ago leaves first. */
class AgentBundleCacheTest {

    private static Map<String, byte[]> bundle(int bytes) {
        return Map.of("f", new byte[bytes - 1]);
    }

    @Test
    void theLeastRecentlyUsedLeavesFirstAndTheLimitHolds() {
        AgentBundleCache cache = new AgentBundleCache(30);
        cache.put("a", bundle(10));
        cache.put("b", bundle(10));
        cache.put("c", bundle(10));
        cache.get("a");

        cache.put("d", bundle(10));

        assertThat(cache.get("b")).isNull();
        assertThat(cache.get("a")).isNotNull();
        assertThat(cache.get("c")).isNotNull();
        assertThat(cache.get("d")).isNotNull();
        assertThat(cache.size()).isEqualTo(3);
    }

    @Test
    void aBundleBiggerThanTheLimitIsNotKeptAndEvictsNothing() {
        AgentBundleCache cache = new AgentBundleCache(30);
        cache.put("a", bundle(10));

        cache.put("huge", bundle(31));

        assertThat(cache.get("huge")).isNull();
        assertThat(cache.get("a")).isNotNull();
    }
}
