package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineDefinition.Child;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Column;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.ColumnHandling;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Explode;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.NeutralType;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.NumberOverflow;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.UnpivotItem;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import com.fasterxml.jackson.databind.cfg.JsonNodeFeature;
import com.fasterxml.jackson.databind.node.IntNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.NullNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.time.temporal.ChronoField;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 받은 한 쪽을 Stream 의 칸들로 된 행(과 자식 행)으로 바꾼다. 칸 type 에 맞지 않는 값, 너무 긴 글, 자릿수를 넘는 소수, 값이 없는
 * key·cursor 칸은 그 레코드를 통째로 격리한다(DP-I7) — 조용히 비운 값은 맞아 보이는 틀린 테이블이 된다. 소수 자릿수는 칸이
 * 넘침 정책을 골랐으면 반올림하거나 NULL 로 두고 센다(DP-I26). 레코드 경로가 없는 쪽은
 * 격리할 레코드가 없어 Stream 이 실패한다.
 *
 * <p>칸은 싣는 것(load·load encrypted)만 받는다. 암호화해 싣는 칸은 type 대로 바꿔 본 뒤 그 글 모양을 낸다 — gateway 가 그 글을
 * 암호화한다.
 *
 * <p>행 조건은 변환 전 레코드에 걸린다 — 걸러질 레코드가 변환에 실패해 격리되는 일이 없다. 걸러진 레코드는 격리가 아니라 센다.
 */
public final class RecordTransformer {

    private static final DateTimeFormatter BASIC_DATE = strict("yyyyMMdd");
    private static final DateTimeFormatter BASIC_TIMESTAMP = strict("yyyyMMddHHmmss");

    /**
     * 자식 테이블 하나 — {@code parent} 가 -1 이면 Stream 의 레코드가 부모다. 깊이 우선으로 편 차례다. {@code path} 는 배열의
     * 경로이고, unpivot·explode 자식은 비어 있다.
     */
    public record ChildSpec(String table, int parent, String path, List<Column> columns, int depth,
                            List<UnpivotItem> unpivot, Explode explode, String rowFilter, boolean distinct) {

        public ChildSpec(String table, int parent, String path, List<Column> columns, int depth) {
            this(table, parent, path, columns, depth, List.of(), null, null, false);
        }
    }

    /** 자식 행 하나 — {@code positions} 는 뿌리 레코드부터 이 원소까지 배열마다의 자리(0 부터)다. */
    public record ChildRow(int child, int[] positions, Object[] values) {
    }

    /** {@code rounded}·{@code nulledOut} 는 이 레코드의 어느 값이 넘침 정책으로 반올림됐는가·NULL 로 두어졌는가다(DP-I26). */
    public record Record(Object[] values, List<ChildRow> children, boolean rounded, boolean nulledOut) {

        public Record(Object[] values, List<ChildRow> children) {
            this(values, children, false, false);
        }
    }

    /** 한 레코드의 변환이 값을 바꾼 일 — 자식 행의 것까지 한 레코드로 센다. */
    static final class Adjusted {
        boolean rounded;
        boolean nulledOut;
    }

    /**
     * 격리한 레코드 — {@code recordNo} 는 쪽 안에서 1 부터, {@code raw} 는 레코드 JSON 원문이다. {@code key} 는 칸 차례의 행에
     * key·cursor 칸만 채운 것이고, 그 값을 읽지 못했으면 null 이다.
     */
    public record Bad(int page, int recordNo, String column, String reason, String raw, Object[] key) {

        public Bad(int page, int recordNo, String column, String reason, String raw) {
            this(page, recordNo, column, reason, raw, null);
        }
    }

    /** {@code fetched} 는 행 조건 전의 받은 수, {@code filtered} 는 그중 행 조건이 거른 수다. */
    public record Page(List<Record> records, List<Bad> bad, int fetched, int filtered) {
    }

    /** 행 조건을 평가하지 못해 격리한 레코드의 칸 자리. */
    public static final String ROW_FILTER = "(row filter)";

