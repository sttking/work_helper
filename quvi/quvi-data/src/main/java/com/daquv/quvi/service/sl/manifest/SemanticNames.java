package com.daquv.quvi.service.sl.manifest;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * manifest 의 semantic 이름과 physical 이름의 대응 — agent 가 어느 쪽 이름으로 써도 같은 semantic table·column 에 닿게 한다.
 *
 * <p>semantic 이름이 먼저다: 쓴 이름이 어느 semantic table 의 이름이면 그것이고, 다른 table 의 physical 이름과 같아도
 * 그쪽으로 가지 않는다(이름 해소가 같은 순서로 푼다). 한 이름이 둘 이상에 맞으면 답하지 않는다(null) — 고르면 다른
 * table 로 조용히 바뀐다.
 */
public final class SemanticNames {

    private static final String WORD_CHAR = "[\\p{L}\\p{N}_$#]";
    private static final Pattern TOKEN = Pattern.compile(WORD_CHAR + "+");

    /** manifest 최상위 키 — 그 version 의 Universe 가 묶은 DB 소스 수. */
    public static final String UNIVERSE_SOURCE_COUNT = "universe_source_count";

    public static final SemanticNames EMPTY = new SemanticNames(List.of(), null);

    private record Column(String name, String physical) {}

    /** @param sourceSchema 그 소스의 기본 schema(DB-C7). 모르면 null */
    private record Entry(String name, String sourceId, String table, String schema, String database,
                         String sourceSchema, List<Column> columns) {}

    /**
     * physical → semantic, 둘 다 소문자. table 자리와 column 자리를 따로 둔다 — 같은 글자가 한 자리에서는 semantic
     * 이름이고 다른 자리에서는 physical 이름일 수 있다.
     */
    public record Fold(Map<String, String> tables, Map<String, String> columns) {

        public static final Fold NONE = new Fold(Map.of(), Map.of());

        public boolean isEmpty() {
            return tables.isEmpty() && columns.isEmpty();
        }
    }

    /**
     * 자리를 모르는 글(도구 인자 JSON) 속에서 이름을 찾을 때 — table 자리와 column 자리를 합친다. 하나로만 읽히는
     * physical 이름은 {@link #fold} 가 semantic 이름으로 접고, 둘 이상으로 읽히는 이름은 쓴 그대로 둔 채
     * {@link #pattern} 이 그것이 가리킬 수 있는 semantic 이름 모두의 자리에서 맞춘다. 모호하다고 버리면 그 이름으로 쓴
     * 호출이 포함 기대에 닿지 못하고 금칙 기대를 비켜 간다.
     *
     * @param single       physical → 그것만 가리키는 semantic 이름, 둘 다 소문자
     * @param alternatives 소문자 낱말 → 접힌 글에서 그 낱말로 셀 낱말들. 없으면 그 낱말 자신뿐이다
     * @param shared       둘 이상으로 읽히는 physical 이름(소문자) — {@link #pattern} 이 낱말 전체로만 맞춘다
     */
    public record Readings(Map<String, String> single, Map<String, Set<String>> alternatives, Set<String> shared) {

        public static final Readings NONE = new Readings(Map.of(), Map.of(), Set.of());

        public String fold(String text) {
            return foldText(text, single);
        }

        /**
         * {@link #fold} 를 거친 글에서 {@code text} 를 찾는 정규식 — 낱말이 아닌 글자는 쓴 그대로 맞춘다. 대소문자는
         * 맞추지 않으므로 양쪽을 같은 규칙으로 소문자로 둔 뒤 쓴다.
         */
        public Pattern pattern(String text) {
            StringBuilder regex = new StringBuilder();
            Matcher m = TOKEN.matcher(text);
            int last = 0;
            while (m.find()) {
                if (m.start() > last) regex.append(Pattern.quote(text.substring(last, m.start())));
                String word = m.group();
                Set<String> alt = alternatives.get(lower(word));
                if (alt == null) {
                    regex.append(Pattern.quote(word));
                } else {
                    regex.append("(?:");
                    String sep = "";
                    for (String a : alt) {
                        // 나눠 쓰는 physical 이름은 ID·NO·AMT 처럼 짧아 다른 낱말 속에 흔히 들어 있다 — 조각으로 맞추면
                        // valid·dataset_id 에도 걸려 금칙은 무관한 호출에 실패하고 포함은 거저 통과한다.
                        regex.append(sep).append(shared.contains(a) ? wholeWord(a) : Pattern.quote(a));
                        sep = "|";
                    }
                    regex.append(')');
                }
                last = m.end();
            }
            if (last < text.length()) regex.append(Pattern.quote(text.substring(last)));
            return Pattern.compile(regex.toString());
        }

