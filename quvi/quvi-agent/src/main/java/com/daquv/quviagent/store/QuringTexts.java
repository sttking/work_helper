package com.daquv.quviagent.store;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 긴 글 표({@code quring_text_store}). 글을 쓰면 그 칸의 옛 조각을 모두 바꾼다 — 쓰는 쪽은 한 칸에 하나뿐이다.
 *
 * <p>계약: 트랜잭션은 부르는 쪽이 연다. 글만 둔다 — 이진은 base64 로도 두지 않는다.
 */
final class QuringTexts {

    static final String WORKFLOW = "workflow";
    static final String NODE = "node";
    static final String GENERATION = "generation";
    static final String BODY = "body";
    static final String OUTPUT = "output";
    /** 한 LLM 호출의 입력 칸들({@code systemPrompt}·{@code messages}·{@code tools}·{@code toolChoice}) — 칸 이름이 그대로 field 다. */
    static final String CALL_BODY = "callBody";

    private static final int IN_CHUNK = 200;

    private final QuringTextStoreRepository repository;

    QuringTexts(QuringTextStoreRepository repository) {
        this.repository = repository;
    }

    void write(String entityType, String entityId, String field, String text) {
        repository.deleteField(entityType, entityId, field);
        List<String> pieces = TextPieces.split(text);
        for (int seq = 0; seq < pieces.size(); seq++) {
            repository.save(new QuringTextStore(entityType, entityId, field, seq, pieces.get(seq)));
        }
    }

    /** 칸마다 이은 글. 글이 없는 칸은 빠진다. */
    Map<String, String> readMany(String entityType, Collection<String> entityIds, String field) {
        Map<String, StringBuilder> joined = new LinkedHashMap<>();
        List<String> ids = new ArrayList<>(entityIds);
        for (int from = 0; from < ids.size(); from += IN_CHUNK) {
            List<String> chunk = ids.subList(from, Math.min(from + IN_CHUNK, ids.size()));
            for (QuringTextStore piece : repository.findPieces(entityType, chunk, field)) {
                joined.computeIfAbsent(piece.getEntityId(), k -> new StringBuilder()).append(piece.getContent());
            }
        }
        Map<String, String> out = new LinkedHashMap<>();
        joined.forEach((id, text) -> out.put(id, text.toString()));
        return out;
    }

    /** 칸마다 {@code 글 이름 → 이은 글}. 글이 없는 칸은 빠진다. */
    Map<String, Map<String, String>> readFields(String entityType, Collection<String> entityIds) {
        Map<String, Map<String, StringBuilder>> joined = new LinkedHashMap<>();
        List<String> ids = new ArrayList<>(entityIds);
        for (int from = 0; from < ids.size(); from += IN_CHUNK) {
            List<String> chunk = ids.subList(from, Math.min(from + IN_CHUNK, ids.size()));
            for (QuringTextStore piece : repository.findAllPieces(entityType, chunk)) {
                joined.computeIfAbsent(piece.getEntityId(), k -> new LinkedHashMap<>())
                        .computeIfAbsent(piece.getFieldName(), k -> new StringBuilder()).append(piece.getContent());
            }
        }
        Map<String, Map<String, String>> out = new LinkedHashMap<>();
        joined.forEach((id, fields) -> {
            Map<String, String> texts = new LinkedHashMap<>();
            fields.forEach((field, text) -> texts.put(field, text.toString()));
            out.put(id, texts);
        });
        return out;
    }

    List<String> entityIds(String entityType, String idPrefix) {
        return repository.findEntityIds(entityType, escapeLike(idPrefix) + "%");
    }

    /** 글자 그대로 찾는 LIKE 조각 — 받는 {@code LIKE} 에 {@code ESCAPE '!'} 를 붙여야 맞는다. */
    static String escapeLike(String text) {
        return text.replace("!", "!!").replace("%", "!%").replace("_", "!_");
    }

    void delete(String entityType, String entityId) {
        repository.deleteEntity(entityType, entityId);
    }

    /** 읽은 트랜잭션 안에서 이어 {@link #write} 해도 된다 — 조각을 entity 로 붙들지 않는다. */
    String read(String entityType, String entityId, String field) {
        List<String> pieces = repository.findContents(entityType, entityId, field);
        return pieces.isEmpty() ? null : String.join("", pieces);
    }
}
