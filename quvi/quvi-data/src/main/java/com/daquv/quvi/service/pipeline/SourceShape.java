package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineDefinition.Child;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Column;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.NeutralType;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.NumberOverflow;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.SchemaChangePolicy;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Stream;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 한 실행이 받은 레코드의 모양을 저장된 매핑과 견준다(DP-I14) — 매핑에 없는 field, 값이 모두 칸 type 에 맞지 않거나 DB 원천의
 * 결과가 칸 type 이 담지 못하는 type 으로 주는 칸, 어느 레코드에도 없는 칸. 어떤 값은 맞고 어떤 값은 맞지 않으면 모양의 바뀜이
 * 아니라 나쁜 레코드다(DP-I7) — 그것은 변환이 격리한다.
 *
 * <p>칸 식은 type 을 잴 field 가 없다 — 칸 식과 행 조건이 읽는 경로는 매핑된 field 로 치고, 어느 레코드에도 없으면 매핑된 field 가
 * 사라진 것처럼 정책을 따른다. 식은 없는 경로를 NULL 로 읽어 조용히 다른 값을 내기 때문이다.
 */
public final class SourceShape {

    static final int TEXT_MAX = 4000;

    /** 판정 — {@code failure} 가 있으면 Stream 이 실패한다. {@code columns} 는 넓힌 것을 반영한 싣는 칸들이다. */
    public record Verdict(List<Column> columns, List<String> added, Map<String, Column> widened, String failure) {
    }

    private static final class Stat {
        long seen;
        long present;
        long failed;
        int maxLength;
        boolean allLong = true;
        boolean allDecimal = true;
        int maxScale;
        int maxIntegerDigits;
    }

    private final ObjectMapper json;
    private final List<Column> columns;
    private final MappedPaths mapped;
    private final boolean http;
    private final String recordsPath;
    private final Map<String, Stat> stats = new LinkedHashMap<>();
    private final Map<String, ColumnHeader> resultColumns = new HashMap<>();
    private final Set<String> added = new LinkedHashSet<>();
    // 행 조건이 읽는 경로 → 받은 레코드 중 그 경로가 있던 수.
    private final Map<String, long[]> filterReads = new LinkedHashMap<>();
    // 칸 식이 읽는 경로 → 그 경로가 있던 레코드 수.
    private final Map<String, long[]> referenced = new LinkedHashMap<>();
    // 칸과 칸 식이 읽는 경로 → 단계를 거치기 전의 레코드 중 그 경로가 있던 수. 레코드 간 변환이 있을 때만 재고, 단계가 더하는
    // field 는 뺀다.
    private final Map<String, long[]> beforeSteps = new LinkedHashMap<>();
    private long fetched;
    private long records;

    /**
     * @param columns       싣는 칸들 — 넓힌 것을 이미 반영한 type 이다
     * @param resultColumns DB 원천의 결과가 칸마다 준 type. HTTP 원천이거나 모르면 null
     */
    public SourceShape(ObjectMapper json, Stream stream, List<Column> columns, boolean http, String recordsPath,
                       List<ColumnHeader> resultColumns) {
        this(json, stream, columns, http, recordsPath, resultColumns, null);
    }

    /**
     * @param stepFields 레코드 간 변환이 있는 Stream 은 단계가 읽거나 더하는 field 의 경로 — 모양을 단계를 거친 레코드로 재니 이 경로들은
     *                   매핑된 field 로 친다
     */
    public SourceShape(ObjectMapper json, Stream stream, List<Column> columns, boolean http, String recordsPath,
                       List<ColumnHeader> resultColumns, Set<String> stepFields) {
        this.json = json;
        this.columns = columns;
        this.http = http;
        this.recordsPath = recordsPath;
        this.mapped = new MappedPaths(stream, !http, stepFields == null ? Set.of() : stepFields);
        if (stream.hasRowFilter()) {
            for (String path : RecordExpression.parse(stream.rowFilter(), !http).paths()) {
                filterReads.put(path, new long[1]);
            }
        }
        for (String path : expressionPaths(columns, !http)) {
            referenced.put(path, new long[1]);
        }
        // 값 조각의 값을 싣는 칸은 레코드에서 읽지 않는다 — 모양을 잴 것이 없다.
        for (Column c : columns) {
            if (!c.carriesSliceValue() && !c.computed()) stats.put(c.name(), new Stat());
        }
        if (!stream.recordStepsOrEmpty().isEmpty()) {
            Set<String> byStep = RecordStepChecks.addedBy(stream, !http);
            for (Column c : columns) {
                if (stats.containsKey(c.name())) beforeSteps.put(c.pathOrName(), new long[1]);
            }
            for (String path : referenced.keySet()) beforeSteps.put(path, new long[1]);
            beforeSteps.keySet().removeIf(path -> byStep.contains(firstSegment(path)));
        }
        // 행은 결과 칸 이름을 소문자로 적는다(DbSourceFetcher).
        if (resultColumns != null) {
            for (ColumnHeader h : resultColumns) {
                if (h != null && h.name() != null) this.resultColumns.put(h.name().toLowerCase(Locale.ROOT), h);
            }
        }
    }