        private static String wholeWord(String word) {
            return "(?<!" + WORD_CHAR + ")" + Pattern.quote(word) + "(?!" + WORD_CHAR + ")";
        }
    }

    private final List<Entry> entries;
    // null 이면 manifest 가 싣지 않았다.
    private final Integer universeSourceCount;

    private SemanticNames(List<Entry> entries, Integer universeSourceCount) {
        this.entries = entries;
        this.universeSourceCount = universeSourceCount;
    }

    @SuppressWarnings("unchecked")
    public static SemanticNames of(Map<String, Object> manifest) {
        if (manifest == null || !(manifest.get("semantic_tables") instanceof List<?> semanticTables)) {
            return EMPTY;
        }
        List<Entry> entries = new ArrayList<>(semanticTables.size());
        for (Object m : semanticTables) {
            if (!(m instanceof Map<?, ?> raw)) continue;
            Map<String, Object> semanticTable = (Map<String, Object>) raw;
            String name = text(semanticTable.get("name"));
            if (name == null) continue;
            Map<String, Object> relation = semanticTable.get("node_relation") instanceof Map<?, ?> nr
                    ? (Map<String, Object>) nr : Map.of();
            List<Column> columns = new ArrayList<>();
            if (semanticTable.get("columns") instanceof List<?> semanticColumns) {
                for (Object e : semanticColumns) {
                    if (!(e instanceof Map<?, ?> el)) continue;
                    String semanticColumnName = text(el.get("name"));
                    if (semanticColumnName == null) continue;
                    String physical = text(el.get("column"));
                    columns.add(new Column(semanticColumnName, physical == null ? semanticColumnName : physical));
                }
            }
            Object source = semanticTable.get("universe_source_id");
            entries.add(new Entry(name, source == null ? null : String.valueOf(source),
                    text(relation.get("alias")), text(relation.get("schema_name")), text(relation.get("database")),
                    text(semanticTable.get("source_schema")), List.copyOf(columns)));
        }
        Integer universeSourceCount = manifest.get(UNIVERSE_SOURCE_COUNT) instanceof Number n ? n.intValue() : null;
        return new SemanticNames(List.copyOf(entries), universeSourceCount);
    }

    public boolean isEmpty() {
        return entries.isEmpty();
    }

    /** 이 table 들만 남긴 것. 없는 이름은 무시한다. */
    public SemanticNames only(Collection<String> tableNames) {
        if (tableNames == null) return EMPTY;
        Set<String> keep = new HashSet<>(tableNames);
        return new SemanticNames(entries.stream().filter(e -> keep.contains(e.name())).toList(), universeSourceCount);
    }

    /** 두 벌을 합친 것 — 같은 이름의 semantic table 은 앞의 것을 둔다. */
    public SemanticNames plus(SemanticNames other) {
        if (other == null || other.entries.isEmpty()) return this;
        Set<String> seen = new HashSet<>();
        List<Entry> merged = new ArrayList<>();
        for (Entry e : entries) if (seen.add(e.name())) merged.add(e);
        for (Entry e : other.entries) if (seen.add(e.name())) merged.add(e);
        return new SemanticNames(List.copyOf(merged),
                universeSourceCount != null ? universeSourceCount : other.universeSourceCount);
    }

    /** {@link #table(String, Object)} 를 소스 구분 없이. */
    public String table(String written) {
        return table(written, null);
    }

