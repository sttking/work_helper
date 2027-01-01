package com.daquv.quviagent.customcontext;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;

import jakarta.persistence.EntityManager;

/**
 * quvi-data 의 긴 글 표를 quvi-data 와 같은 모양으로 읽고 쓰는 문 — 한 칸의 글은 UTF-8 4000바이트를 넘지 않는 조각들이 seq 0 부터 이어진 것이고,
 * 쓰기는 그 칸의 조각을 모두 지우고 새로 넣는다. quvi-data 가 쓴 글을 quring 이, quring 이 쓴 글을 quvi-data 가 같은 글로 읽는다.
 *
 * <p>계약: 트랜잭션은 부르는 쪽이 연다. quring 이 쓰는 종류는 {@link #CUSTOM_CONTEXT}·{@link #COMMIT} 둘뿐이다.
 */
@Component
class QuviTexts {

    /** 사람 소유 memory·skill 의 본문 — entity_id 는 줄의 id, field 는 {@link #BODY}. */
    static final String CUSTOM_CONTEXT = "AGENT_CUSTOM_CONTEXT";
    /** 한 사람의 commit — entity_id 는 계정 id, field 는 {@code log} 와 {@code snap:<commit id>}. */
    static final String COMMIT = "CUSTOM_CONTEXT_COMMIT";
    static final String BODY = "body";

    private static final int MAX_BYTES = 4000;
    private static final int IN_CHUNK = 200;

    private final QuviTextPieceRepository repository;
    private final EntityManager entityManager;

    QuviTexts(QuviTextPieceRepository repository, EntityManager entityManager) {
        this.repository = repository;
        this.entityManager = entityManager;
    }

    void write(String entityType, String entityId, String field, String text) {
        repository.deleteField(entityType, entityId, field);
        List<QuviTextPiece> written = new ArrayList<>();
        List<String> pieces = split(text);
        for (int seq = 0; seq < pieces.size(); seq++) {
            QuviTextPiece piece = new QuviTextPiece(entityType, entityId, field, seq, pieces.get(seq));
            entityManager.persist(piece);
            written.add(piece);
        }
        // 함정: 영속 컨텍스트에 남겨 두면 같은 트랜잭션에서 같은 칸을 다시 쓸 때(지우고 새로 넣기) 같은 키의 사본과 부딪힌다.
        entityManager.flush();
        written.forEach(entityManager::detach);
    }

    /** @return 글이 없으면 null */
    String read(String entityType, String entityId, String field) {
        return readMany(entityType, List.of(entityId), field).get(entityId);
    }

    /** 칸마다 이은 글 — 글이 없는 칸은 빠진다. */
    Map<String, String> readMany(String entityType, Collection<String> entityIds, String field) {
        Map<String, StringBuilder> joined = new LinkedHashMap<>();
        List<String> ids = new ArrayList<>(entityIds);
        for (int from = 0; from < ids.size(); from += IN_CHUNK) {
            List<QuviTextPiece> found = repository.findPieces(entityType,
                    ids.subList(from, Math.min(from + IN_CHUNK, ids.size())), field);
            for (QuviTextPiece piece : found) {
                joined.computeIfAbsent(piece.getEntityId(), k -> new StringBuilder())
                        .append(piece.getContent() == null ? "" : piece.getContent());
                entityManager.detach(piece);
            }
        }
        Map<String, String> out = new LinkedHashMap<>();
        joined.forEach((id, text) -> out.put(id, text.toString()));
        return out;
    }

    /** {@link #read} 를 최신 커밋 기준으로 하고 그 조각들을 잠근다 — 읽은 값을 고쳐 다시 쓰는 쪽이 낡은 스냅숏 위에 쓰지 않게. */
    String readForUpdate(String entityType, String entityId, String field) {
        List<QuviTextPiece> pieces = repository.lockPieces(entityType, entityId, field);
        if (pieces.isEmpty()) {
            return null;
        }
        StringBuilder text = new StringBuilder();
        for (QuviTextPiece piece : pieces) {
            text.append(piece.getContent() == null ? "" : piece.getContent());
            entityManager.detach(piece);
        }
        return text.toString();
    }

    void deleteField(String entityType, String entityId, String field) {
        repository.deleteField(entityType, entityId, field);
    }

    void deleteEntity(String entityType, String entityId) {
        repository.deleteEntity(entityType, entityId);
    }

    // quvi-data 와 같은 자르기 — 앞에서부터 MAX_BYTES 를 넘지 않게, 코드포인트 경계에서만. 빈 글은 조각이 없다.
    static List<String> split(String text) {
        List<String> pieces = new ArrayList<>();
        if (text == null) {
            return pieces;
        }
        int off = 0;
        while (off < text.length()) {
            int end = off;
            int bytes = 0;
            while (end < text.length()) {
                int cp = text.codePointAt(end);
                int width = cp <= 0x7F ? 1 : cp <= 0x7FF ? 2 : cp <= 0xFFFF ? 3 : 4;
                if (bytes + width > MAX_BYTES) {
                    break;
                }
                bytes += width;
                end += Character.charCount(cp);
            }
            pieces.add(text.substring(off, end));
            off = end;
        }
        return pieces;
    }
}
