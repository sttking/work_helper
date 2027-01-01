package com.daquv.quvi.service.auth;

import com.daquv.quvi.entity.ApiKey;
import com.daquv.quvi.entity.ApiKeyStatus;
import com.daquv.quvi.repository.ApiKeyRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * 들어온 API key 문자열로 ACTIVE 행을 찾는 단일 자리 — 해시 동치 조회다. 서명 검증은 호출자 몫이다.
 *
 * <p>하위 호환: 해시로 옮기기 전의 옛 행(평문)은 평문 비교로 받고 그 자리에서 해시로 옮긴다. 기동 때 일괄 이전
 * ({@code ApiKeyHashMigration})이 끝나기 전에 그 키로 들어온 호출이 깨지지 않게 하는 길이다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ApiKeyLookup {

    private final ApiKeyRepository apiKeyRepository;
    private final ApiKeyHashAdopter adopter;

    public Optional<ApiKey> findActive(String token) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        Optional<ApiKey> byHash = apiKeyRepository.findByKeyHashAndStatus(ApiKeyToken.hash(token), ApiKeyStatus.ACTIVE);
        if (byHash.isPresent()) {
            return byHash;
        }
        Optional<ApiKey> legacy = apiKeyRepository.findByLegacyApiKeyAndStatus(token, ApiKeyStatus.ACTIVE);
        legacy.ifPresent(key -> {
            try {
                adopter.adopt(key.getId(), token);
            } catch (RuntimeException e) {
                // 옮기지 못해도 이 호출은 받는다. 다음 호출이나 기동 이전이 다시 옮긴다.
                log.warn("API key 평문 행을 해시로 옮기지 못했다 (keyName={}): {}", key.getKeyName(), e.toString());
            }
        });
        return legacy;
    }
}