    public void page(String body, int page) {
        List<JsonNode> nodes = RecordTransformer.recordNodes(json, body, page, http, recordsPath);
        nodes.forEach(this::fetched);
        records(nodes);
    }

    /**
     * 받은 그대로의 레코드 하나 — 행 조건이 읽는 경로는 여기서만 잰다. 그 경로가 사라지면 행 조건이 모든 레코드를 빼, 단계를 거친
     * 레코드로는 알 수 없다. 칸과 칸 식이 읽는 경로도 재어, 단계가 뺀 레코드에만 있던 field 를 사라진 것으로 보지 않는다. 레코드 간
     * 변환이 있는 Stream 은 행 조건을 걸기 전에 레코드마다 부른다.
     */
    public void fetched(JsonNode record) {
        fetched++;
        count(filterReads, record);
        count(beforeSteps, record);
    }

    /** UNION 이 더한 다른 Stream 의 레코드 하나 — 칸이 읽는 field 를 그 Stream 만 줄 수 있다. */
    public void united(JsonNode record) {
        count(beforeSteps, record);
    }

    private static void count(Map<String, long[]> reads, JsonNode record) {
        for (Map.Entry<String, long[]> e : reads.entrySet()) {
            if (RecordTransformer.at(record, e.getKey()) != null) e.getValue()[0]++;
        }
    }

    /** 레코드 간 변환이 남긴 레코드의 모양. */
    public void records(List<JsonNode> nodes) {
        for (JsonNode r : nodes) {
            records++;
            if (r.isObject()) mapped.unmapped(r, "", added);
            count(referenced, r);
            for (Column c : columns) {
                Stat s = stats.get(c.name());
                if (s == null) continue;
                JsonNode v = RecordTransformer.at(r, c.pathOrName());
                if (v == null) continue;
                s.seen++;
                if (v.isNull() || v.isContainerNode() || v.asText().isBlank() && c.type() != NeutralType.TEXT) continue;
                s.present++;
                observe(s, v.asText().trim());
                try {
                    RecordTransformer.convert(c, v);
                } catch (RuntimeException e) {
                    s.failed++;
                }
            }
        }
    }

    private static void observe(Stat s, String text) {
        s.maxLength = Math.max(s.maxLength, text.codePointCount(0, text.length()));
        try {
            Long.parseLong(text);
        } catch (NumberFormatException e) {
            s.allLong = false;
        }
        try {
            BigDecimal d = new BigDecimal(text);
            s.maxScale = Math.max(s.maxScale, Math.max(0, d.scale()));
            s.maxIntegerDigits = Math.max(s.maxIntegerDigits, d.precision() - d.scale());
        } catch (NumberFormatException e) {
            s.allDecimal = false;
        }
    }

