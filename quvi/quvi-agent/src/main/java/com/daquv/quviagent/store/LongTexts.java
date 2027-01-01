package com.daquv.quviagent.store;

import java.util.Collection;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;

/**
 * 다른 기능이 긴 글을 {@code quring_text_store} 에 두는 문. 글을 쓰면 그 칸의 옛 조각을 모두 바꾼다.
 *
 * <p>계약: 트랜잭션은 부르는 쪽이 연다. 글만 둔다 — 이진은 base64 로도 두지 않는다. {@code entityType} 은 기능마다 하나이고 지우는 것도
 * 그 기능이다.
 */
@Component
public class LongTexts {

    private final QuringTexts texts;

    LongTexts(QuringTextStoreRepository repository) {
        this.texts = new QuringTexts(repository);
    }

    public void write(String entityType, String entityId, String field, String text) {
        texts.write(entityType, entityId, field, text);
    }

    /** 칸마다 이은 글 — 글이 없는 칸은 빠진다. */
    public Map<String, String> readMany(String entityType, Collection<String> entityIds, String field) {
        return texts.readMany(entityType, entityIds, field);
    }

    /** 그 칸의 글 전부 — 글 이름 → 이은 글, 글 이름 순. */
    public Map<String, String> readFields(String entityType, String entityId) {
        return texts.readFields(entityType, List.of(entityId)).getOrDefault(entityId, Map.of());
    }

    /** 글이 있는 칸 가운데 id 가 그 낱말로 시작하는 것 — 낱말이 다른 칸의 앞부분일 수 있으니 부르는 쪽이 나머지를 다시 가른다. */
    public List<String> entityIds(String entityType, String idPrefix) {
        return texts.entityIds(entityType, idPrefix);
    }

    /** 그 칸의 글을 이름 가리지 않고 모두 지운다. */
    public void delete(String entityType, String entityId) {
        texts.delete(entityType, entityId);
    }

    /** @return 글이 없으면 null */
    public String read(String entityType, String entityId, String field) {
        return texts.read(entityType, entityId, field);
    }
}