    /** unpivot·explode 자식의 칸이 읽는, 행마다 만들어 주는 field — 부모 레코드의 field 와 같은 이름이면 이것이 가린다. */
    public static final String NAME = "_name";
    public static final String VALUE = "_value";
    public static final String PIECE = "_piece";
    public static final String INDEX = "_index";

    private final ObjectReader json;
    private final List<Column> columns;
    private final Set<String> required;
    private final List<ChildSpec> children;
    private final String recordsPath;
    private final RecordExpression rowFilter;
    private final boolean blankAsNull;
    private final Map<Column, RecordExpression> expressions = new IdentityHashMap<>();
    private final Map<ChildSpec, RecordExpression> childFilters = new IdentityHashMap<>();
    private final RecordExpression.Occurrences occurrences = new RecordExpression.Occurrences();

    /**
     * @param rowFilter   저장 검사를 지난 행 조건 — 없으면 null
     * @param blankAsNull 원천의 빈 글을 NULL 로 읽는가
     * @param dbRows      DB 원천의 행인가 — 결과 칸 이름이 소문자라 식의 경로도 소문자로 읽는다
     */
    public RecordTransformer(ObjectMapper json, List<Column> columns, Collection<String> required,
                             List<ChildSpec> children, String recordsPath, String rowFilter, boolean blankAsNull,
                             boolean dbRows) {
        this.json = exact(json);
        this.columns = columns;
        this.required = new HashSet<>(required);
        this.children = children;
        this.recordsPath = recordsPath;
        this.rowFilter = rowFilter == null || rowFilter.isBlank() ? null : RecordExpression.parse(rowFilter, dbRows, false);
        this.blankAsNull = blankAsNull;
        parseExpressions(columns, dbRows, true);
        for (ChildSpec c : children) {
            parseExpressions(c.columns(), dbRows, false);
            if (c.rowFilter() != null && !c.rowFilter().isBlank()) {
                childFilters.put(c, RecordExpression.parse(c.rowFilter(), dbRows, false));
            }
        }
    }

    public RecordTransformer(ObjectMapper json, List<Column> columns, Collection<String> required,
                             List<ChildSpec> children, String recordsPath) {
        this(json, columns, required, children, recordsPath, null, false, false);
    }

    private void parseExpressions(List<Column> cols, boolean dbRows, boolean counts) {
        for (Column c : cols) {
            if (c.computed()) expressions.put(c, RecordExpression.parse(c.expression(), dbRows, counts));
        }
    }

    public RecordTransformer(ObjectMapper json, List<Column> columns, String recordsPath) {
        this(json, columns, List.of(), List.of(), recordsPath);
    }

    /** 자식 정의를 깊이 우선으로 편다 — 싣는 칸만 남긴다. */
    public static List<ChildSpec> flatten(List<Child> children) {
        List<ChildSpec> out = new ArrayList<>();
        flatten(children, -1, 1, out);
        return out;
    }

    private static void flatten(List<Child> children, int parent, int depth, List<ChildSpec> out) {
        for (Child c : children) {
            int index = out.size();
            out.add(new ChildSpec(c.table(), parent, c.path(), loaded(c.columnsOrEmpty()), depth, c.unpivotOrEmpty(),
                    c.explode(), c.hasRowFilter() ? c.rowFilter() : null, c.distinctRows()));
            flatten(c.childrenOrEmpty(), index, depth + 1, out);
        }
    }

    public static List<Column> loaded(List<Column> columns) {
        return columns.stream().filter(c -> c.handlingOrLoad() != ColumnHandling.NOT_LOADED).toList();
    }

    public Page page(String body, int page, boolean http) {
        return page(body, page, http, Map.of());
    }

    /** @param sliceValues 그 쪽을 받은 값 조각의 값들, 변수 이름별로 — 칸마다 자기 변수의 값을 싣는다. 값 조각이 아니었으면 비었다 */
    public Page page(String body, int page, boolean http, Map<String, String> sliceValues) {
        return transform(recordNodes(json, body, page, http, recordsPath), page, sliceValues);
    }

    /** HTTP 원천의 한 쪽 — 응답 본문 전체. */
    public Page httpPage(String body, int page) {
        return page(body, page, true, Map.of());
    }