    public Verdict verdict(SchemaChangePolicy policy) {
        List<String> added = new ArrayList<>(this.added);
        boolean stop = policy == SchemaChangePolicy.STOP;
        // 단계가 남긴 레코드가 없어도 본다.
        String missing = stop && fetched > 0 ? absent(filterReads) : null;
        if (missing == null && records == 0) {
            missing = stop && fetched > 0 ? absent(beforeSteps) : null;
            if (missing == null) return new Verdict(columns, added, Map.of(), null);
            for (Column c : columns) {
                if (stats.containsKey(c.name()) && missing.equals(c.pathOrName())) {
                    return new Verdict(columns, added, Map.of(), absentField(c));
                }
            }
        }
        if (missing == null && stop) {
            missing = referenced.entrySet().stream().filter(e -> e.getValue()[0] == 0 && !hadBeforeSteps(e.getKey()))
                    .map(Map.Entry::getKey).findFirst().orElse(null);
        }
        if (missing != null) {
            return new Verdict(columns, added, Map.of(), "칸 식·행 조건이 읽는 field '" + missing
                    + "' 이(가) 이번 실행의 어느 레코드에도 없습니다.");
        }
        List<Column> out = new ArrayList<>();
        Map<String, Column> widened = new LinkedHashMap<>();
        for (Column c : columns) {
            Stat s = stats.get(c.name());
            if (s == null) {
                out.add(c);
                continue;
            }
            if (s.seen == 0) {
                if (stop && !hadBeforeSteps(c.pathOrName())) {
                    return new Verdict(columns, added, Map.of(), absentField(c));
                }
                out.add(c);
                continue;
            }
            boolean allFail = s.present > 0 && s.failed == s.present;
            ColumnHeader result = resultColumns.get(firstSegment(c.pathOrName()).toLowerCase(Locale.ROOT));
            boolean otherType = result != null && !holds(c, result);
            if (allFail || otherType) {
                Column wider = policy != SchemaChangePolicy.WIDEN ? null : allFail ? widen(c, s) : widen(c, s, result);
                if (wider == null) {
                    return new Verdict(columns, added, Map.of(), allFail
                            ? "칸 '" + c.name() + "' 의 값이 모두 " + typeName(c) + " 에 맞지 않습니다 — 원천이 보낸 값은 "
                            + seenType(s) + " 입니다."
                            : "칸 '" + c.name() + "' 의 field '" + c.pathOrName() + "' 을(를) DB 원천의 결과가 "
                            + resultTypeName(result) + " 로 주어 " + typeName(c) + " 에 담지 못합니다.");
                }
                widened.put(c.name(), wider);
                out.add(wider);
                continue;
            }
            out.add(c);
        }
        return new Verdict(out, added, widened, null);
    }

    private boolean hadBeforeSteps(String path) {
        long[] had = beforeSteps.get(path);
        return had != null && had[0] > 0;
    }

    private static String absentField(Column c) {
        return "칸 '" + c.name() + "' 의 field '" + c.pathOrName() + "' 이(가) 이번 실행의 어느 레코드에도 없습니다.";
    }

    private static String absent(Map<String, long[]> reads) {
        for (Map.Entry<String, long[]> e : reads.entrySet()) {
            if (e.getValue()[0] == 0) return e.getKey();
        }
        return null;
    }

    // 둘을 다 담는 type — 더 긴 글, 더 넓은 수, 그도 안 되면 글. 담을 수 없으면 null.
    private static Column widen(Column c, Stat s) {
        int textLength = Math.max(255, Math.max(s.maxLength, c.length() == null ? 0 : c.length()));
        Column asText = textLength > TEXT_MAX ? null : c.withType(NeutralType.TEXT, textLength, null, null);
        return switch (c.type()) {
            case TEXT -> asText;
            case INTEGER, BIGINT, DECIMAL -> {
                if (s.allLong && c.type() == NeutralType.INTEGER) yield c.withType(NeutralType.BIGINT, null, null, null);
                if (s.allDecimal) {
                    int scale = Math.max(s.maxScale, c.scale() == null ? 0 : c.scale());
                    int integer = Math.max(s.maxIntegerDigits,
                            c.type() == NeutralType.DECIMAL ? precisionOf(c) - scaleOf(c) : 19);
                    if (integer + scale <= 38) yield c.withType(NeutralType.DECIMAL, null, integer + scale, scale);
                }
                yield asText;
            }
            default -> asText;
        };
    }

    // 결과의 type 을 칸 type 이 담는가 — 글 길이·정수 자릿수는 값이 판정하고, 소수 자릿수는 칸이 못 담으면 소수부가 나쁜 레코드가
    // 되므로 type 으로 본다(넘침 정책을 고른 칸은 소수부를 반올림하거나 NULL 로 두니 담는다). 날짜·참거짓 칸은 형식·y/n 으로 글과 수를 읽게 되어 있어 그 type 을 담는다. 모르는 type 은 보지 않는다.
    static boolean holds(Column c, ColumnHeader result) {
        ColumnType t = result.type();
        boolean integral = isIntegral(t) || t == ColumnType.DECIMAL && (result.scale() == null || result.scale() <= 0);
        boolean number = integral || t == ColumnType.DECIMAL || t == ColumnType.REAL || t == ColumnType.DOUBLE;
        boolean text = t == ColumnType.CHAR || t == ColumnType.VARCHAR || t == ColumnType.CLOB;
        boolean temporal = t == ColumnType.DATE || t == ColumnType.TIMESTAMP || t == ColumnType.TIMESTAMP_TZ;
        if (!number && !text && !temporal && t != ColumnType.BOOLEAN) return true;
        return switch (c.type()) {
            case TEXT -> true;
            case INTEGER, BIGINT -> integral;
            case DECIMAL -> integral || t == ColumnType.REAL || t == ColumnType.DOUBLE
                    || t == ColumnType.DECIMAL && (result.scale() <= scaleOf(c)
                    || c.overflowOrQuarantine() != NumberOverflow.QUARANTINE);
            case DOUBLE -> number;
            case BOOLEAN -> t == ColumnType.BOOLEAN || integral || text;
            case DATE, TIMESTAMP -> temporal || integral || text;
        };
    }

