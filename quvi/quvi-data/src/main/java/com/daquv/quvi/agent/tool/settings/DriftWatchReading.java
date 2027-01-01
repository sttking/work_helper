package com.daquv.quvi.agent.tool.settings;

import java.util.List;
import java.util.Map;

/**
 * Drift Watch 의 「읽는 중」 을 agent 의 읽기에 싣는 자리 — Drift 탭과 같은 잣대(DriftWatchService#view 의 {@code reading})를 쓴다.
 */
public final class DriftWatchReading {

    /** DB Source 의 마지막 읽기 {@code result} 자리에 싣는 값 — 켠 뒤 첫 읽기가 끝나기 전이다. */
    public static final String READING = "READING";

    private DriftWatchReading() {
    }

    public static boolean reading(Map<String, Object> source) {
        return Boolean.TRUE.equals(source.get("reading"));
    }

    // 첫 읽기가 끝나기 전의 0 은 읽고 나서 없다는 말이 아니라 아직 읽지 않았다는 뜻이라 수로 내지 않는다.
    // 이미 열린 Drift 가 있으면 그 수는 셀 수 있는 것이라 탭처럼 그대로 낸다.
    public static Object openCount(Map<String, Object> view, List<Map<String, Object>> sources) {
        Object open = view.get("openCount");
        boolean uncounted = sources.stream().anyMatch(DriftWatchReading::reading)
                && !(open instanceof Number n && n.intValue() > 0);
        return uncounted ? null : open;
    }
}