    /** DB 원천의 한 쪽 — 한 줄에 행 하나의 JSON. */
    public Page jsonLines(String body, int page) {
        return page(body, page, false, Map.of());
    }

    /** 한 쪽의 레코드들. 레코드 경로가 없거나 JSON 이 아니면 Stream 이 실패한다. */
    public static List<JsonNode> recordNodes(ObjectMapper json, String body, int page, boolean http, String recordsPath) {
        return recordNodes(exact(json), body, page, http, recordsPath);
    }

    // 소수를 double 로 읽으면 DECIMAL 칸에 닿기 전에 자리가 사라져 자릿수 검사도 통과한다 — 받은 그대로 BigDecimal 로 읽는다.
    // 끝자리 0 을 지우면 TEXT 칸에 실리는 숫자가 지수 표기로 바뀐다.
    private static ObjectReader exact(ObjectMapper json) {
        return json.reader()
                .with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                .without(JsonNodeFeature.STRIP_TRAILING_BIGDECIMAL_ZEROES);
    }

    private static List<JsonNode> recordNodes(ObjectReader json, String body, int page, boolean http, String recordsPath) {
        List<JsonNode> out = new ArrayList<>();
        if (http) {
            JsonNode records = recordsOf(parse(json, body, page), recordsPath, page);
            if (records.isArray()) {
                records.forEach(out::add);
            } else if (!records.isNull() && !records.isMissingNode()) {
                out.add(records);
            }
            return out;
        }
        for (String line : body.split("\n")) {
            if (!line.isBlank()) out.add(parse(json, line, page));
        }
        return out;
    }

    private Page transform(List<JsonNode> records, int page, Map<String, String> sliceValues) {
        List<Record> rows = new ArrayList<>();
        List<Bad> bad = new ArrayList<>();
        int index = 0;
        int filtered = 0;
        for (JsonNode r : records) {
            index++;
            boolean counted = false;
            try {
                if (rowFilter != null && !holds(r)) {
                    filtered++;
                    continue;
                }
                count(r);
                counted = true;
                rows.add(record(r, sliceValues));
            } catch (Unfit e) {
                bad.add(new Bad(page, index, e.column, e.getMessage(), r.toString(), keyOf(r, sliceValues, counted)));
            }
        }
        return new Page(rows, bad, records.size(), filtered);
    }

    /** 행 조건을 지나는가 — 조건이 없으면 지난다. @throws RecordExpression.Unevaluable 평가할 수 없다 */
    boolean passesRowFilter(JsonNode r) {
        return rowFilter == null || rowFilter.holds(r, blankAsNull);
    }

    /**
     * 레코드 간 변환이 남긴 레코드를 칸의 행으로 바꾼다 — 행 조건과 받은 수는 그 전에 다뤘다. 격리한 레코드의 쪽·번호는 받은 자리다.
     */
    Page stepRecords(List<StepRow> rows) {
        List<Record> out = new ArrayList<>();
        List<Bad> bad = new ArrayList<>();
        for (StepRow r : rows) {
            boolean counted = false;
            try {
                count(r.node());
                counted = true;
                out.add(record(r.node(), r.values()));
            } catch (Unfit e) {
                bad.add(new Bad(r.page(), r.no(), e.column, e.getMessage(), r.node().toString(),
                        keyOf(r.node(), r.values(), counted)));
            }
        }
        return new Page(out, bad, 0, 0);
    }

    private boolean holds(JsonNode r) {
        return holds(rowFilter, r, "행 조건");
    }

    private boolean holds(RecordExpression filter, JsonNode r, String what) {
        try {
            return filter.holds(r, blankAsNull);
        } catch (RecordExpression.Unevaluable e) {
            throw new Unfit(ROW_FILTER, what + "을(를) 평가할 수 없습니다: " + e.getMessage());
        }
    }

