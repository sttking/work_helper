package com.daquv.quvi.service.dbbrowse;

import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.TextStoreService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;
import java.util.TreeMap;

/**
 * 테이블 비고 — 관리자가 DB 탐색 화면의 테이블 목록에서 적고, 그 테이블을 볼 수 있는 모두가 읽는다.
 *
 * <p>binding(universeSourceId)이 아니라 <b>DB Source</b>에 건다 — binding 은 Universe 를 다시 만들면
 * 새 id 가 되고, 같은 DB 를 여러 Universe 가 묶으면 같은 테이블에 비고가 여럿 생긴다. 비고는 테이블
 * 자체에 대한 메모라 둘 다 원하는 동작이 아니다. 누가 어느 테이블을 보는지는 여전히 binding 이 가른다.
 *
 * <p>text_store 한 칸에 JSON 으로 둔다 — 걷어낼 때 enum 한 줄과 이 클래스만 지우면 된다.
 * 한 칸을 읽고 고쳐 쓰므로 두 관리자가 같은 스키마를 동시에 저장하면 늦게 쓴 쪽이 이긴다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TableRemarkService {

    private static final String FIELD = "body";
    // 목록 한 줄 옆에 붙는 메모 길이. 테이블 설명서를 쓰는 자리는 Semantic Layer description 이다.
    private static final int MAX_LENGTH = 500;
    private static final TypeReference<TreeMap<String, String>> MAP_TYPE = new TypeReference<>() {
    };

    private final TextStoreService textStoreService;
    private final ObjectMapper objectMapper;

    /** 계약: 비고가 하나도 없으면 빈 map. schema 는 null 가능(스키마 개념이 없는 방언). */
    @Transactional(readOnly = true)
    public Map<String, String> remarksOf(Long connectionId, String schema) {
        String entityId = entityId(connectionId, schema);
        try {
            return read(entityId);
        } catch (JsonProcessingException e) {
            // 읽을 수 없는 칸 때문에 테이블 목록이 뜨지 않으면 안 된다 — 비고가 없는 것으로 친다.
            log.warn("[TableRemark] 저장된 비고를 읽을 수 없어 무시한다: {}", entityId, e);
            return new TreeMap<>();
        }
    }

    /** 계약: 빈 비고는 지운다(null 반환). */
    @Transactional
    public String save(Long connectionId, String schema, String table, String remark) {
        String trimmed = remark == null ? "" : remark.strip();
        if (trimmed.length() > MAX_LENGTH) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "비고는 " + MAX_LENGTH + "자 이하여야 합니다.");
        }
        String entityId = entityId(connectionId, schema);
        TreeMap<String, String> remarks;
        try {
            remarks = read(entityId);
        } catch (JsonProcessingException e) {
            // 목록처럼 빈 map 으로 접으면 이 테이블 하나만 담아 덮어써, 읽지 못한 다른 테이블의 비고가 전부 지워진다.
            throw new IllegalStateException("저장된 테이블 비고를 읽을 수 없어 덮어쓰지 않는다: " + entityId, e);
        }
        if (trimmed.isEmpty()) {
            remarks.remove(table);
        } else {
            remarks.put(table, trimmed);
        }
        if (remarks.isEmpty()) {
            textStoreService.deleteByEntity(TextStoreEntityType.TABLE_REMARK, entityId);
        } else {
            try {
                textStoreService.write(TextStoreEntityType.TABLE_REMARK, entityId, FIELD,
                        objectMapper.writeValueAsString(remarks));
            } catch (JsonProcessingException e) {
                throw new IllegalStateException("테이블 비고 직렬화 실패", e);
            }
        }
        return trimmed.isEmpty() ? null : trimmed;
    }

    private TreeMap<String, String> read(String entityId) throws JsonProcessingException {
        String json = textStoreService.read(TextStoreEntityType.TABLE_REMARK, entityId, FIELD);
        if (json == null || json.isBlank()) return new TreeMap<>();
        return objectMapper.readValue(json, MAP_TYPE);
    }

    private static String entityId(Long connectionId, String schema) {
        return connectionId + ":" + (schema == null ? "" : schema);
    }
}
