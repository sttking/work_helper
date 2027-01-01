package com.daquv.quvi.dto.auth;

import com.daquv.quvi.entity.ApiKey;
import com.daquv.quvi.entity.ApiKeyStatus;
import com.daquv.quvi.service.auth.ApiKeyToken;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * API key list 응답 shape. System Admin 한정 endpoint 의 response.
 *
 * <p>전체 키 값은 저장하지 않으므로 노출할 수도 없다. {@code apiKeyPreview} 는 저장된 앞 {@value #PREVIEW_LENGTH}
 * 글자 + 말줄임표로 식별 가능성만 제공. V2 포맷 (uuid 시작) 이
 * 앞 부분이 unique 한 식별자라 prefix 면 어느 키인지 충분히 구분.
 */
@NoArgsConstructor
@AllArgsConstructor
@Data
public class ApiKeyResponse {
    private static final int PREVIEW_LENGTH = ApiKeyToken.PREFIX_LENGTH;

    private Long id;
    private String apiKeyPreview;
    private String keyName;
    private ApiKeyStatus status;
    private LocalDateTime createdAt;
    private LocalDateTime expiresAt;
    private LocalDateTime lastUsedAt;
    // 지금 시각과의 비교를 서버가 한다 — 화면이 브라우저 시계로 다시 재면 같은 키의 판정이 시계마다 갈린다.
    // 저장된 만료 표시값 기준이라 인증 게이트와는 무관하다(ApiKey#isExpired).
    private boolean expired;

    public static ApiKeyResponse fromEntity(ApiKey k) {
        ApiKeyResponse r = new ApiKeyResponse();
        r.id = k.getId();
        r.apiKeyPreview = k.getKeyPrefix() != null ? k.getKeyPrefix() + "..." : preview(k.getLegacyApiKey());
        r.keyName = k.getKeyName();
        r.status = k.getStatus();
        r.createdAt = k.getCreatedAt();
        r.expiresAt = k.getExpiresAt();
        r.lastUsedAt = k.getLastUsedAt();
        r.expired = k.isExpired();
        return r;
    }

    public static String preview(String apiKey) {
        if (apiKey == null) return null;
        if (apiKey.length() <= PREVIEW_LENGTH) return apiKey;
        return apiKey.substring(0, PREVIEW_LENGTH) + "...";
    }
}
