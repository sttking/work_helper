package com.daquv.quvi.migration.boot;

import com.daquv.quvi.entity.ApiKey;
import com.daquv.quvi.repository.ApiKeyRepository;
import com.daquv.quvi.service.auth.ApiKeyHashAdopter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 평문으로 저장돼 있던 API key 를 해시로 옮기고 평문을 비운다. 옮길 행이 없으면 아무것도 안 하므로 매 기동 돌아도 된다.
 *
 * <p>changeset 이 아닌 이유: SHA-256 은 벤더 중립 SQL 이 아니고, 배포된 행의 data 보정은 changeset 에 남기지 않는다.
 * 컬럼은 changeset 이 먼저 만들었다.
 *
 * <p>계약: 이 보정이 {@code BootstrapApiKeyInitializer} 보다 먼저 돈다 — 안 그러면 부트스트랩이 같은 키를 해시로 찾지
 * 못해 두 번 넣으려 한다(그쪽은 평문 행도 찾으므로 깨지지는 않는다).
 */
@Slf4j
@Component
@Order(0)
@RequiredArgsConstructor
public class ApiKeyHashMigration implements ApplicationRunner {

    private final ApiKeyRepository apiKeyRepository;
    private final ApiKeyHashAdopter adopter;

    @Override
    public void run(ApplicationArguments args) {
        List<ApiKey> legacy;
        try {
            legacy = apiKeyRepository.findByKeyHashIsNullAndLegacyApiKeyIsNotNull();
        } catch (RuntimeException e) {
            // 컬럼이 아직 없으면(changeset 을 안 돌린 배포) 평문 경로로 계속 살 수 있다.
            log.warn("[ApiKeyHash] 옮길 행을 읽지 못함: {}", e.toString());
            return;
        }
        int moved = 0;
        for (ApiKey key : legacy) {
            try {
                adopter.adopt(key.getId(), key.getLegacyApiKey());
                moved++;
            } catch (RuntimeException e) {
                log.warn("[ApiKeyHash] 옮기지 못함 (keyName={}): {}", key.getKeyName(), e.toString());
            }
        }
        if (!legacy.isEmpty()) {
            log.info("[ApiKeyHash] 평문 API key {}건 중 {}건을 해시로 옮기고 평문을 비움", legacy.size(), moved);
        }
    }
}