    // 격리한 레코드의 key — 다른 칸이 맞지 않아도 key 는 읽힐 수 있다. counted 가 false 면 순번이 앞 레코드의 것이라 OCCURRENCE 를
    // 쓰는 key 는 읽지 않는다.
    private Object[] keyOf(JsonNode r, Map<String, String> sliceValues, boolean counted) {
        Object[] key = new Object[columns.size()];
        for (int i = 0; i < key.length; i++) {
            Column c = columns.get(i);
            if (!required.contains(c.name())) continue;
            RecordExpression e = expressions.get(c);
            if (!counted && e != null && e.counts()) return null;
            try {
                key[i] = values(List.of(c), r, sliceValues, new Adjusted())[0];
            } catch (Unfit u) {
                return null;
            }
        }
        return key;
    }

    private void count(JsonNode r) {
        // 행 조건을 지난 레코드는 모두 순번을 쓴다 — 아래에서 어느 칸이 격리해도 같은 내용의 다음 레코드 순번이 밀리지 않는다.
        for (Column c : columns) {
            RecordExpression e = expressions.get(c);
            if (e == null || !e.counts()) continue;
            try {
                e.count(r, blankAsNull, occurrences);
            } catch (RecordExpression.Unevaluable u) {
                throw new Unfit(c.name(), "'" + c.name() + "' 의 식을 평가할 수 없습니다: " + u.getMessage());
            }
        }
    }

    /** {@link #count} 를 먼저 부른 레코드만 받는다. */
    private Record record(JsonNode r, Map<String, String> sliceValues) {
        Adjusted adjusted = new Adjusted();
        Object[] values = values(columns, r, sliceValues, adjusted);
        List<ChildRow> childRows = new ArrayList<>();
        for (int i = 0; i < children.size(); i++) {
            if (children.get(i).parent() == -1) addChildRows(i, r, new int[0], childRows, adjusted);
        }
        return new Record(values, childRows, adjusted.rounded, adjusted.nulledOut);
    }

    private void addChildRows(int child, JsonNode parent, int[] positions, List<ChildRow> out, Adjusted adjusted) {
        ChildSpec spec = children.get(child);
        RecordExpression filter = childFilters.get(spec);
        Set<List<Object>> seen = spec.distinct() ? new HashSet<>() : null;
        for (Element e : elements(spec, parent)) {
            if (filter != null && !holds(filter, e.node(), "자식 테이블 " + spec.table() + " 의 행 조건")) continue;
            Adjusted row = new Adjusted();
            Object[] values = values(spec.columns(), e.node(), null, row);
            // 격리하지 않고 하나만 남긴다 — 같은 값의 행은 부모에 대해 같은 말을 두 번 하는 것이다.
            if (seen != null && !seen.add(Arrays.asList(values))) continue;
            // 버린 행이 바꾼 값은 실리지 않으니 레코드의 넘침 수에 넣지 않는다.
            adjusted.rounded |= row.rounded;
            adjusted.nulledOut |= row.nulledOut;
            int[] at = Arrays.copyOf(positions, positions.length + 1);
            at[positions.length] = e.position();
            out.add(new ChildRow(child, at, values));
            for (int g = child + 1; g < children.size(); g++) {
                if (children.get(g).parent() == child) addChildRows(g, e.node(), at, out, adjusted);
            }
        }
    }

    // 자식의 칸이 읽는 것 — 행의 자리와 그 행을 읽는 레코드. 배열은 원소를, unpivot·explode 는 부모 레코드에 행마다의 field 를 얹은 복사를 준다.
    private record Element(int position, JsonNode node) {
    }

    private List<Element> elements(ChildSpec spec, JsonNode parent) {
        if (!spec.unpivot().isEmpty()) return unpivotElements(spec, parent);
        if (spec.explode() != null) return explodeElements(spec, parent);
        JsonNode array = at(parent, spec.path());
        if (array == null || array.isNull()) return List.of();
        if (!array.isArray()) {
            throw new Unfit(spec.path(), "'" + spec.path() + "' 이(가) 배열이 아닙니다");
        }
        List<Element> out = new ArrayList<>(array.size());
        for (int i = 0; i < array.size(); i++) out.add(new Element(i, array.get(i)));
        return out;
    }

