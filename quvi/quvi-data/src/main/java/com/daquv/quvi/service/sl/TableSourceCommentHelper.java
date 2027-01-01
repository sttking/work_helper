package com.daquv.quvi.service.sl;

import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.service.TextStoreService;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.util.DefaultIndenter;
import com.fasterxml.jackson.core.util.DefaultPrettyPrinter;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectWriter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/**
 * semantic table 의 source comment — import-from-db 가 본 DB comment 원문(table 1개 + column 별).
 *
 * <p>칸의 <b>유무</b>가 "이 semantic table 은 추적 중인가"다. 칸이 있는데 column 항목이 없으면 그때 comment 가
 * 없었다는 뜻이고, 칸이 없으면 기준점이 아직 없다는 뜻이다 — 그래서 빈 comment 뿐인 semantic table 도 칸을 쓴다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TableSourceCommentHelper {

    static final String FIELD = "sourceComments";

    private final TextStoreService textStoreService;
    private final ObjectMapper objectMapper;

    /**
     * 계약: {@code columns} 의 키는 DB 표기 그대로이고 값은 공백을 뗀 비어 있지 않은 원문이다.
     * 대조는 {@link #columnComment} 로 한다 — 키를 직접 찾으면 대문자 카탈로그 DB 에서 어긋난다.
     */
    @JsonPropertyOrder({"table", "columns"})
    public record SourceComments(String table, Map<String, String> columns) {

        public SourceComments {
            table = normalize(table);
            Map<String, String> sorted = new TreeMap<>();
            if (columns != null) {
                columns.forEach((column, comment) -> {
                    String normalized = normalize(comment);
                    if (column != null && normalized != null) sorted.put(column, normalized);
                });
            }
            columns = sorted;
        }

        public String columnComment(String column) {
            if (column == null) return null;
            String wanted = column.toLowerCase(Locale.ROOT);
            for (Map.Entry<String, String> e : columns.entrySet()) {
                if (e.getKey().toLowerCase(Locale.ROOT).equals(wanted)) return e.getValue();
            }
            return null;
        }
    }

    /** 계약: 빈 comment 와 없는 comment 는 같은 값(null)이다 — 방언마다 둘 중 무엇을 주는지가 다르다. */
    public static String normalize(String comment) {
        if (comment == null) return null;
        String stripped = comment.strip();
        return stripped.isEmpty() ? null : stripped;
    }

    public Optional<SourceComments> read(Long versionId, Long tableId) {
        return parse(textStoreService.read(TextStoreEntityType.GRAPH_TABLE,
                SlTextStoreKey.of(versionId, tableId), FIELD), versionId, tableId);
    }

    public void write(Long versionId, Long tableId, SourceComments comments) {
        writeRaw(versionId, tableId, serialize(comments));
    }

    /** merge 가 diff 로 실어 온 본문을 그대로 쓴다 — {@link #serialize} 가 낸 값이다. */
    public void writeRaw(Long versionId, Long tableId, String body) {
        textStoreService.write(TextStoreEntityType.GRAPH_TABLE,
                SlTextStoreKey.of(versionId, tableId), FIELD, body);
    }

    public void populate(List<SemanticTable> tables) {
        if (tables.isEmpty()) return;
        List<String> keys = tables.stream().map(TableSourceCommentHelper::key).toList();
        Map<String, String> bodies = textStoreService.readBatch(TextStoreEntityType.GRAPH_TABLE, keys, FIELD);
        for (SemanticTable table : tables) {
            table.attachSourceComments(bodies.get(key(table)));
        }
    }

    public void delete(Long versionId, Long tableId) {
        textStoreService.deleteByEntityIds(TextStoreEntityType.GRAPH_TABLE,
                List.of(SlTextStoreKey.of(versionId, tableId)));
    }

    public void deleteAll(Long versionId, List<Long> tableIds) {
        if (tableIds.isEmpty()) return;
        textStoreService.deleteByEntityIds(TextStoreEntityType.GRAPH_TABLE,
                tableIds.stream().map(id -> SlTextStoreKey.of(versionId, id)).toList());
    }

    private String serialize(SourceComments comments) {
        try {
            return writer().writeValueAsString(comments);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("source comment 직렬화 실패", e);
        }
    }

    // 본문이 그대로 version diff 의 필드 값이 된다 — column 당 한 줄이어야 리뷰어가 줄 단위로 읽고,
    // 줄바꿈이 OS 를 타면 같은 내용이 배포마다 다른 값으로 비교된다.
    private ObjectWriter writer() {
        DefaultPrettyPrinter printer = new DefaultPrettyPrinter();
        printer.indentObjectsWith(new DefaultIndenter("  ", "\n"));
        return objectMapper.writer(printer);
    }

    // 읽지 못한 칸은 "추적 없음"으로 읽는다 — 다음 import 가 기준점을 다시 세운다.
    private Optional<SourceComments> parse(String body, Long versionId, Long tableId) {
        if (body == null || body.isBlank()) return Optional.empty();
        try {
            return Optional.of(objectMapper.readValue(body, SourceComments.class));
        } catch (JsonProcessingException e) {
            log.warn("source comment 를 읽지 못했다: versionId={}, tableId={}: {}", versionId, tableId, e.getMessage());
            return Optional.empty();
        }
    }

    private static String key(SemanticTable table) {
        return SlTextStoreKey.of(table.getVersionId(), table.getTableId());
    }
}
