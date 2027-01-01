package com.daquv.quvi.service.sql.access;

import com.daquv.quvi.sqlast.Expression;
import com.daquv.quvi.sqlast.exp.Identifier;
import com.daquv.quvi.sqlast.exp.Table;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * manifest semantic table 에 딸린 값을 SQL 의 테이블 참조로 찾는 색인. 물리 테이블은 (소스, database, schema, table) 이
 * 가른다 — 한 소스에 이름이 같은 테이블이 schema 마다 있을 수 있어, 이름만 보고 고르면 다른 테이블의 규칙이 걸린다.
 *
 * <p>실행 소스를 알면({@code targetSourceId}) 그 소스의 semantic table 만 본다. 모르는데 같은 이름이 여러 소스에 있으면 모호한 것으로
 * 돌려준다.
 *
 * <p>규칙이 없는 semantic table 도 값 {@code null} 로 넣는다 — 같은 이름의 다른 테이블이 있다는 사실 자체가 판정 재료다.
 */
final class SemanticTableIndex<T> {

    private record Entry<T>(Object sourceId, String table, String schema, String database, T value) {}

    /** 참조가 가리키는 값. {@code ambiguous} 면 한 소스 안의 여러 테이블 중 어느 것인지 정할 수 없다. */
    record Lookup<T>(T value, boolean ambiguous, List<T> candidates) {
        static <T> Lookup<T> of(T value) {
            return new Lookup<>(value, false, value == null ? List.of() : List.of(value));
        }

        boolean anyValue() {
            return candidates.stream().anyMatch(Objects::nonNull);
        }
    }

    private final List<Entry<T>> entries = new ArrayList<>();
    private final Map<String, List<Entry<T>>> byName = new LinkedHashMap<>();
    /** 이 문장이 실제로 실행될 소스. 모르면 {@code null} — 같은 이름이 여러 소스에 있을 때 가를 근거가 없다. */
    private final Object targetSourceId;

    SemanticTableIndex() {
        this(null);
    }

    SemanticTableIndex(Object targetSourceId) {
        this.targetSourceId = targetSourceId;
    }

    /** 소스를 안 밝힌 semantic table 은 어느 실행 소스에도 맞는 것으로 둔다. */
    private boolean onTarget(Entry<T> entry) {
        return entry.sourceId() == null || String.valueOf(entry.sourceId()).equals(String.valueOf(targetSourceId));
    }

    @SuppressWarnings("unchecked")
    void add(Map<String, Object> model, T value) {
        Map<String, Object> relation = model.get("node_relation") instanceof Map<?, ?> nr
                ? (Map<String, Object>) nr : Map.of();
        String table = text(relation.get("alias"));
        Entry<T> entry = new Entry<>(model.get("universe_source_id"), table,
                text(relation.get("schema_name")), text(relation.get("database")), value);
        if (table != null) {
            entries.add(entry);
        }
        String name = text(model.get("name"));
        if (name != null && value != null) {
            byName.computeIfAbsent(lower(name), k -> new ArrayList<>()).add(entry);
        }
    }

    boolean hasValues() {
        return entries.stream().anyMatch(e -> e.value() != null) || !byName.isEmpty();
    }

    /** 참조가 걸리는 항목들. {@code byName} 이면 논리 이름으로 걸린 것이라 첫 항목을 쓰고, 아니면 둘 이상이 모호함이다. */
    private record Match<T>(List<Entry<T>> entries, boolean byName) {
        static <T> Match<T> none() {
            return new Match<>(List.of(), false);
        }
    }

    /**
     * 같은 이름이 하나뿐이면 그것(한정자는 보지 않는다 — 이 구분이 생기기 전과 같다). 여럿이면 한정자(schema·database)로
     * 고르고, 그래도 여럿이면 정할 수 없다. 실행 소스를 모르는데 여러 소스에 걸치면 한정자를 보지 않고 정할 수 없다.
     */
    Lookup<T> find(Table table) {
        Match<T> match = match(table);
        List<Entry<T>> entries = match.entries();
        if (entries.isEmpty()) {
            return Lookup.of(null);
        }
        if (match.byName() || entries.size() == 1) {
            return Lookup.of(entries.get(0).value());
        }
        // 소스가 둘 이상인데 실행 소스를 모르면 가를 근거가 없다 — 어느 한쪽 규칙을 조용히 걸면 다른 쪽 행이 그 규칙 밖으로 나간다.
        // 한 소스 안의 동명 schema 와 같은 모호함으로 돌려, 호출자가 거부한다.
        return new Lookup<>(null, true, entries.stream().map(Entry::value).toList());
    }

    /** {@link #find} 가 이 참조에 돌려줄 수 있는 값 전부 — 모호함의 후보와, 논리 이름으로 걸린 것 중 첫째가 아닌 것까지. */
    List<T> candidates(Table table) {
        return match(table).entries().stream().map(Entry::value).toList();
    }

    private Match<T> match(Table table) {
        String name = table.name();
        if (name == null) {
            return Match.none();
        }
        List<Entry<T>> matches = entries.stream().filter(e -> e.table().equalsIgnoreCase(name)).toList();
        if (targetSourceId != null && !matches.isEmpty()) {
            // 같은 이름이 다른 소스에만 있으면 실행 소스의 그 테이블은 semantic table 이 없는 테이블이다 — 남의 규칙을 걸지 않는다.
            matches = matches.stream().filter(this::onTarget).toList();
            if (matches.isEmpty()) {
                return Match.none();
            }
        }
        if (matches.isEmpty()) {
            // semantic table 의 논리 이름으로 — 물리 이름의 semantic table 이 하나도 없는 참조(전개되지 않은 SQL)의 두 번째 매칭점.
            List<Entry<T>> named = byName.getOrDefault(lower(name), List.of()).stream()
                    .filter(e -> targetSourceId == null || onTarget(e)).toList();
            return new Match<>(named, true);
        }
        if (matches.size() == 1) {
            return new Match<>(matches, false);
        }
        // 실행 소스를 모르는데 소스가 둘 이상이면 한정자도 소스를 가르지 못한다 — 같은 schema 이름이 소스마다 있을 수 있어,
        // 맞는 쪽 하나를 고르면 그 소스의 규칙만 걸린다. 한정자 없는 참조로 읽는다.
        boolean acrossSources = targetSourceId == null && matches.stream().map(Entry::sourceId)
                .filter(Objects::nonNull).map(String::valueOf).distinct().count() > 1;
        String schema = acrossSources ? null : identifier(table.node("db"));
        String catalog = acrossSources ? null : identifier(table.node("catalog"));
        // 한정자가 가리킨 schema 에 semantic table 이 없으면 비어 돌아간다 — Semantic Layer 밖의 테이블이다.
        List<Entry<T>> qualified = schema == null && catalog == null ? matches : matches.stream()
                // 빈 schema 는 소스의 기본값인데 그 값을 모른다 — 어느 한정자와도 맞을 수 있는 쪽으로 둔다.
                .filter(e -> schema == null || e.schema() == null
                        || schema.equalsIgnoreCase(e.schema()) || schema.equalsIgnoreCase(e.database()))
                .filter(e -> catalog == null || e.database() == null || catalog.equalsIgnoreCase(e.database()))
                .toList();
        return new Match<>(qualified, false);
    }

    private static String identifier(Expression node) {
        return node instanceof Identifier identifier ? identifier.name() : null;
    }

    private static String text(Object value) {
        if (value == null) {
            return null;
        }
        String s = value.toString().trim();
        return s.isEmpty() ? null : s;
    }

    private static String lower(String value) {
        return value.toLowerCase(Locale.ROOT);
    }
}
