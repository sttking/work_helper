package com.daquv.quvi.service.auth;

import com.daquv.quvi.entity.ApiKey;
import org.junit.jupiter.api.Test;
import org.springframework.core.task.TaskRejectedException;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: property — 한 키로 요청이 몰려도 Last Used 갱신 제출은 {@code TOUCH_INTERVAL} 에 한 번이고, 제출이 거절돼도
 * 인증은 통과한다. 갱신은 공유 dbExecutor 에 서므로 요청마다 제출하면 풀이 차고, 그 거절이 키를 쓰는 모든 요청을 실패시킨다.
 */
class ApiKeyLastUsedSubmissionTest {

    private static final String TOKEN = "k";

    private final ApiKey key = ApiKey.builder().apiKey(TOKEN).keyName("burst")
            .expiresAt(LocalDateTime.now().plusDays(1)).build();

    @Test
    void aBurstOnOneKeySubmitsOneWrite() {
        AtomicInteger submitted = new AtomicInteger();
        ApiKeyGuard guard = guard(new ApiKeyLastUsedUpdater(null) {
            @Override
            public void updateLastUsedAt(Long apiKeyId) {
                submitted.incrementAndGet();
            }
        });

        for (int i = 0; i < 100; i++) {
            assertThat(guard.verify(TOKEN)).contains(key);
        }

        assertThat(submitted).hasValue(1);
    }

    @Test
    void aRejectedWriteStillAuthenticates() {
        AtomicInteger submitted = new AtomicInteger();
        ApiKeyGuard guard = guard(new ApiKeyLastUsedUpdater(null) {
            @Override
            public void updateLastUsedAt(Long apiKeyId) {
                submitted.incrementAndGet();
                throw new TaskRejectedException("dbExecutor saturated");
            }
        });

        assertThat(guard.verify(TOKEN)).contains(key);
        assertThat(guard.verify(TOKEN)).contains(key);

        assertThat(submitted).hasValue(1);
    }

    private ApiKeyGuard guard(ApiKeyLastUsedUpdater updater) {
        ApiKeyLookup lookup = mock(ApiKeyLookup.class);
        when(lookup.findActive(TOKEN)).thenReturn(Optional.of(key));
        SignedKeyVerifier verifier = mock(SignedKeyVerifier.class);
        when(verifier.verify(TOKEN)).thenReturn(true);
        return new ApiKeyGuard(lookup, verifier, updater);
    }
}
