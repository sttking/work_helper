package com.daquv.quvi.service.auth;

import com.daquv.quvi.entity.ApiKey;
import com.daquv.quvi.fixture.ApiKeyFixtures;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static com.daquv.quvi.fixture.TestConstants.API_KEY_VALUE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — API key 한 장이 유효한지의 판정.
 *          잠그는 invariant:
 *            (1) DB 게이트: 키 미존재 / status≠ACTIVE → 거부
 *            (2) Ed25519 서명 검증 실패 → DB 를 조회하지 않고 거부 (공급자 trust boundary 의 무결성이자 유일한 만료
 *                게이트 — 위조 토큰 한 장이 DB 조회를 일으키지 않는다)
 *            (3) DB `expires_at` 은 게이트가 아니다 — 과거여도 서명 exp 가 유효하면 통과
 *                (2026-08-18: `--no-expiry` 영구 키가 DB 칼럼 때문에 401 나던 회귀의 잠금)
 *            (4) 통과한 키만 `last_used_at` 이 갱신된다 (audit · 미사용 키 감지의 source)
 *
 * Rule: AR-A1, AR-C17, AR-I4
 */
@ExtendWith(MockitoExtension.class)
class ApiKeyGuardTest {

    @Mock
    private ApiKeyLookup quviApiKeyRepository;

    @Mock
    private SignedKeyVerifier signedKeyVerifier;

    @Mock
    private ApiKeyLastUsedUpdater apiKeyLastUsedUpdater;

    @InjectMocks
    private ApiKeyGuard apiKeyGuard;

    @Test
    void blankTokenIsRejectedWithoutLookup() {
        assertThat(apiKeyGuard.verify(null)).isEmpty();
        assertThat(apiKeyGuard.verify("  ")).isEmpty();

        verifyNoInteractions(quviApiKeyRepository, signedKeyVerifier, apiKeyLastUsedUpdater);
    }

    @Test
    void unknownOrInactiveKeyIsRejected() {
        when(signedKeyVerifier.verify(API_KEY_VALUE)).thenReturn(true);
        when(quviApiKeyRepository.findActive(API_KEY_VALUE))
                .thenReturn(Optional.empty());

        assertThat(apiKeyGuard.verify(API_KEY_VALUE)).isEmpty();

        verify(apiKeyLastUsedUpdater, never()).updateLastUsedAt(any());
    }

    @Test
    void badSignatureIsRejectedWithoutLookup() {
        when(signedKeyVerifier.verify(API_KEY_VALUE)).thenReturn(false);

        assertThat(apiKeyGuard.verify(API_KEY_VALUE)).isEmpty();

        verifyNoInteractions(quviApiKeyRepository, apiKeyLastUsedUpdater);
    }

    @Test
    void dbExpiryIsNotAGate_signedExpIs() {
        ApiKey expiredInDb = ApiKeyFixtures.createExpiredApiKey();
        when(quviApiKeyRepository.findActive(API_KEY_VALUE))
                .thenReturn(Optional.of(expiredInDb));
        when(signedKeyVerifier.verify(API_KEY_VALUE)).thenReturn(true);

        assertThat(apiKeyGuard.verify(API_KEY_VALUE)).contains(expiredInDb);
    }

    @Test
    void acceptedKeyRecordsItsUse() {
        ApiKey apiKey = ApiKeyFixtures.createApiKey();
        when(quviApiKeyRepository.findActive(API_KEY_VALUE))
                .thenReturn(Optional.of(apiKey));
        when(signedKeyVerifier.verify(API_KEY_VALUE)).thenReturn(true);

        assertThat(apiKeyGuard.verify(API_KEY_VALUE)).contains(apiKey);

        verify(apiKeyLastUsedUpdater).updateLastUsedAt(apiKey.getId());
    }
}
