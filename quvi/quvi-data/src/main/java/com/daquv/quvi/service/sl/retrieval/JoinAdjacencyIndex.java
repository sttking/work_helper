package com.daquv.quvi.service.sl.retrieval;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 한 SL Version 의 join 인접 — semantic table 이름 → 1-hop 이웃 semantic table 이름.
 *
 * <p>엣지는 join {@code expr} 이 참조하는 semantic table 전체의 완전 그래프다. {@code expr} 한 줄이
 * LATERAL·다중 join 을 담을 수 있어 2-정점 보장이 없기 때문이다.
 */
public final class JoinAdjacencyIndex {

    private static final JoinAdjacencyIndex EMPTY = new JoinAdjacencyIndex(Map.of());

    private final Map<String, Set<String>> adjacency;

    public JoinAdjacencyIndex(Map<String, Set<String>> adjacency) {
        this.adjacency = adjacency == null ? Map.of() : Map.copyOf(adjacency);
    }

    public static JoinAdjacencyIndex empty() {
        return EMPTY;
    }

    /** 이름은 대소문자를 가리지 않는다 — 인덱스가 소문자 키로 산다. */
    public Set<String> neighbors(String semanticTableName) {
        if (semanticTableName == null) {
            return Set.of();
        }
        Set<String> n = adjacency.get(semanticTableName.toLowerCase(Locale.ROOT));
        return n == null ? Set.of() : Collections.unmodifiableSet(n);
    }

    public int degree(String semanticTableName) {
        return neighbors(semanticTableName).size();
    }

    public int size() {
        return adjacency.size();
    }

    /** 인접을 모으는 쪽의 편의 — 양방향으로 넣는다. */
    public static void link(Map<String, Set<String>> into, String a, String b) {
        if (a == null || b == null) return;
        String la = a.toLowerCase(Locale.ROOT);
        String lb = b.toLowerCase(Locale.ROOT);
        if (la.equals(lb)) return;
        into.computeIfAbsent(la, k -> new LinkedHashSet<>()).add(b);
        into.computeIfAbsent(lb, k -> new LinkedHashSet<>()).add(a);
    }
}
