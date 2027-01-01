package com.daquv.quvi.service.auth;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.ApiKey;
import com.daquv.quvi.repository.ApiKeyRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Async;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: property — 한 키로 요청이 몰려도 그 행의 쓰기는 {@code TOUCH_INTERVAL} 에 한 번으로 줄고, 갱신은 이름 붙은
 * 풀에서 돈다. 문턱 판정은 DB 가 하므로 repository 쿼리를 H2 로 확인한다.
 */
class ApiKeyLastUsedUpdaterTest extends BaseIntegrationTest {

    @Autowired
    private ApiKeyRepository apiKeyRepository;

    @Autowired
    private EntityManager entityManager;

    @BeforeEach
    void emptyTable() {
        apiKeyRepository.deleteAll();
        apiKeyRepository.flush();
    }

    @Test
    void aKeyNeverUsedIsStamped() {
        Long id = apiKeyRepository.saveAndFlush(newKey()).getId();

        touch(id);

        assertThat(lastUsedAt(id)).isNotNull();
    }

    @Test
    void aRecentStampIsLeftAlone() {
        Long id = apiKeyRepository.saveAndFlush(newKey()).getId();
        LocalDateTime recent = LocalDateTime.now().minusSeconds(5).truncatedTo(ChronoUnit.MILLIS);
        stamp(id, recent);

        touch(id);

        assertThat(lastUsedAt(id)).isEqualTo(recent);
    }

    @Test
    void aStaleStampIsRefreshed() {
        Long id = apiKeyRepository.saveAndFlush(newKey()).getId();
        LocalDateTime stale = LocalDateTime.now().minus(ApiKeyLastUsedUpdater.TOUCH_INTERVAL).minusSeconds(5)
                .truncatedTo(ChronoUnit.MILLIS);
        stamp(id, stale);

        touch(id);

        assertThat(lastUsedAt(id)).isAfter(stale);
    }

    @Test
    void theUpdateRunsOnTheNamedDbExecutor() throws NoSuchMethodException {
        Async async = ApiKeyLastUsedUpdater.class.getMethod("updateLastUsedAt", Long.class).getAnnotation(Async.class);

        assertThat(async.value()).isEqualTo("dbExecutor");
    }

    // updater 는 @Async 라 테스트에서 직접 부르면 결과를 기다릴 수 없다 — 같은 문턱으로 repository 를 부른다.
    private void touch(Long id) {
        LocalDateTime now = LocalDateTime.now();
        apiKeyRepository.touchLastUsedAt(id, now, now.minus(ApiKeyLastUsedUpdater.TOUCH_INTERVAL));
    }

    private void stamp(Long id, LocalDateTime at) {
        apiKeyRepository.touchLastUsedAt(id, at, LocalDateTime.now().plusYears(1));
        entityManager.flush();
        entityManager.clear();
    }

    private LocalDateTime lastUsedAt(Long id) {
        entityManager.flush();
        entityManager.clear();
        return apiKeyRepository.findById(id).orElseThrow().getLastUsedAt();
    }

    private static ApiKey newKey() {
        return ApiKey.builder().apiKey("k-" + System.nanoTime()).keyName("touch").build();
    }
}
