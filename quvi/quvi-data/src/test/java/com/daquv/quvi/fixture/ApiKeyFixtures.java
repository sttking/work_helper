package com.daquv.quvi.fixture;

import com.daquv.quvi.entity.ApiKey;

import java.time.LocalDateTime;

import static com.daquv.quvi.fixture.TestConstants.*;

/**
 * ApiKey 테스트 픽스처. USER / SERVICE 분류 폐기 후 단일 API key
 * (2026-05-23 단일화).
 */
public final class ApiKeyFixtures {

    private ApiKeyFixtures() {
    }

    public static ApiKey createApiKey() {
        return ApiKey.builder()
                .apiKey(API_KEY_VALUE)
                .keyName(API_KEY_NAME)
                .build();
    }

    public static ApiKey createExpiredApiKey() {
        return ApiKey.builder()
                .apiKey(API_KEY_VALUE)
                .keyName(API_KEY_NAME)
                .expiresAt(LocalDateTime.now().minusDays(1))
                .build();
    }

    public static ApiKey createRevokedApiKey() {
        ApiKey key = ApiKey.builder()
                .apiKey(API_KEY_VALUE)
                .keyName(API_KEY_NAME)
                .build();
        key.revoke();
        return key;
    }
}