    private List<Element> unpivotElements(ChildSpec spec, JsonNode parent) {
        List<Element> out = new ArrayList<>();
        List<UnpivotItem> items = spec.unpivot();
        for (int i = 0; i < items.size(); i++) {
            UnpivotItem item = items.get(i);
            JsonNode value = at(parent, item.path());
            ObjectNode row = withParent(spec, parent);
            row.put(NAME, item.name());
            row.set(VALUE, value == null ? NullNode.getInstance() : value);
            row.set(INDEX, IntNode.valueOf(i + 1));
            out.add(new Element(i, row));
        }
        return out;
    }

    private List<Element> explodeElements(ChildSpec spec, JsonNode parent) {
        Explode explode = spec.explode();
        JsonNode text = at(parent, explode.path());
        if (text == null || text.isNull()) return List.of();
        if (text.isContainerNode()) {
            throw new Unfit(explode.path(), "'" + explode.path() + "' 이(가) 글 하나가 아니라 객체나 배열입니다");
        }
        List<Element> out = new ArrayList<>();
        String[] pieces = text.asText().split(Pattern.quote(explode.separator()), -1);
        for (int i = 0; i < pieces.length; i++) {
            String piece = pieces[i].strip();
            if (piece.isEmpty()) continue;
            ObjectNode row = withParent(spec, parent);
            row.put(PIECE, piece);
            row.set(INDEX, IntNode.valueOf(i + 1));
            out.add(new Element(i, row));
        }
        return out;
    }

    private static ObjectNode withParent(ChildSpec spec, JsonNode parent) {
        if (!(parent instanceof ObjectNode object)) {
            throw new Unfit(spec.table(), "자식 테이블 '" + spec.table() + "' 은(는) 객체가 아닌 레코드에서 행을 만들 수 없습니다");
        }
        ObjectNode row = JsonNodeFactory.instance.objectNode();
        row.setAll(object);
        return row;
    }

    private static JsonNode sliceValueNode(Map<String, String> sliceValues, Column c) {
        String v = sliceValues.get(c.sliceValueRef());
        return v == null ? NullNode.getInstance() : TextNode.valueOf(v);
    }

    /** @param sliceValues 최상위 레코드면 값 조각의 값들(값 조각이 아니면 비었다), 자식 레코드면 null */
    private Object[] values(List<Column> cols, JsonNode record, Map<String, String> sliceValues, Adjusted adjusted) {
        boolean root = sliceValues != null;
        Object[] row = new Object[cols.size()];
        for (int i = 0; i < cols.size(); i++) {
            Column c = cols.get(i);
            JsonNode v = root && c.carriesSliceValue() ? sliceValueNode(sliceValues, c) : read(c, record);
            Object converted;
            try {
                converted = convert(c, v, adjusted);
            } catch (RuntimeException e) {
                // 사유는 ReadPipelines 로 agent 에게 가고 at-rest 키 없이 남는다 — 값도, 값을 옮겨 적는 JDK 예외 문장
                // (NumberFormatException·DateTimeParseException)도 넣지 않는다. 원문은 격리한 레코드 곁에만 있다(DP-I6).
                String why = e instanceof Unconvertible ? ": " + e.getMessage() : "";
                throw new Unfit(c.name(), "'" + c.name() + "' 값을 " + SourceShape.typeName(c) + " 로 실을 수 없습니다" + why);
            }
            if (converted == null && root && required.contains(c.name())) {
                throw new Unfit(c.name(), "key·cursor 칸 '" + c.name() + "' 에 값이 없습니다");
            }
            row[i] = c.handlingOrLoad() == ColumnHandling.ENCRYPTED ? textOf(converted) : converted;
        }
        return row;
    }

    private JsonNode read(Column c, JsonNode record) {
        RecordExpression e = expressions.get(c);
        if (e != null) {
            try {
                return e.value(record, blankAsNull, occurrences);
            } catch (RecordExpression.Unevaluable u) {
                throw new Unfit(c.name(), "'" + c.name() + "' 의 식을 평가할 수 없습니다: " + u.getMessage());
            }
        }
        JsonNode v = at(record, c.pathOrName());
        return blankAsNull && v != null && v.isTextual() && v.asText().isBlank() ? NullNode.getInstance() : v;
    }

