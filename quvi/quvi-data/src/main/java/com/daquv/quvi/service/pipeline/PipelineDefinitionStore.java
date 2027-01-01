package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineDefinition;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Column;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.atrest.StoredValueCipher;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Pipeline 정의 본문, 실행 원본, 격리한 레코드 원문, Stream 의 모양 바뀜의 text_store 자리. 원본과 격리 원문은 싣지 않거나
 * 암호화해 싣는 칸의 값을 들고 있어 at-rest 키로 봉해 쓴다(DP-I6) — 봉하기 전에 쓰인 원본은 그대로 읽힌다.
 */
@Component
@RequiredArgsConstructor
public class PipelineDefinitionStore {

    static final String DEFINITION = "definition";
    static final String SHAPE = "changes";

    private final TextStoreService textStore;
    private final ObjectMapper json;
    private final StoredValueCipher cipher;

    /** Stream 하나에서 실행이 본 원천 모양의 바뀜 — 저장된 매핑에 없던 field 와, 넓힌 칸. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    public record ShapeChanges(List<String> added, Map<String, Column> widened) {

        public static ShapeChanges none() {
            return new ShapeChanges(List.of(), Map.of());
        }

        public List<String> addedOrEmpty() {
            return added == null ? List.of() : added;
        }

        public Map<String, Column> widenedOrEmpty() {
            return widened == null ? Map.of() : widened;
        }

        public boolean isEmpty() {
            return addedOrEmpty().isEmpty() && widenedOrEmpty().isEmpty();
        }

        ShapeChanges plus(List<String> moreAdded, Map<String, Column> moreWidened) {
            List<String> a = new ArrayList<>(addedOrEmpty());
            for (String f : moreAdded) {
                if (!a.contains(f)) a.add(f);
            }
            Map<String, Column> w = new LinkedHashMap<>(widenedOrEmpty());
            w.putAll(moreWidened);
            return new ShapeChanges(a, w);
        }
    }

    public PipelineDefinition read(Long pipelineId) {
        String body = textStore.read(TextStoreEntityType.PIPELINE, String.valueOf(pipelineId), DEFINITION);
        if (body == null || body.isBlank()) {
            return new PipelineDefinition(null, null, null);
        }
        try {
            return json.readValue(body, PipelineDefinition.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Pipeline " + pipelineId + " 의 정의를 읽을 수 없습니다", e);
        }
    }

    public void write(Long pipelineId, PipelineDefinition definition) {
        try {
            textStore.write(TextStoreEntityType.PIPELINE, String.valueOf(pipelineId), DEFINITION,
                    json.writeValueAsString(definition));
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("정의를 저장할 수 없습니다: " + e.getOriginalMessage(), e);
        }
    }

    public void delete(Long pipelineId) {
        textStore.deleteByEntity(TextStoreEntityType.PIPELINE, String.valueOf(pipelineId));
        textStore.deleteByEntityIdPrefix(TextStoreEntityType.PIPELINE_SHAPE, pipelineId + ":");
        textStore.deleteByEntityIdPrefix(TextStoreEntityType.PIPELINE_FILE, pipelineId + ":");
    }

    // ===== 원본 =====

    static String pageField(int page) {
        return String.format("p%05d", page);
    }

    static String rawEntity(Long runId, String streamTable) {
        return runId + ":" + streamTable;
    }

    public void writePage(Long runId, String streamTable, int page, String body) {
        textStore.write(TextStoreEntityType.PIPELINE_RAW, rawEntity(runId, streamTable), pageField(page),
                cipher.seal(body));
    }

    /** @return 원본 한 쪽. 없거나 열 수 없으면(at-rest 키가 바뀌었다) null */
    public String readPage(Long runId, String streamTable, int page) {
        return cipher.open(textStore.read(TextStoreEntityType.PIPELINE_RAW, rawEntity(runId, streamTable),
                pageField(page)));
    }

    static String pageValueField(int page) {
        return String.format("v%05d", page);
    }