    // 결과의 type 이 칸 type 에 들지 않을 때 둘을 다 담는 type — 더 넓은 수, 그도 안 되면 글. 담을 수 없으면 null.
    private static Column widen(Column c, Stat s, ColumnHeader result) {
        int textLength = Math.max(255, Math.max(s.maxLength, c.length() == null ? 0 : c.length()));
        Column asText = textLength > TEXT_MAX ? null : c.withType(NeutralType.TEXT, textLength, null, null);
        ColumnType t = result.type();
        boolean numberColumn = c.type() == NeutralType.INTEGER || c.type() == NeutralType.BIGINT
                || c.type() == NeutralType.DECIMAL;
        if (numberColumn && t == ColumnType.DECIMAL && result.scale() != null && result.scale() > 0) {
            int scale = Math.max(Math.max(result.scale(), s.maxScale), scaleOf(c));
            int resultInteger = result.precision() == null ? 0 : result.precision() - result.scale();
            int integer = Math.max(Math.max(s.maxIntegerDigits, resultInteger),
                    c.type() == NeutralType.DECIMAL ? precisionOf(c) - scaleOf(c) : 19);
            if (integer + scale <= 38) return c.withType(NeutralType.DECIMAL, null, integer + scale, scale);
        }
        // int 는 double 에 그대로 든다 — bigint·decimal 은 들지 않아 글로 간다.
        if (c.type() == NeutralType.INTEGER && (t == ColumnType.REAL || t == ColumnType.DOUBLE)) {
            return c.withType(NeutralType.DOUBLE, null, null, null);
        }
        return asText;
    }

    private static boolean isIntegral(ColumnType t) {
        return switch (t) {
            case TINYINT, SMALLINT, INTEGER, BIGINT, HUGEINT, UTINYINT, USMALLINT, UINTEGER, UBIGINT, UHUGEINT -> true;
            default -> false;
        };
    }

    private static String resultTypeName(ColumnHeader h) {
        if (h.type() == ColumnType.DECIMAL && h.precision() != null && h.scale() != null) {
            return "DECIMAL(" + h.precision() + "," + h.scale() + ")";
        }
        return h.type().name();
    }

    private static int precisionOf(Column c) {
        return c.precision() == null ? 18 : c.precision();
    }

    private static int scaleOf(Column c) {
        return c.scale() == null ? 0 : c.scale();
    }

    static String typeName(Column c) {
        return switch (c.type()) {
            case TEXT -> "TEXT(" + (c.length() == null ? 255 : c.length()) + ")";
            case DECIMAL -> "DECIMAL(" + precisionOf(c) + "," + scaleOf(c) + ")";
            default -> c.type().name();
        };
    }

    private static String seenType(Stat s) {
        if (s.allLong) return "정수";
        if (s.allDecimal) return "소수";
        return "글(가장 긴 것 " + s.maxLength + "자)";
    }

    /** 앞선 실행이 더해진 것으로 남긴 경로 중 지금 저장된 매핑이 아직 읽지 않는 것. */
    static List<String> stillAdded(Stream stream, boolean dbRows, List<String> added) {
        if (added.isEmpty()) return added;
        MappedPaths mapped = new MappedPaths(stream, dbRows, RecordStepChecks.fieldsOf(stream, dbRows));
        return added.stream().filter(path -> !mapped.touches(path)).toList();
    }

    /**
     * 매핑이 레코드에서 읽는 경로들 — 배열 원소 안의 경로는 {@link PipelinePreview#sensitivePaths} 처럼 배열 경로 뒤에 {@code [].} 로
     * 잇는다. 격리한 레코드를 가릴 때 더해진 경로를 그 표기로 읽는다.
     */
    private static final class MappedPaths {
        private static final Pattern POSITION = Pattern.compile("\\.\\d+(?=\\.|$)");