    /**
     * 쓴 table 이름({@code table}·{@code schema.table}·{@code database.schema.table}, semantic 이름이든 physical 이름이든)이
     * 가리키는 semantic table 이름. 모르거나 모호하면 {@code null}.
     *
     * @param universeSourceId 문장이 도는 소스. 알면 physical 이름은 그 소스의 table 에서만 찾는다 — 같은 이름의
     *                         table 이 소스마다 있을 수 있다. {@code null} 이면 전부 본다
     */
    public String table(String written, Object universeSourceId) {
        if (written == null || written.isBlank()) return null;
        String raw = written.trim();
        String name = raw.indexOf('.') >= 0 ? raw : unquote(raw);
        if (name == null) return null;
        for (Entry e : entries) {
            if (e.name().equals(name)) return e.name();
        }
        String byName = unique(entries.stream().filter(e -> e.name().equalsIgnoreCase(name))
                .map(Entry::name).toList());
        if (byName != null) return byName;

        String[] parts = name.split("\\.");
        String table = unquote(parts[parts.length - 1]);
        String schema = parts.length >= 2 ? unquote(parts[parts.length - 2]) : null;
        String database = parts.length >= 3 ? unquote(parts[parts.length - 3]) : null;
        if (table == null) return null;
        String source = universeSourceId == null ? null : String.valueOf(universeSourceId);
        List<String> matches = new ArrayList<>();
        for (Entry e : entries) {
            if (e.table() == null || !e.table().equalsIgnoreCase(table)) continue;
            if (source != null && e.sourceId() != null && !e.sourceId().equals(source)) continue;
            // 빈 schema 는 소스의 기본값인데 그 값을 모른다 — 어느 한정자와도 맞을 수 있는 쪽으로 둔다.
            if (schema != null && e.schema() != null && !schema.equalsIgnoreCase(e.schema())
                    && !(database == null && schema.equalsIgnoreCase(e.database()))) continue;
            if (database != null && e.database() != null && !database.equalsIgnoreCase(e.database())) continue;
            matches.add(e.name());
        }
        return unique(matches);
    }

    /**
     * 문장의 테이블 자리에 쓴 이름이 가리키는 semantic table 이름 — 실행 전 이름 해소({@code SemanticRewrite})가 고르는 것과
     * 같다. schema 를 붙여 썼으면 그 schema 의 table 이 semantic 이름보다 먼저이고, 붙이지 않은 physical 이름이 여럿에
     * 맞으면 소스의 기본 schema 에 있는 것이다. 모르거나 모호하면 {@code null}.
     *
     * @param schema           쓴 schema. 쓰지 않았으면 {@code null}
     * @param universeSourceId 문장이 도는 소스. 알면 그 소스의 table 만 본다. {@code null} 이면 전부 본다
     */
    public String tableAt(String schema, String name, Object universeSourceId) {
        if (name == null || name.isBlank()) return null;
        String source = universeSourceId == null ? null : String.valueOf(universeSourceId);
        List<Entry> inSource = entries.stream()
                .filter(e -> source == null || e.sourceId() == null || e.sourceId().equals(source)).toList();
        List<Entry> physical = inSource.stream().filter(e -> name.equalsIgnoreCase(e.table())).toList();
        if (schema != null) {
            List<Entry> inSchema = physical.stream()
                    .filter(e -> schema.equalsIgnoreCase(e.schema()) || schema.equalsIgnoreCase(e.database())).toList();
            if (inSchema.size() == 1) return inSchema.get(0).name();
        }
        for (Entry e : inSource) {
            if (e.name().equals(name)) return e.name();
        }
        String byName = unique(inSource.stream().map(Entry::name).filter(name::equalsIgnoreCase).toList());
        if (byName != null) return byName;
        if (schema != null) {
            // 다른 schema 의 같은 이름은 다른 table 이다. schema 를 모르는 table 만 쓴 schema 의 것일 수 있다.
            return unique(physical.stream().filter(e -> e.schema() == null).map(Entry::name).toList());
        }
        if (physical.size() > 1 && physical.stream().map(Entry::sourceId).distinct().count() == 1) {
            physical = physical.stream()
                    .filter(e -> e.sourceSchema() != null && e.sourceSchema().equalsIgnoreCase(e.schema())).toList();
        }
        return unique(physical.stream().map(Entry::name).toList());
    }

    /**
     * 그 semantic table 안에서 쓴 column 이름(semantic 이름이든 physical 이름이든)이 가리키는 semantic column 이름.
     * 모르거나 모호하면 {@code null}.
     */
    public String column(String table, String written) {
        Entry entry = entry(table);
        String name = unquote(written);
        if (entry == null || name == null) return null;
        for (Column c : entry.columns()) {
            if (c.name().equals(name)) return c.name();
        }
        String byName = unique(entry.columns().stream().filter(c -> c.name().equalsIgnoreCase(name))
                .map(Column::name).toList());
        if (byName != null) return byName;
        return unique(entry.columns().stream().filter(c -> c.physical().equalsIgnoreCase(name))
                .map(Column::name).toList());
    }