    /** 응답에서 레코드 배열을 꺼낸다 — 쪽 넘김이 건수를 셀 때도 쓴다. 경로가 없으면 실패다(DP-I7). */
    public static JsonNode recordsOf(JsonNode root, String path, int page) {
        if (path == null || path.isBlank()) return root;
        JsonNode node = at(root, path);
        if (node == null) {
            throw new PipelineRunFailure("응답 " + page + "쪽에 레코드 경로 '" + path + "' 가 없습니다.");
        }
        return node;
    }

    /** 점 경로를 따라간다. 배열 칸은 숫자로 고른다. 없으면 null. */
    public static JsonNode at(JsonNode root, String path) {
        JsonNode node = root;
        for (String part : path.split("\\.")) {
            if (node == null) return null;
            if (node.isArray() && part.chars().allMatch(Character::isDigit)) {
                node = node.get(Integer.parseInt(part));
            } else {
                node = node.get(part);
            }
        }
        return node == null || node.isMissingNode() ? null : node;
    }

    private static JsonNode parse(ObjectReader json, String text, int page) {
        try {
            return json.readTree(text);
        } catch (IOException e) {
            throw new PipelineRunFailure("응답 " + page + "쪽이 JSON 이 아닙니다: " + e.getMessage());
        }
    }

    /** 칸 type 으로 바꾼 값의 글 모양 — cursor 의 저장 값과 암호화에 넘기는 값이 이것이다. 시각은 초가 0 이어도 초까지 적는다. */
    public static String textOf(Object v) {
        if (v == null) return null;
        if (v instanceof BigDecimal d) return d.toPlainString();
        // LocalDateTime.toString 은 초가 0 이면 초를 빼 원천·대상이 다른 시각으로 읽을 수 있다.
        if (v instanceof LocalDateTime t) return DateTimeFormatter.ISO_LOCAL_DATE_TIME.format(t);
        return String.valueOf(v);
    }

    static Object convert(Column c, JsonNode v) {
        return convert(c, v, new Adjusted());
    }

    static Object convert(Column c, JsonNode v, Adjusted adjusted) {
        if (v == null || v.isNull()) return null;
        if (v.isContainerNode()) {
            throw new Unconvertible("값이 하나가 아니라 객체나 배열입니다");
        }
        String text = v.asText();
        if (c.type() != NeutralType.TEXT && text.isBlank()) {
            return null;
        }
        return switch (c.type()) {
            case TEXT -> {
                int max = c.length() == null ? 255 : c.length();
                if (text.codePointCount(0, text.length()) > max) {
                    throw new Unconvertible(max + "자보다 깁니다");
                }
                yield text;
            }
            // 64비트를 넘는 정수 노드를 asLong 으로 읽으면 하위 비트만 남아 다른 값이 실린다 — 범위를 먼저 본다.
            case INTEGER -> {
                if (!v.isIntegralNumber()) yield Integer.parseInt(text.trim());
                if (!v.canConvertToInt()) throw new Unconvertible("INTEGER 의 범위를 넘습니다");
                yield v.asInt();
            }
            case BIGINT -> {
                if (!v.isIntegralNumber()) yield Long.parseLong(text.trim());
                if (!v.canConvertToLong()) throw new Unconvertible("BIGINT 의 범위를 넘습니다");
                yield v.asLong();
            }
            case DECIMAL -> {
                BigDecimal d = v.isNumber() ? v.decimalValue() : new BigDecimal(text.trim());
                int p = c.precision() == null ? 18 : c.precision();
                int s = c.scale() == null ? 0 : c.scale();
                // 넘침 정책을 고르지 않은 칸은 자릿수를 넘는 소수를 반올림하지 않는다 — 버린 자리는 아무도 모르게 사라진다(DP-I26).
                if (d.stripTrailingZeros().scale() > s) {
                    NumberOverflow overflow = c.overflowOrQuarantine();
                    if (overflow == NumberOverflow.QUARANTINE) {
                        throw new Unconvertible("소수 자릿수 " + s + " 을(를) 넘습니다");
                    }
                    if (overflow == NumberOverflow.ROUND_OR_NULL) {
                        if (c.overflowFloor() == null) throw new Unconvertible("넘침 정책의 한계가 없습니다");
                        if (d.abs().compareTo(c.overflowFloor()) < 0) {
                            // 한계가 칸의 정수 자릿수보다 클 수 있다 — 정수 자릿수가 넘친 값은 NULL 로 두지 않고 격리한다.
                            if (d.precision() - d.scale() > p - s) {
                                throw new Unconvertible("DECIMAL(" + p + "," + s + ") 의 자릿수를 넘습니다");
                            }
                            adjusted.nulledOut = true;
                            yield null;
                        }
                    }
                    d = d.setScale(s, RoundingMode.HALF_UP);
                    adjusted.rounded = true;
                }
                BigDecimal scaled = d.setScale(s, RoundingMode.UNNECESSARY);
                if (scaled.precision() - scaled.scale() > p - s) {
                    throw new Unconvertible("DECIMAL(" + p + "," + s + ") 의 자릿수를 넘습니다");
                }
                yield scaled;
            }
            case DOUBLE -> v.isNumber() ? v.asDouble() : Double.parseDouble(text.trim());
            case BOOLEAN -> {
                if (v.isBoolean()) yield v.asBoolean();
                yield switch (text.trim().toLowerCase(Locale.ROOT)) {
                    case "true", "1", "y" -> true;
                    case "false", "0", "n" -> false;
                    default -> throw new Unconvertible("참·거짓 값이 아닙니다");
                };
            }
            case DATE, TIMESTAMP -> {
                try {
                    yield c.type() == NeutralType.DATE ? parseDate(text.trim(), c.format())
                            : parseTimestamp(text.trim(), c.format());
                } catch (DateTimeParseException e) {
                    throw new Unconvertible("형식 '" + (c.format() == null || c.format().isBlank() ? "ISO" : c.format())
                            + "' 에 맞지 않습니다");
                }
            }
        };
    }

