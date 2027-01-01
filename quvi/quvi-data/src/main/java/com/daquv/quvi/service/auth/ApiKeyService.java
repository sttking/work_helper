package com.daquv.quvi.service.auth;

import com.daquv.quvi.dto.auth.ApiKeyResponse;
import com.daquv.quvi.entity.ApiKey;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.ApiKeyRepository;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService;
import com.daquv.quvi.service.checkpoint.VersionItem;
import com.daquv.quvi.service.checkpoint.VersionItemKind;
import com.daquv.quvi.service.checkpoint.VersionState;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;

/**
 * API key 운영 service. System Admin 한정 endpoint 의 backend.
 *
 * <p>키 값 전체는 절대 반환하지 않는다 — 목록은 prefix 만 싣는다. revoke 는 <b>단방향</b>이라
 * 되돌리는 경로가 없다.
 *
 * <p>⛔ <b>발급은 여기 없다</b> — offline {@code script/sign_api_key.py} 로 서명한 key 를 DBA INSERT 나
 * 배포 설정({@code BootstrapApiKeyInitializer})으로 넣는 것뿐이다. 온라인 발급·import endpoint 를 여기 추가하지 말 것.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ApiKeyService {

    private final ApiKeyRepository apiKeyRepository;
    private final CheckpointVersionService versions;

    @Transactional(readOnly = true)
    public List<ApiKeyResponse> list() {
        return apiKeyRepository.findAllByOrderByCreatedAtDesc().stream()
                .map(ApiKeyResponse::fromEntity)
                .toList();
    }

    /** Resources Version 의 API Key 항목. key 값은 싣지 않는다 — 발급·폐기와 이름·만료만 남는다. */
    public static VersionItem versionItem(ApiKey key) {
        return VersionItem.of(VersionItemKind.API_KEY, "apikey:" + key.getId(), key.getKeyName());
    }

    public static Map<String, Object> versionState(ApiKey key) {
        return VersionState.of("keyName", key.getKeyName(),
                "status", key.getStatus() == null ? null : key.getStatus().name(),
                "expiresAt", key.getExpiresAt() == null ? null : key.getExpiresAt().toString());
    }

    @Transactional
    public void revoke(Long id) {
        ApiKey apiKey = apiKeyRepository.findById(id)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND, "API key 없음"));
        Map<String, Object> before = versionState(apiKey);
        apiKey.revoke();
        versions.record(versionItem(apiKey), before, versionState(apiKey));
        log.info("API key revoked: keyName={}", apiKey.getKeyName());
    }
}
