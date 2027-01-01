package com.daquv.quviweb.apps;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Bundles fetched from the agent, least recently used out first once their bytes pass the limit. A hash names its content
 * for good, so an entry never goes stale — it leaves only to make room. A bundle bigger than the whole limit is not kept.
 */
final class AgentBundleCache {

    private final long maxBytes;
    private final Map<String, Map<String, byte[]>> entries = new LinkedHashMap<>(16, 0.75f, true);
    private long bytes;

    AgentBundleCache(long maxBytes) {
        this.maxBytes = maxBytes;
    }

    synchronized Map<String, byte[]> get(String hash) {
        return entries.get(hash);
    }

    synchronized void put(String hash, Map<String, byte[]> files) {
        long size = sizeOf(files);
        if (size > maxBytes || entries.containsKey(hash)) {
            return;
        }
        for (Iterator<Map.Entry<String, Map<String, byte[]>>> oldest = entries.entrySet().iterator();
                bytes + size > maxBytes && oldest.hasNext();) {
            bytes -= sizeOf(oldest.next().getValue());
            oldest.remove();
        }
        entries.put(hash, files);
        bytes += size;
    }

    synchronized int size() {
        return entries.size();
    }

    private static long sizeOf(Map<String, byte[]> files) {
        long size = 0;
        for (Map.Entry<String, byte[]> file : files.entrySet()) {
            size += file.getKey().length() + file.getValue().length;
        }
        return size;
    }
}
