package com.daquv.quvi.service.auth;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.ApiKey;
import com.daquv.quvi.migration.boot.ApiKeyHashMigration;
import com.daquv.quvi.repository.ApiKeyRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — API key 의 전문은 DB 에 남지 않는다. 조회는 해시 동치이고, 평문으로 남은 옛 행은 그 키로 들어온 첫
 * 호출이나 기동 이전이 해시로 옮기며 평문을 비운다. 옮기기 전에도 그 키로 들어온 호출은 깨지지 않는다.
 *
 * Rule: SEC-A8
 */
class ApiKeyHashStorageTest extends BaseIntegrationTest {

    @Autowired
    private ApiKeyRepository apiKeyRepository;

    @Autowired
    private ApiKeyLookup apiKeyLookup;

    @Autowired
    private ApiKeyHashMigration migration;

    @Autowired
    private EntityManager entityManager;

    @BeforeEach
    void emptyTable() {
        apiKeyRepository.deleteAll();
        apiKeyRepository.flush();
    }

    @Test
    void aNewKeyIsStoredAsItsHashAndPrefixOnly() {
        String token = token("0");

        ApiKey saved = apiKeyRepository.saveAndFlush(ApiKey.builder().apiKey(token).keyName("new").build());

        assertThat(saved.getLegacyApiKey()).isNull();
        assertThat(saved.getKeyHash()).hasSize(64).isEqualTo(ApiKeyToken.hash(token));
        assertThat(saved.getKeyPrefix()).isEqualTo(token.substring(0, 12));
        assertThat(apiKeyLookup.findActive(token)).map(ApiKey::getId).contains(saved.getId());
        assertThat(apiKeyLookup.findActive(token + "x")).isEmpty();
    }

    @Test
    void aRevokedKeyIsNotFound() {
        String token = token("0");
        ApiKey saved = apiKeyRepository.saveAndFlush(ApiKey.builder().apiKey(token).keyName("gone").build());
        saved.revoke();
        apiKeyRepository.flush();

        assertThat(apiKeyLookup.findActive(token)).isEmpty();
    }

    @Test
    void aKeyStillStoredAsPlaintextIsAcceptedAndMovedToItsHashOnFirstUse() {
        String token = token("0");
        Long id = apiKeyRepository.saveAndFlush(legacyRow(token)).getId();

        assertThat(apiKeyLookup.findActive(token)).isPresent();

        entityManager.flush();
        entityManager.clear();
        ApiKey moved = apiKeyRepository.findById(id).orElseThrow();
        assertThat(moved.getLegacyApiKey()).isNull();
        assertThat(moved.getKeyHash()).isEqualTo(ApiKeyToken.hash(token));
        assertThat(apiKeyLookup.findActive(token)).isPresent();
    }

    @Test
    void theStartupMigrationMovesEveryPlaintextRowAndIsHarmlessTheSecondTime() {
        String first = token("0");
        String second = token(String.valueOf(4_102_444_800L));
        Long firstId = apiKeyRepository.saveAndFlush(legacyRow(first)).getId();
        Long secondId = apiKeyRepository.saveAndFlush(legacyRow(second)).getId();

        migration.run(null);
        migration.run(null);

        entityManager.flush();
        entityManager.clear();
        for (Long id : new Long[] {firstId, secondId}) {
            ApiKey row = apiKeyRepository.findById(id).orElseThrow();
            assertThat(row.getLegacyApiKey()).isNull();
            assertThat(row.getKeyHash()).hasSize(64);
        }
        assertThat(apiKeyRepository.findByKeyHashIsNullAndLegacyApiKeyIsNotNull()).isEmpty();
        assertThat(apiKeyRepository.findById(secondId).orElseThrow().getExpiresAt())
                .as("서명된 exp 가 만료 표시값으로 채워진다").isNotNull();
    }

    // V2 형식(uuid.exp.installationId.sig)의 문자열 — 서명 검증은 이 시험의 대상이 아니다.
    private static String token(String exp) {
        return UUID.randomUUID() + "." + exp + ".." + "c2ln";
    }

    // 해시 열이 생기기 전에 저장된 행의 모양 — 빌더는 더 이상 이 모양을 만들지 않는다.
    private static ApiKey legacyRow(String token) {
        ApiKey row = ApiKey.builder().apiKey(token).keyName("legacy").build();
        ReflectionTestUtils.setField(row, "legacyApiKey", token);
        ReflectionTestUtils.setField(row, "keyHash", null);
        ReflectionTestUtils.setField(row, "keyPrefix", null);
        return row;
    }
}