    /** 글을 칸 type 의 값으로 — cursor 를 견줄 때 쓴다. 바꿀 수 없으면 null. */
    static Object convertText(Column c, String text) {
        if (text == null) return null;
        Column relaxed = c.type() == NeutralType.TEXT ? c.withType(NeutralType.TEXT, Integer.MAX_VALUE, null, null) : c;
        try {
            return convert(relaxed, TextNode.valueOf(text));
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static LocalDate parseDate(String text, String format) {
        if (format != null && !format.isBlank()) return LocalDate.parse(text, strict(format));
        try {
            return LocalDate.parse(text);
        } catch (DateTimeParseException e) {
            return LocalDate.parse(text, BASIC_DATE);
        }
    }

    private static LocalDateTime parseTimestamp(String text, String format) {
        if (format != null && !format.isBlank()) return LocalDateTime.parse(text, strict(format));
        try {
            return LocalDateTime.parse(text.replace(' ', 'T'));
        } catch (DateTimeParseException e) {
            return LocalDateTime.parse(text, BASIC_TIMESTAMP);
        }
    }

    // ofPattern 의 SMART 는 없는 날(2023-02-30)을 그 달 끝날로 바꿔 다른 날짜를 싣는다. STRICT 는 'yyyy'(연호 안의 해)를
    // 연호 없이 날짜로 풀지 않아 연호를 서기로 채운다.
    private static DateTimeFormatter strict(String pattern) {
        return strict(pattern, Locale.getDefault(Locale.Category.FORMAT));
    }

    static DateTimeFormatter strict(String pattern, Locale locale) {
        return new DateTimeFormatterBuilder().appendPattern(pattern).parseDefaulting(ChronoField.ERA, 1)
                .toFormatter(locale).withResolverStyle(ResolverStyle.STRICT);
    }

    // 값을 옮겨 적지 않은 사유 — 격리 사유에 그대로 붙여도 되는 것만 이것으로 던진다.
    private static final class Unconvertible extends IllegalArgumentException {
        Unconvertible(String reason) {
            super(reason);
        }
    }

    private static final class Unfit extends RuntimeException {
        final String column;

        Unfit(String column, String reason) {
            super(reason, null, false, false);
            this.column = column;
        }
    }
}
