package com.daquv.quvi.service.sl.manifest;

import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;

import java.util.Map;

import com.fasterxml.jackson.core.JsonProcessingException;
import lombok.extern.slf4j.Slf4j;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.daquv.quvi.util.JsonMappers;

/**
 * NL2SQL Agent에 semantic layer JSON을 공급하는 로더.
 *
 * version 선택 우선순위:
 * 1. versionId (명시적 지정) — agent/admin/branch 작업에서 working version 직접 전달
 * 2. 기본 — current active main version 사용 (customer flow)
 *
 * "latest version"은 비즈니스 컨셉이 아니다 — `findLatest...` 같은 silent fallback은 사용 금지.
 */
@Slf4j
public class SemanticLayerLoader {

    private final ObjectMapper jsonMapper;
    private final String userId;
    private final SemanticService quviSemanticService;
    private final Long versionId;

    // Instance-level cache
    private Map<String, Object> cache;

    public SemanticLayerLoader(String userId, SemanticService quviSemanticService) {
        this(userId, quviSemanticService, null);
    }

    public SemanticLayerLoader(String userId, SemanticService quviSemanticService, Long versionId) {
        this.jsonMapper = JsonMappers.DEFAULT;
        this.userId = userId;
        this.quviSemanticService = quviSemanticService;
        this.versionId = versionId;
    }

    /** 지목된 version. {@code null} 이면 요청자 Universe 의 main 을 읽는 로더다. */
    public Long versionId() {
        return versionId;
    }

    public Map<String, Object> loadSemanticLayer() {
        if (cache != null) {
            return cache;
        }
        return loadFromDb();
    }

    private Map<String, Object> loadFromDb() {
        if (quviSemanticService == null) {
            throw new BusinessException(ExceptionMessage.INTERNAL_ERROR, "SemanticService is not initialized");
        }

        try {
            String content = versionId != null
                    ? quviSemanticService.findSemanticLayerJsonByVersionId(versionId)
                    : quviSemanticService.findActiveMainSemanticLayerJson(userId);

            if (content == null) {
                throw new BusinessException(ExceptionMessage.NOT_FOUND,
                        versionId != null
                                ? "지정된 versionId에 해당하는 Semantic Layer 가 없습니다: " + versionId
                                : "배포된 Semantic Layer 가 없습니다. Semantic Layer 그래프에서 version 을 배포해주세요.");
            }

            log.debug("Loaded semantic layer for userId: {}", userId);
            @SuppressWarnings("unchecked")
            Map<String, Object> map = jsonMapper.readValue(content, Map.class);
            cache = map;
            return cache;

        } catch (BusinessException e) {
            throw e;
        } catch (JsonProcessingException e) {
            // 원문(manifest JSON 조각·DB driver 문구)은 여기 로그에만 — message 는 tool 결과로 LLM 에 가고, 이 실패를
            // 삼키는 호출자는 message 만 찍는다.
            log.error("Semantic Layer JSON parse failed: userId={}, versionId={}", userId, versionId, e);
            throw new BusinessException(ExceptionMessage.INTERNAL_ERROR, "Semantic Layer 를 읽지 못했습니다.", e);
        } catch (Exception e) {
            log.error("Semantic Layer load failed: userId={}, versionId={}", userId, versionId, e);
            throw new BusinessException(ExceptionMessage.INTERNAL_ERROR, "Semantic Layer 를 불러오지 못했습니다.", e);
        }
    }

    public void clearCache() {
        this.cache = null;
    }
}
