package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.client.egress.EgressHttpClient;
import com.daquv.quvi.dto.pipeline.PipelineDefinition;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Child;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Column;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.ColumnHandling;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.HttpSource;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.NeutralType;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Stream;
import com.daquv.quvi.dto.pipeline.PipelinePreviewView;
import com.daquv.quvi.dto.pipeline.PipelineSaveRequest;
import com.daquv.quvi.dto.pipeline.PipelineSourceKind;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.MaskFormat;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.exception.agent.AgentExceptions;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.SqlReadOnlyGuard;
import com.daquv.quvi.util.ProductZone;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * preview(DP-C4) — 친 그대로의 정의로 Stream 하나의 한 쪽만 받아, 레코드 몇 개와 찾은 모양을 돌려준다. 싣지도 남기지도 적지도 않는다
 * (Audit Log 줄은 부르는 쪽 몫이다). 싣지 않거나 암호화해 싣는 칸의 값은 가린다(DP-I16).
 */
@Component
@RequiredArgsConstructor
public class PipelinePreview {

    static final int SAMPLE = 20;
    static final String ARRAY = "[].";

    private final EgressHttpClient http;
    private final DbSourceFetcher dbFetcher;
    private final DbSourceRepository dbSources;
    private final PhysicalSqlGateway gateway;
    private final ObjectMapper json;

    @Value("${quvi.pipeline.http-timeout-ms:60000}")
    private long httpTimeoutMs = 60000;
    @Value("${quvi.pipeline.decoded-max-bytes:268435456}")
    private long decodedMaxBytes = RecordDecoder.DEFAULT_MAX_BYTES;

    private StoredSources storedSources;

    @Autowired
    void setStoredSources(StoredSources storedSources) {
        this.storedSources = storedSources;
    }

    // 첫 쪽을 받은 뒤 받기를 끊는다 — 남은 쪽을 부르지 않는다.
    private static final class OnePage extends RuntimeException {
        OnePage() {
            super(null, null, false, false);
        }
    }

    /**
     * @param r        정의 — 부르는 쪽이 이름을 맞춘 것
     * @param key      HTTP 원천의 key — 친 것이나 저장된 것, 없으면 null
     * @param identity DB 원천의 문장을 부르는 사람(누른 System Admin)
     */
    public PipelinePreviewView preview(PipelineSaveRequest r, String streamTable, String key, String identity) {
        return preview(r, null, streamTable, key, identity);
    }

