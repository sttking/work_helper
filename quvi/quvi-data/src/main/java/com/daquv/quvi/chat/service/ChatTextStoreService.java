package com.daquv.quvi.chat.service;

import com.daquv.quvi.chat.entity.ChatTextStore;
import com.daquv.quvi.chat.entity.ChatTextStoreEntityType;
import com.daquv.quvi.chat.repository.ChatTextStoreRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.util.InListChunks;
import com.daquv.quvi.util.Utf8Text;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 브라우저 채널의 긴 텍스트를 VARCHAR(4000) 조각으로 나눠 담는다.
 *
 * <p>계약: {@code write} 는 덮어쓰기다 — 같은 (type, id, field) 의 옛 조각을 먼저 지운다. {@code insert} 는 지우지 않는다.
 * 4000 은 문자 수가 아니라 <b>바이트</b> 상한이라 한글이 섞이면 조각이 짧아진다.
 *
 * <p>함정: 읽기와 쓰기가 남긴 조각은 영속성 컨텍스트에서 떼어 둔다. 조각은 언제나 persist 로 들어가는데(지우기는 컨텍스트를
 * 거치지 않는 벌크 DELETE), 같은 키의 조각이 컨텍스트에 남아 있으면 이미 지운 행이라도 키가 겹쳐 저장이 실패한다.
 * 호출자에게는 문자열만 나가므로 떼어 내는 것은 보이지 않는다.
 */
@Service
@ConditionalOnProperty(name = "quvi.chat.enabled", havingValue = "true", matchIfMissing = true)
@RequiredArgsConstructor
@Transactional
public class ChatTextStoreService {

    private static final int MAX_BYTES = 4000;

    private final ChatTextStoreRepository chatTextStoreRepository;

    @PersistenceContext
    private EntityManager entityManager;

    public void write(ChatTextStoreEntityType entityType, String entityId, String fieldName, String text) {
        chatTextStoreRepository.deleteByEntityTypeAndEntityIdAndFieldName(
                entityType.code(), entityId, fieldName);
        insert(entityType, entityId, fieldName, text);
    }

    /** 그 type 의 여러 id 를 한꺼번에 지운다 — IN 목록이 길어지지 않게 나눠 보낸다. */
    public void deleteByEntityIds(ChatTextStoreEntityType entityType, List<String> entityIds) {
        for (List<String> chunk : InListChunks.split(entityIds)) {
            chatTextStoreRepository.deleteByEntityTypeAndEntityIdIn(entityType.code(), chunk);
        }
    }

    /**
     * 계약: 그 (type, id, field) 에 조각이 없어야 한다 — 방금 만든 id 처럼. 있으면 키가 겹쳐 실패한다. null 과 빈 문자열은
     * 아무것도 쓰지 않는다.
     */
    public void insert(ChatTextStoreEntityType entityType, String entityId, String fieldName, String text) {
        persist(chunks(entityType, entityId, fieldName, text));
    }

    private static List<ChatTextStore> chunks(ChatTextStoreEntityType entityType, String entityId,
                                              String fieldName, String text) {
        if (text == null || text.isEmpty()) {
            return List.of();
        }
        List<ChatTextStore> chunks = new ArrayList<>();
        int seq = 0;
        for (String piece : Utf8Text.splitWithinBytes(text, MAX_BYTES)) {
            chunks.add(ChatTextStore.builder()
                    .entityType(entityType.code())
                    .entityId(entityId)
                    .fieldName(fieldName)
                    .seq(seq++)
                    .content(piece)
                    .build());
        }
        return chunks;
    }

    private void persist(List<ChatTextStore> chunks) {
        if (chunks.isEmpty()) {
            return;
        }
        chatTextStoreRepository.saveAll(chunks);
        // 떼기 전에 flush 한다 — 아직 INSERT 를 보내지 않은 조각을 떼면 그 저장이 사라진다.
        entityManager.flush();
        chunks.forEach(entityManager::detach);
    }

    /** 계약: 조각이 하나도 없으면 null 이다 — 빈 문자열과 구분된다. */
    @Transactional(readOnly = true)
    public String read(ChatTextStoreEntityType entityType, String entityId, String fieldName) {
        List<ChatTextStore> chunks = chatTextStoreRepository
                .findByEntityTypeAndEntityIdAndFieldNameOrderBySeqAsc(
                        entityType.code(), entityId, fieldName);
        if (chunks.isEmpty()) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        for (ChatTextStore c : chunks) {
            if (c.getContent() != null) {
                sb.append(c.getContent());
            }
            entityManager.detach(c);
        }
        return sb.toString();
    }

    /** 계약: 조각이 없는 id 는 결과 맵에 <b>키 자체가 없다</b>. */
    @Transactional(readOnly = true)
    public Map<String, String> readBatch(ChatTextStoreEntityType entityType, List<String> entityIds,
                                         String fieldName) {
        if (entityIds == null || entityIds.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<String, StringBuilder> joined = new LinkedHashMap<>();
        for (int i = 0; i < entityIds.size(); i += TextStoreService.IN_CHUNK) {
            int end = Math.min(i + TextStoreService.IN_CHUNK, entityIds.size());
            List<ChatTextStore> chunks = chatTextStoreRepository
                    .findByEntityTypeAndEntityIdInAndFieldNameOrderByEntityIdAscSeqAsc(
                            entityType.code(), entityIds.subList(i, end), fieldName);
            for (ChatTextStore c : chunks) {
                joined.computeIfAbsent(c.getEntityId(), k -> new StringBuilder())
                        .append(c.getContent() == null ? "" : c.getContent());
                entityManager.detach(c);
            }
        }
        Map<String, String> result = new LinkedHashMap<>();
        joined.forEach((id, sb) -> result.put(id, sb.toString()));
        return result;
    }

    /** 그 field 의 모든 id — 옛 칸을 옮기는 기동 보정만 쓴다. 조각이 없는 id 는 키가 없다. */
    @Transactional(readOnly = true)
    public Map<String, String> readAllByField(ChatTextStoreEntityType entityType, String fieldName) {
        Map<String, StringBuilder> joined = new LinkedHashMap<>();
        for (ChatTextStore c : chatTextStoreRepository.findByEntityTypeAndFieldNameOrderByEntityIdAscSeqAsc(
                entityType.code(), fieldName)) {
            joined.computeIfAbsent(c.getEntityId(), k -> new StringBuilder())
                    .append(c.getContent() == null ? "" : c.getContent());
            entityManager.detach(c);
        }
        Map<String, String> result = new LinkedHashMap<>();
        joined.forEach((id, sb) -> result.put(id, sb.toString()));
        return result;
    }

    public int deleteByField(ChatTextStoreEntityType entityType, String fieldName) {
        return chatTextStoreRepository.deleteByEntityTypeAndFieldName(entityType.code(), fieldName);
    }

    public void deleteByEntity(ChatTextStoreEntityType entityType, String entityId) {
        chatTextStoreRepository.deleteByEntityTypeAndEntityId(entityType.code(), entityId);
    }
}