        private final Set<String> reads = new HashSet<>();
        // 읽는 경로를 품은 객체·배열의 경로 — 그 안의 field 는 하나씩 견준다.
        private final Set<String> containers = new HashSet<>();

        MappedPaths(Stream stream, boolean dbRows, Set<String> stepFields) {
            for (Column c : stream.columnsOrEmpty()) {
                if (!c.computed()) read(c.pathOrName());
            }
            expressionPaths(stream.columnsOrEmpty(), dbRows).forEach(this::read);
            if (stream.hasRowFilter()) RecordExpression.parse(stream.rowFilter(), dbRows).paths().forEach(this::read);
            stepFields.forEach(this::read);
            children(null, stream.childrenOrEmpty(), "", dbRows);
        }

        // unpivot·explode 자식은 부모 레코드를 읽으니 접두가 늘지 않는다.
        private void children(Child parent, List<Child> children, String prefix, boolean dbRows) {
            for (Child c : children) {
                if (c.fansOut()) {
                    for (String path : ChildReads.reads(c, dbRows)) read(prefix + path);
                    children(c, c.childrenOrEmpty(), prefix, dbRows);
                    continue;
                }
                for (String array : ChildReads.expand(parent, c.path())) {
                    String element = prefix + array + PipelinePreview.ARRAY;
                    contain(element);
                    for (Column col : c.columnsOrEmpty()) {
                        if (!col.computed()) read(element + col.pathOrName());
                    }
                    expressionPaths(c.columnsOrEmpty(), dbRows).forEach(path -> read(element + path));
                    if (c.hasRowFilter()) {
                        RecordExpression.parse(c.rowFilter(), dbRows).paths().forEach(path -> read(element + path));
                    }
                    children(c, c.childrenOrEmpty(), element, dbRows);
                }
            }
        }

        private void read(String path) {
            reads.add(path);
            contain(path);
            // 배열의 한 자리를 읽는 칸(pays.0.card)은 다른 자리의 같은 field 도 아는 것으로 친다 — 아니면 배열이 길 때마다 자리 수만큼
            // 더해진 field 가 생긴다.
            String anywhere = POSITION.matcher(path).replaceAll("[]");
            if (!anywhere.equals(path)) {
                reads.add(anywhere);
                contain(anywhere);
            }
        }

        private void contain(String path) {
            for (int i = 1; i < path.length(); i++) {
                if (path.charAt(i) == '.' || path.charAt(i) == '[') containers.add(path.substring(0, i));
            }
        }

        /** 매핑이 읽지 않는 field 의 경로를 모은다 — 통째로 새것인 객체·배열은 그 경로 하나다. */
        void unmapped(JsonNode node, String path, Set<String> out) {
            if (node.isArray()) {
                for (JsonNode element : node) unmapped(element, path + "[]", out);
                return;
            }
            Iterator<Map.Entry<String, JsonNode>> it = node.fields();
            while (it.hasNext()) {
                Map.Entry<String, JsonNode> e = it.next();
                String field = path.isEmpty() ? e.getKey() : path + "." + e.getKey();
                if (reads.contains(field)) continue;
                if (containers.contains(field)) unmapped(e.getValue(), field, out);
                else out.add(field);
            }
        }

        /** 매핑이 이 경로나 그것을 품은 것, 또는 그 안의 것을 읽는가. */
        boolean touches(String path) {
            if (reads.contains(path) || containers.contains(path)) return true;
            for (int i = 1; i < path.length(); i++) {
                if ((path.charAt(i) == '.' || path.charAt(i) == '[') && reads.contains(path.substring(0, i))) return true;
            }
            return false;
        }
    }

    // 이 칸들의 식이 읽는 경로 — 이 칸들이 읽는 레코드(자식이면 배열 원소) 안의 경로다.
    private static Set<String> expressionPaths(List<Column> columns, boolean dbRows) {
        Set<String> out = new LinkedHashSet<>();
        for (Column c : columns) {
            if (c.computed()) out.addAll(RecordExpression.parse(c.expression(), dbRows).paths());
        }
        return out;
    }

    private static String firstSegment(String path) {
        if (path == null) return "";
        int dot = path.indexOf('.');
        return dot < 0 ? path : path.substring(0, dot);
    }
}