    static String pageValuesField(int page) {
        return String.format("w%05d", page);
    }

    // 값은 정의에 적었거나 대상의 테이블에서 읽은 글이고 원천이 준 것이 아니라 봉하지 않는다. 이름 없는 값 하나뿐이면 그 글 그대로,
    // 이름 있는 값이 끼면 변수 이름을 키로 한 JSON 이다.
    public void writePageValues(Long runId, String streamTable, int page, Map<String, String> values) {
        if (values.size() == 1 && values.containsKey(PipelineDefinition.VALUE_REF)) {
            textStore.write(TextStoreEntityType.PIPELINE_RAW, rawEntity(runId, streamTable), pageValueField(page),
                    values.get(PipelineDefinition.VALUE_REF));
            return;
        }
        try {
            textStore.write(TextStoreEntityType.PIPELINE_RAW, rawEntity(runId, streamTable), pageValuesField(page),
                    json.writeValueAsString(values));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("값 조각의 값을 적지 못했습니다", e);
        }
    }

    /** @return 그 쪽을 받은 값 조각의 값들, 변수 이름별로. 값 조각이 아니었으면 비었다 */
    public Map<String, String> readPageValues(Long runId, String streamTable, int page) {
        String many = textStore.read(TextStoreEntityType.PIPELINE_RAW, rawEntity(runId, streamTable),
                pageValuesField(page));
        if (many != null) {
            try {
                return json.readValue(many, new TypeReference<Map<String, String>>() { });
            } catch (JsonProcessingException e) {
                throw new IllegalStateException("값 조각의 값을 읽지 못했습니다", e);
            }
        }
        String one = textStore.read(TextStoreEntityType.PIPELINE_RAW, rawEntity(runId, streamTable),
                pageValueField(page));
        return one == null ? Map.of() : Map.of(PipelineDefinition.VALUE_REF, one);
    }

    // 받기를 끝낸 조각의 표시 — 조각의 정체(앞 24자리)가 칸 이름이고, 값은 그 조각이 원본에 둔 쪽 번호들이다(DP-I28).
    static final String SLICE_MARK = "s";
    // 끝까지 받았으나 쪽이 없는 조각의 값 — text_store 는 빈 글을 행으로 남기지 않아, 비워 쓰면 받지 않은 조각과 갈리지 않는다.
    private static final String NO_PAGES = "-";

    static String sliceField(String sliceKey) {
        return SLICE_MARK + sliceKey.substring(0, Math.min(24, sliceKey.length()));
    }

    // 쪽 번호는 원천이 준 값이 아니라 봉하지 않는다.
    public void writeSliceDone(Long runId, String streamTable, String sliceKey, List<Integer> pages) {
        textStore.write(TextStoreEntityType.PIPELINE_RAW, rawEntity(runId, streamTable), sliceField(sliceKey),
                pages.isEmpty() ? NO_PAGES : pages.stream().map(String::valueOf).collect(Collectors.joining(",")));
    }

    /** @return 그 조각이 원본에 둔 쪽 번호들, 레코드 없이 끝난 조각이면 비었다. 그 실행이 그 조각을 끝까지 받지 않았으면 null */
    public List<Integer> readSliceDone(Long runId, String streamTable, String sliceKey) {
        String body = textStore.read(TextStoreEntityType.PIPELINE_RAW, rawEntity(runId, streamTable),
                sliceField(sliceKey));
        if (body == null || body.isBlank()) return null;
        if (NO_PAGES.equals(body)) return List.of();
        List<Integer> pages = new ArrayList<>();
        for (String n : body.split(",")) pages.add(Integer.parseInt(n.trim()));
        return pages;
    }

    /** @return 그 실행이 그 Stream 에서 끝까지 받은 조각이 하나라도 남아 있는가 */
    public boolean hasSliceMarks(Long runId, String streamTable) {
        return !textStore.fieldNamesWithPrefix(TextStoreEntityType.PIPELINE_RAW, rawEntity(runId, streamTable),
                SLICE_MARK).isEmpty();
    }