    /** 소속 table 을 모를 때 — 주어진 semantic table 들 중 그 이름이 가리키는 column 이 하나로 정해질 때만. */
    public String columnAmong(Collection<String> tables, String written) {
        if (tables == null || tables.isEmpty()) return null;
        Set<String> found = new LinkedHashSet<>();
        for (String table : tables) {
            String c = column(table, written);
            if (c != null) found.add(c);
        }
        return found.size() == 1 ? found.iterator().next() : null;
    }

    /**
     * agent 에게 보이는 physical table alias — 이름이 semantic 이름과 같으면 {@code null}. 소스가 하나인 Universe 는
     * {@code schema.table}, 여럿이면 table 이름만이다.
     */
    public String physicalTable(String table) {
        Entry entry = entry(table);
        if (entry == null || entry.table() == null || entry.table().equalsIgnoreCase(entry.name())) return null;
        // Universe 가 묶은 소스 수로 가른다 — manifest 는 요청자에게 걷힌 것이라, 남은 semantic table 의 소스 수로 가르면
        // 같은 semantic table 의 alias 가 요청자마다 갈린다. 그 수를 싣지 않은 manifest 만 남은 것으로 센다.
        boolean multiSource = universeSourceCount != null
                ? universeSourceCount > 1
                : entries.stream().map(Entry::sourceId).filter(Objects::nonNull).distinct().count() > 1;
        return multiSource || entry.schema() == null ? entry.table() : entry.schema() + "." + entry.table();
    }

    /** physical column alias — 이름이 semantic 이름과 같으면 {@code null}. */
    public String physicalColumn(String table, String column) {
        Entry entry = entry(table);
        if (entry == null) return null;
        for (Column c : entry.columns()) {
            if (c.name().equals(column)) {
                return c.physical().equalsIgnoreCase(c.name()) ? null : c.physical();
            }
        }
        return null;
    }

    /** physical table 이름(이름만, 소문자 아님)들 — semantic 이름과 다른 것만. */
    public List<String> physicalTableNames(Collection<String> tables) {
        List<String> out = new ArrayList<>();
        if (tables == null) return out;
        for (String t : tables) {
            Entry entry = entry(t);
            if (entry != null && entry.table() != null && !entry.table().equalsIgnoreCase(entry.name())) {
                out.add(entry.table());
            }
        }
        return out;
    }

    /**
     * 비교 전에 양쪽에 걸 접기. physical 이름이 semantic 이름과 같은 자리의 다른 것의 semantic 이름이면 접지 않는다 —
     * semantic 이름이 먼저다.
     */
    public Fold fold() {
        Set<String> tableNames = new HashSet<>();
        Set<String> columnNames = new HashSet<>();
        for (Entry e : entries) {
            tableNames.add(lower(e.name()));
            e.columns().forEach(c -> columnNames.add(lower(c.name())));
        }
        Map<String, String> tables = new HashMap<>();
        Map<String, String> columns = new HashMap<>();
        Set<String> ambiguousTables = new HashSet<>();
        Set<String> ambiguousColumns = new HashSet<>();
        for (Entry e : entries) {
            put(tables, ambiguousTables, tableNames, e.table(), e.name());
            for (Column c : e.columns()) {
                put(columns, ambiguousColumns, columnNames, c.physical(), c.name());
            }
        }
        tables.keySet().removeAll(ambiguousTables);
        columns.keySet().removeAll(ambiguousColumns);
        return tables.isEmpty() && columns.isEmpty() ? Fold.NONE : new Fold(Map.copyOf(tables), Map.copyOf(columns));
    }