    /** @param pipelineId 올린 파일을 읽을 Pipeline — 저장하지 않은 정의면 null */
    public PipelinePreviewView preview(PipelineSaveRequest r, Long pipelineId, String streamTable, String key,
                                       String identity) {
        PipelineDefinition def = r.definition();
        if (def == null || def.streamsOrEmpty().isEmpty()) refuse("Stream 이 하나도 없습니다.");
        Stream s = streamTable == null ? def.streamsOrEmpty().get(0) : def.streamsOrEmpty().stream()
                .filter(x -> streamTable.equalsIgnoreCase(x.table())).findFirst()
                .orElseThrow(() -> new BusinessException(ExceptionMessage.INVALID_INPUT, "Stream " + streamTable + " 이(가) 정의에 없습니다."));
        boolean fromHttp = r.sourceKind() != PipelineSourceKind.DB;
        LocalDate today = LocalDate.now(ProductZone.ZONE);
        Column cursorColumn = s.hasCursor() ? s.columnsOrEmpty().stream()
                .filter(c -> s.cursorColumn().equalsIgnoreCase(c.name())).findFirst().orElse(null) : null;
        String[] first = {null};
        List<ColumnHeader> resultColumns = new ArrayList<>();
        HttpSourceFetcher.PageSink sink = new HttpSourceFetcher.PageSink() {
            @Override
            public void page(int page, String body) {
                first[0] = body;
                throw new OnePage();
            }

            @Override
            public void resultColumns(List<ColumnHeader> columns) {
                resultColumns.addAll(columns);
            }
        };
        String recordsPath = null;
        try {
            RunVariables whole = cursorColumn == null ? new RunVariables(today, blankToNull(s.cursorInitial()))
                    : PipelineCursorStore.carry(new RunVariables(today, null), cursorColumn,
                    PipelineCursorStore.normalized(cursorColumn, blankToNull(s.cursorInitial())));
            // 조각으로 나눠 받는 Stream 은 첫 조각의 첫 쪽을 본다 — 조각 변수가 빈 채로 부르면 실제 실행이 부르지 않는 주소다.
            RunVariables vars = PipelineRunner.firstSlice(s, whole);
            if (r.sourceKind() == PipelineSourceKind.FILE) {
                if (pipelineId == null) refuse("올린 파일은 저장한 Pipeline 에만 있습니다 — 먼저 저장한 뒤 파일을 올리세요.");
                if (s.file() == null) refuse("Stream " + s.table() + " 에 올린 파일을 연결하세요.");
                recordsPath = PipelineStreams.recordsPath(r.sourceKind(), null, s);
                storedSources.fetchFile(pipelineId, s.file(), sink);
            } else if (r.sourceKind() == PipelineSourceKind.TABLE) {
                if (s.constants() == null) refuse("Stream " + s.table() + " 에 값 표가 없습니다.");
                storedSources.fetchConstants(s.constants(), sink);
            } else if (fromHttp) {
                if (def.http() == null) refuse("HTTP 원천이 비었습니다.");
                HttpSource src = PipelineStreams.http(def.http(), s);
                recordsPath = src.recordsPath();
                new HttpSourceFetcher(http, json, Thread::sleep, 1, httpTimeoutMs, 0)
                        .decodedMaxBytes(decodedMaxBytes).fetch(src, key, vars, sink);
            } else {
                if (def.db() == null || def.db().dbSourceId() == null) refuse("DB 원천의 DB Source 를 정하세요.");
                DbSource source = dbSources.findById(def.db().dbSourceId())
                        .orElseThrow(() -> new BusinessException(ExceptionMessage.INVALID_INPUT, "DB 원천의 DB Source 가 없습니다."));
                String statement = PipelineStreams.statement(def, s);
                if (statement == null || statement.isBlank()) refuse("DB 원천의 문장이 비었습니다.");
                SqlReadOnlyGuard.Verdict verdict = gateway.verdictFor(statement.replaceAll("\\$\\{[^}]*}", "NULL"), source);
                if (!verdict.passed()) refuse("DB 원천의 문장이 읽기 전용이 아닙니다: " + verdict.reason());
                dbFetcher.fetch(source, statement, vars, identity, 0L, sink);
            }
        } catch (OnePage stop) {
            // 한 쪽을 받았다.
        } catch (PipelineRunFailure e) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "원천에서 받지 못했습니다: " + e.getMessage());
        } catch (RuntimeException e) {
            // DB 원천의 흘려 읽기는 끊은 예외를 제 것으로 싸서 던진다 — 첫 쪽을 받았으면 그것이 끊음이다.
            if (first[0] == null) {
                // 거절(4xx — DB 가 친 문장을 거부한 것 포함)만 그 문장을 낸다. 그 밖은 driver·pool·코드의 원문(내부 주소, 클래스
                // 이름)이라 정해진 문구와 오류 ID 만 내고, 원문은 그 ID 를 실은 ERROR 줄에 남긴다 — 실행과 같은 갈래다.
                if (AgentExceptions.isWrittenForUser(e)) {
                    throw new BusinessException(ExceptionMessage.INVALID_INPUT, "원천에서 받지 못했습니다: "
                            + AgentExceptions.userMessage(e, null));
                }
                throw new BusinessException(ExceptionMessage.PIPELINE_PREVIEW_FAILED, e.getMessage(), e);
            }
        }
        List<JsonNode> records;
        try {
            records = first[0] == null ? List.of() : RecordTransformer.recordNodes(json, first[0], 1, fromHttp, recordsPath);
        } catch (PipelineRunFailure e) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, e.getMessage());
        }
        List<String> masked = sensitivePaths(s, r.sourceKind() == PipelineSourceKind.DB);
        List<String> sample = new ArrayList<>();
        for (int i = 0; i < records.size() && i < SAMPLE; i++) {
            sample.add(maskPaths(json, records.get(i).toString(), masked));
        }
        Shape shape = new Shape(resultColumns);
        for (JsonNode rec : records) shape.walk(rec, "", null);
        return new PipelinePreviewView(s.table(), records.size(), sample, shape.fields(), new ArrayList<>(shape.arrays));
    }

    /**
     * 싣지 않거나 암호화해 싣는 칸의 경로 — 자식 테이블의 칸은 그 배열 경로 뒤에 {@code [].} 로 잇는다.
     *
     * @param dbRows DB 원천의 레코드인가 — field 이름이 소문자라 식의 경로도 소문자로 읽는다({@link RecordTransformer} 와 같다)
     */
    static List<String> sensitivePaths(Stream s, boolean dbRows) {
        List<String> out = new ArrayList<>();
        sensitivePaths(null, s.columnsOrEmpty(), s.childrenOrEmpty(), "", dbRows, out);
        return out;
    }

    // unpivot·explode 자식은 부모 레코드를 읽으니 접두가 늘지 않고, 그 자식의 칸이 읽는 {@code _value}·{@code _piece} 는 부모의 경로로 되돌린다.
    private static void sensitivePaths(Child at, List<Column> columns, List<Child> children, String prefix,
                                       boolean dbRows, List<String> out) {
        for (Column c : columns) {
            if (c.handlingOrLoad() == ColumnHandling.LOAD) continue;
            // 식 칸은 그 식이 읽는 field 들을 감춘다.
            if (!c.computed()) {
                for (String path : ChildReads.expand(at, c.pathOrName())) out.add(prefix + path);
                continue;
            }
            try {
                for (String path : RecordExpression.parse(c.expression(), dbRows).paths()) {
                    for (String back : ChildReads.expand(at, path)) out.add(prefix + back);
                }
            } catch (RecordExpression.Invalid e) {
                // 저장 전 미리보기라 읽지 못하는 식일 수 있다 — 읽지 못한 식은 가릴 경로도 없고, 저장이 거른다.
            }
        }
        for (Child c : children) {
            if (c.fansOut()) {
                sensitivePaths(c, c.columnsOrEmpty(), c.childrenOrEmpty(), prefix, dbRows, out);
            } else if (c.path() != null) {
                sensitivePaths(c, c.columnsOrEmpty(), c.childrenOrEmpty(), prefix + c.path() + ARRAY, dbRows, out);
            }
        }
    }

    /** 레코드 JSON 에서 그 경로들의 값을 가린다({@code FULL}) — JSON 이 아니면 통째로 가린다. */
    static String maskPaths(ObjectMapper json, String raw, List<String> paths) {
        if (raw == null || paths.isEmpty()) return raw;
        JsonNode node;
        try {
            node = json.readTree(raw);
        } catch (JsonProcessingException e) {
            return MaskFormat.FULL.apply(raw);
        }
        if (!(node instanceof ObjectNode root)) return raw;
        for (String path : paths) mask(root, path.split(Pattern.quote(ARRAY)), 0);
        return root.toString();
    }

    // 자식 테이블의 칸은 레코드의 배열 원소 안에 있다 — "[]." 마다 그 배열의 원소 모두로 내려간다.
    private static void mask(JsonNode node, String[] segments, int at) {
        if (at < segments.length - 1) {
            JsonNode array = RecordTransformer.at(node, segments[at]);
            if (array != null && array.isArray()) {
                for (JsonNode element : array) mask(element, segments, at + 1);
            }
            return;
        }
        // 기록기가 칸을 읽는 길과 같게 걷는다 — 숫자 마디는 배열의 그 자리로 내려간다.
        String[] parts = segments[at].split("\\.");
        JsonNode parent = node;
        for (int i = 0; i < parts.length - 1 && parent != null; i++) parent = child(parent, parts[i]);
        String last = parts[parts.length - 1];
        JsonNode v = parent == null ? null : child(parent, last);
        if (v == null || v.isNull()) return;
        TextNode masked = TextNode.valueOf(MaskFormat.FULL.apply(v.asText()));
        if (parent instanceof ObjectNode o) {
            o.set(last, masked);
        } else if (parent instanceof ArrayNode a) {
            a.set(Integer.parseInt(last), masked);
        }
    }

    private static JsonNode child(JsonNode node, String part) {
        if (node.isArray()) {
            return part.length() < 10 && part.chars().allMatch(Character::isDigit) ? node.get(Integer.parseInt(part)) : null;
        }
        return node.get(part);
    }

    /** 레코드들을 걸으며 field 마다 값이 맞는 type 을 좁힌다. */
    static final class Shape {
        private final Map<String, Guess> guesses = new LinkedHashMap<>();
        private final Set<String> arrays = new LinkedHashSet<>();
        private final Map<String, ColumnHeader> resultColumns = new HashMap<>();

        /** @param resultColumns DB 원천의 결과가 칸마다 준 type — HTTP 원천이면 비었다 */
        Shape(List<ColumnHeader> resultColumns) {
            // 행은 결과 칸 이름을 소문자로 적는다(DbSourceFetcher).
            for (ColumnHeader h : resultColumns) {
                if (h != null && h.name() != null) this.resultColumns.put(h.name().toLowerCase(Locale.ROOT), h);
            }
        }

        void walk(JsonNode node, String prefix, String arrayPath) {
            if (!node.isObject()) return;
            Iterator<Map.Entry<String, JsonNode>> it = node.fields();
            while (it.hasNext()) {
                Map.Entry<String, JsonNode> e = it.next();
                String path = prefix.isEmpty() ? e.getKey() : prefix + "." + e.getKey();
                JsonNode v = e.getValue();
                if (v.isObject()) {
                    walk(v, path, arrayPath);
                } else if (v.isArray() && !v.isEmpty() && v.get(0).isObject()) {
                    String full = arrayPath == null ? path : arrayPath + "[]." + path;
                    arrays.add(full);
                    for (JsonNode el : v) walk(el, "", full);
                } else {
                    String key = (arrayPath == null ? "" : arrayPath + "[]|") + path;
                    ColumnHeader result = arrayPath == null ? resultColumns.get(path) : null;
                    guesses.computeIfAbsent(key, k -> new Guess(path, arrayPath, result)).see(v);
                }
            }
        }

        List<PipelinePreviewView.Field> fields() {
            List<PipelinePreviewView.Field> out = new ArrayList<>();
            for (Guess g : guesses.values()) out.add(g.field());
            return out;
        }
    }

    private static final class Guess {
        private final String path;
        private final String arrayPath;
        private final ColumnHeader result;
        private boolean any;
        private boolean bool = true;
        private boolean integral = true;
        private boolean decimal = true;
        private boolean date = true;
        private boolean timestamp = true;
        private boolean number = true;
        private long maxAbs;
        private int precision;
        private int scale;
        private int length;

        Guess(String path, String arrayPath, ColumnHeader result) {
            this.path = path;
            this.arrayPath = arrayPath;
            this.result = result;
        }

        void see(JsonNode v) {
            if (v == null || v.isNull()) return;
            any = true;
            String text = v.isValueNode() ? v.asText() : v.toString();
            length = Math.max(length, text.length());
            if (!v.isBoolean()) bool = false;
            if (v.isNumber()) {
                date = false;
                timestamp = false;
                if (v.isIntegralNumber()) {
                    maxAbs = Math.max(maxAbs, v.bigIntegerValue().abs().min(BigInteger.valueOf(Long.MAX_VALUE)).longValue());
                    if (v.bigIntegerValue().bitLength() > 63) integral = false;
                } else {
                    integral = false;
                    BigDecimal d = v.decimalValue().stripTrailingZeros();
                    if (d.scale() < 0) d = d.setScale(0);
                    precision = Math.max(precision, d.precision());
                    scale = Math.max(scale, d.scale());
                    if (d.precision() > 38) decimal = false;
                }
            } else {
                number = false;
                integral = false;
                decimal = false;
                if (!isDate(text)) date = false;
                if (!isTimestamp(text)) timestamp = false;
            }
        }

        PipelinePreviewView.Field field() {
            if (!any) return new PipelinePreviewView.Field(path, NeutralType.TEXT, 1, null, null, arrayPath);
            if (bool) return new PipelinePreviewView.Field(path, NeutralType.BOOLEAN, null, null, null, arrayPath);
            // 결과가 소수 자릿수를 준 DB 원천의 수 칸은 그 자릿수로 제안한다 — 받은 쪽의 값이 1000·1.5 뿐이어도 칸은 소수 둘째 자리까지
            // 담고, 모양 판정(DP-I14)은 그 결과 type 을 매핑이 담는지 본다(SourceShape#holds).
            if (number && result != null && result.type() == ColumnType.DECIMAL && result.scale() != null
                    && result.scale() > 0) {
                int s = Math.min(Math.max(scale, result.scale()), 38);
                int integer = Math.max(String.valueOf(maxAbs).length(), precision - scale);
                if (result.precision() != null && result.precision() > 0) {
                    integer = Math.max(integer, result.precision() - result.scale());
                }
                int p = Math.min(38, Math.max(integer + s, 1));
                return new PipelinePreviewView.Field(path, NeutralType.DECIMAL, null, p, Math.min(s, p), arrayPath);
            }
            if (number && integral) {
                return new PipelinePreviewView.Field(path, maxAbs <= Integer.MAX_VALUE ? NeutralType.INTEGER
                        : NeutralType.BIGINT, null, null, null, arrayPath);
            }
            if (number && decimal) {
                int s = Math.min(scale, 38);
                int p = Math.min(38, Math.max(precision, s + String.valueOf(maxAbs).length()));
                return new PipelinePreviewView.Field(path, NeutralType.DECIMAL, null, Math.max(p, 1), s, arrayPath);
            }
            if (number) return new PipelinePreviewView.Field(path, NeutralType.DOUBLE, null, null, null, arrayPath);
            if (date) return new PipelinePreviewView.Field(path, NeutralType.DATE, null, null, null, arrayPath);
            if (timestamp) return new PipelinePreviewView.Field(path, NeutralType.TIMESTAMP, null, null, null, arrayPath);
            return new PipelinePreviewView.Field(path, NeutralType.TEXT, Math.max(1, Math.min(length,
                    SourceShape.TEXT_MAX)), null, null, arrayPath);
        }

        private static boolean isDate(String s) {
            try {
                LocalDate.parse(s);
                return true;
            } catch (DateTimeParseException e) {
                return s.matches("(19|20)\\d{2}(0[1-9]|1[0-2])(0[1-9]|[12]\\d|3[01])");
            }
        }

        private static boolean isTimestamp(String s) {
            try {
                LocalDateTime.parse(s.replace(' ', 'T'));
                return true;
            } catch (DateTimeParseException e) {
                try {
                    OffsetDateTime.parse(s);
                    return true;
                } catch (DateTimeParseException e2) {
                    return false;
                }
            }
        }
    }

    private static void refuse(String reason) {
        throw new BusinessException(ExceptionMessage.INVALID_INPUT, reason);
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }
}