    public void deleteSliceMarks(Long runId, String streamTable) {
        textStore.deleteByFieldPrefix(TextStoreEntityType.PIPELINE_RAW, rawEntity(runId, streamTable), SLICE_MARK);
    }

    /** 그 실행의 표시 가운데 {@code sliceKeys} 의 조각 것만 지운다. */
    public void deleteSliceMarks(Long runId, String streamTable, Set<String> sliceKeys) {
        String entity = rawEntity(runId, streamTable);
        Set<String> fields = sliceKeys.stream().map(PipelineDefinitionStore::sliceField).collect(Collectors.toSet());
        for (String field : textStore.fieldNamesWithPrefix(TextStoreEntityType.PIPELINE_RAW, entity, SLICE_MARK)) {
            if (fields.contains(field)) textStore.deleteByField(TextStoreEntityType.PIPELINE_RAW, entity, field);
        }
    }

    static final String RESULT_COLUMNS = "columns";

    // type 은 원천이 준 값이 아니라 봉하지 않는다.
    public void writeResultColumns(Long runId, String streamTable, List<ColumnHeader> columns) {
        try {
            textStore.write(TextStoreEntityType.PIPELINE_RAW, rawEntity(runId, streamTable), RESULT_COLUMNS,
                    json.writeValueAsString(columns));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("DB 원천의 결과 칸을 적을 수 없습니다", e);
        }
    }

    /** @return DB 원천의 결과가 칸마다 준 type. HTTP 원천이었거나 이것을 적기 전의 원본이면 null */
    public List<ColumnHeader> readResultColumns(Long runId, String streamTable) {
        String body = textStore.read(TextStoreEntityType.PIPELINE_RAW, rawEntity(runId, streamTable), RESULT_COLUMNS);
        if (body == null || body.isBlank()) return null;
        try {
            return json.readValue(body, new TypeReference<List<ColumnHeader>>() {
            });
        } catch (JsonProcessingException e) {
            return null;
        }
    }

    /** 실행 하나의 원본과 격리 원문을 모두 지운다. */
    public void deleteRaw(Long runId) {
        textStore.deleteByEntityIdPrefix(TextStoreEntityType.PIPELINE_RAW, runId + ":");
        textStore.deleteByEntity(TextStoreEntityType.PIPELINE_QUARANTINE, String.valueOf(runId));
    }

    // ===== 격리 =====

    static String quarantineField(Long quarantineId) {
        return "q" + quarantineId;
    }

    public void writeQuarantined(Long runId, Long quarantineId, String record) {
        textStore.write(TextStoreEntityType.PIPELINE_QUARANTINE, String.valueOf(runId), quarantineField(quarantineId),
                cipher.seal(record));
    }

    public String readQuarantined(Long runId, Long quarantineId) {
        return cipher.open(textStore.read(TextStoreEntityType.PIPELINE_QUARANTINE, String.valueOf(runId),
                quarantineField(quarantineId)));
    }

    // ===== 모양 바뀜 =====

    private static String shapeEntity(Long pipelineId, String streamTable) {
        return pipelineId + ":" + streamTable;
    }

    public ShapeChanges readShape(Long pipelineId, String streamTable) {
        String body = textStore.read(TextStoreEntityType.PIPELINE_SHAPE, shapeEntity(pipelineId, streamTable), SHAPE);
        if (body == null || body.isBlank()) return ShapeChanges.none();
        try {
            return json.readValue(body, ShapeChanges.class);
        } catch (JsonProcessingException e) {
            return ShapeChanges.none();
        }
    }

    public void writeShape(Long pipelineId, String streamTable, ShapeChanges changes) {
        try {
            textStore.write(TextStoreEntityType.PIPELINE_SHAPE, shapeEntity(pipelineId, streamTable), SHAPE,
                    json.writeValueAsString(changes));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("모양 바뀜을 저장할 수 없습니다: " + e.getOriginalMessage(), e);
        }
    }

    public boolean atRestKeyPresent() {
        return cipher.keyPresent();
    }
}