    /** {@link Readings} — 이름 해소와 같이 semantic 이름이 먼저다. */
    public Readings readings() {
        Set<String> tableNames = new HashSet<>();
        Set<String> columnNames = new HashSet<>();
        for (Entry e : entries) {
            tableNames.add(lower(e.name()));
            e.columns().forEach(c -> columnNames.add(lower(c.name())));
        }
        Map<String, Set<String>> read = new HashMap<>();
        for (Entry e : entries) {
            read(read, tableNames, e.table(), e.name());
            for (Column c : e.columns()) {
                read(read, columnNames, c.physical(), c.name());
            }
        }
        if (read.isEmpty()) return Readings.NONE;

        Map<String, String> single = new HashMap<>();
        Map<String, Set<String>> ambiguousSpellings = new HashMap<>();
        for (Map.Entry<String, Set<String>> e : read.entrySet()) {
            if (e.getValue().size() == 1) {
                single.put(e.getKey(), e.getValue().iterator().next());
            } else {
                for (String semantic : e.getValue()) {
                    ambiguousSpellings.computeIfAbsent(semantic, k -> new LinkedHashSet<>()).add(e.getKey());
                }
            }
        }
        // 접힌 글에서 semantic 이름은 그 이름으로, 모호한 physical 이름은 쓴 그대로 남는다 — 낱말마다 그 둘을 다 센다.
        Map<String, Set<String>> alternatives = new HashMap<>();
        for (Map.Entry<String, Set<String>> e : ambiguousSpellings.entrySet()) {
            Set<String> alt = alternatives.computeIfAbsent(e.getKey(), k -> new LinkedHashSet<>());
            alt.add(e.getKey());
            alt.addAll(e.getValue());
        }
        for (Map.Entry<String, Set<String>> e : read.entrySet()) {
            Set<String> alt = alternatives.computeIfAbsent(e.getKey(), k -> new LinkedHashSet<>());
            if (e.getValue().size() > 1) alt.add(e.getKey());
            for (String semantic : e.getValue()) {
                alt.add(semantic);
                alt.addAll(ambiguousSpellings.getOrDefault(semantic, Set.of()));
            }
        }
        alternatives.replaceAll((k, v) -> Set.copyOf(v));
        Set<String> shared = new HashSet<>();
        read.forEach((physical, semantics) -> {
            if (semantics.size() > 1) shared.add(physical);
        });
        return new Readings(Map.copyOf(single), Map.copyOf(alternatives), Set.copyOf(shared));
    }

    /** 글 속 낱말 중 {@code fold} 의 키인 것을 semantic 이름(소문자)으로 바꾼다. 나머지는 그대로다. */
    public static String foldText(String text, Map<String, String> fold) {
        if (text == null || fold == null || fold.isEmpty()) return text;
        Matcher m = TOKEN.matcher(text);
        StringBuilder sb = new StringBuilder(text.length());
        while (m.find()) {
            String folded = fold.get(lower(m.group()));
            m.appendReplacement(sb, Matcher.quoteReplacement(folded != null ? folded : m.group()));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static void put(Map<String, String> into, Set<String> ambiguous, Set<String> semanticNames,
                            String physical, String semantic) {
        if (physical == null) return;
        String key = lower(physical);
        String value = lower(semantic);
        if (key.equals(value) || semanticNames.contains(key)) return;
        String prev = into.putIfAbsent(key, value);
        if (prev != null && !prev.equals(value)) ambiguous.add(key);
    }

    private static void read(Map<String, Set<String>> into, Set<String> semanticNames,
                             String physical, String semantic) {
        if (physical == null) return;
        String key = lower(physical);
        String value = lower(semantic);
        if (key.equals(value) || semanticNames.contains(key)) return;
        into.computeIfAbsent(key, k -> new LinkedHashSet<>()).add(value);
    }

    private Entry entry(String table) {
        if (table == null) return null;
        for (Entry e : entries) {
            if (e.name().equals(table)) return e;
        }
        return null;
    }

    private static String unique(List<String> names) {
        Set<String> distinct = new LinkedHashSet<>(names);
        return distinct.size() == 1 ? distinct.iterator().next() : null;
    }

    private static String unquote(String s) {
        if (s == null) return null;
        String t = s.trim();
        if (t.length() >= 2) {
            char first = t.charAt(0);
            char last = t.charAt(t.length() - 1);
            if ((first == '"' && last == '"') || (first == '`' && last == '`') || (first == '[' && last == ']')) {
                t = t.substring(1, t.length() - 1).trim();
            }
        }
        return t.isEmpty() ? null : t;
    }

    private static String text(Object value) {
        if (value == null) return null;
        String s = value.toString().trim();
        return s.isEmpty() ? null : s;
    }

    private static String lower(String s) {
        return s.toLowerCase(Locale.ROOT);
    }
}
