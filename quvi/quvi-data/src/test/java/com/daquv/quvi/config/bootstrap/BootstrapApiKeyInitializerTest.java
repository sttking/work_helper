package com.daquv.quvi.config.bootstrap;

import com.daquv.quvi.entity.ApiKey;
import com.daquv.quvi.entity.ApiKeyStatus;
import com.daquv.quvi.repository.ApiKeyRepository;
import com.daquv.quvi.service.auth.ApiKeyToken;
import com.daquv.quvi.service.auth.SignedKeyVerifier;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — <b>배포 설정의 API key 는 서명을 통과하고 DB 에 같은 key 가 없을 때만 등록되며, 다른 key 는
 * 건드리지 않는다.</b>
 *
 * <p>잠그는 갈래: 설정이 비면 아무것도 안 함 · 서명 실패·만료면 넣지 않음 · 같은 key 가 있으면 revoke 된 것이어도
 * 넣지 않음(revoke 단방향) · 새 key 는 ACTIVE 로 · 이름을 비우면 기본 이름 · 이중화 기동의 UNIQUE 위반에도 기동이
 * 깨지지 않음.
 *
 * <p>여기서 {@code verify} 를 쓰는 것은 저장 여부 자체가 이 클래스의 관측 가능한 결과 전부이기 때문이다 — 반환값이 없다.
 *
 * Rule: AR-I2
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
public class BootstrapApiKeyInitializerTest {

    private static final String KEY = "11111111-2222-3333-4444-555555555555.0..signature";

    @Mock
    private ApiKeyRepository apiKeyRepository;

    @Mock
    private SignedKeyVerifier signedKeyVerifier;

    @Mock
    private CheckpointVersionService versions;

    @Mock
    private PlatformTransactionManager transactionManager;

    private final SimpleTransactionStatus transaction = new SimpleTransactionStatus();

    @InjectMocks
    private BootstrapApiKeyInitializer initializer;

    @BeforeEach
    public void setUp() {
        when(signedKeyVerifier.verify(KEY)).thenReturn(true);
        when(transactionManager.getTransaction(any())).thenReturn(transaction);
        when(apiKeyRepository.findByKeyHash(ApiKeyToken.hash(KEY))).thenReturn(Optional.empty());
        when(apiKeyRepository.findByLegacyApiKey(KEY)).thenReturn(Optional.empty());
        when(apiKeyRepository.saveAndFlush(any(ApiKey.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    private void configure(String key, String name) {
        ReflectionTestUtils.setField(initializer, "bootstrapKey", key);
        ReflectionTestUtils.setField(initializer, "bootstrapKeyName", name);
    }

    @Test
    public void doesNothingWhenNotConfigured() {
        configure("", "");

        initializer.run(null);

        verify(apiKeyRepository, never()).saveAndFlush(any(ApiKey.class));
    }

    @Test
    public void doesNotRegisterAKeyThatFailsTheSignature() {
        configure(KEY, "no-exp");
        when(signedKeyVerifier.verify(KEY)).thenReturn(false);

        initializer.run(null);

        verify(apiKeyRepository, never()).saveAndFlush(any(ApiKey.class));
    }

    @Test
    public void doesNotReviveARevokedKey() {
        configure(KEY, "no-exp");
        ApiKey revoked = ApiKey.builder().apiKey(KEY).keyName("no-exp").build();
        revoked.revoke();
        when(apiKeyRepository.findByKeyHash(ApiKeyToken.hash(KEY))).thenReturn(Optional.of(revoked));

        initializer.run(null);

        verify(apiKeyRepository, never()).saveAndFlush(any(ApiKey.class));
        assertThat(revoked.getStatus()).isEqualTo(ApiKeyStatus.REVOKED);
    }

    @Test
    public void aKeyStillStoredAsPlaintextIsTheSameKey() {
        configure(KEY, "no-exp");
        when(apiKeyRepository.findByLegacyApiKey(KEY))
                .thenReturn(Optional.of(ApiKey.builder().apiKey(KEY).keyName("old").build()));

        initializer.run(null);

        verify(apiKeyRepository, never()).saveAndFlush(any(ApiKey.class));
    }

    @Test
    public void registersANewKeyAsActive() {
        configure("  " + KEY + "  ", "no-exp");

        initializer.run(null);

        ArgumentCaptor<ApiKey> saved = ArgumentCaptor.forClass(ApiKey.class);
        verify(apiKeyRepository).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getKeyHash()).isEqualTo(ApiKeyToken.hash(KEY));
        assertThat(saved.getValue().getLegacyApiKey()).as("키 전문은 저장하지 않는다").isNull();
        assertThat(saved.getValue().getKeyName()).isEqualTo("no-exp");
        assertThat(saved.getValue().getStatus()).isEqualTo(ApiKeyStatus.ACTIVE);
    }

    @Test
    public void blankNameFallsBackToTheDefault() {
        configure(KEY, "");

        initializer.run(null);

        ArgumentCaptor<ApiKey> saved = ArgumentCaptor.forClass(ApiKey.class);
        verify(apiKeyRepository).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getKeyName()).isEqualTo("bootstrap");
    }

    @Test
    public void aConcurrentInsertByAnotherInstanceDoesNotBreakStartup() {
        configure(KEY, "no-exp");
        when(apiKeyRepository.saveAndFlush(any(ApiKey.class)))
                .thenThrow(new DataIntegrityViolationException("quvi_api_key_unique"));

        assertThatCode(() -> initializer.run(null)).doesNotThrowAnyException();
        assertThat(transaction.isRollbackOnly()).as("들어가지 않은 key 의 Version 항목은 쓰지 않는다").isTrue();
        verify(versions, never()).record(any(), any(), any(), any(), any());
    }

    @Test
    public void aFailureWritingTheVersionEntryTakesTheKeyBackAndStillDoesNotBreakStartup() {
        configure(KEY, "no-exp");
        doThrow(new IllegalStateException("version store down")).when(versions)
                .record(any(), any(), any(), any(), any());

        assertThatCode(() -> initializer.run(null)).doesNotThrowAnyException();

        verify(transactionManager).rollback(transaction);
        verify(transactionManager, never()).commit(any());
    }

    @Test
    public void theKeyAndItsVersionEntryCommitTogether() {
        configure(KEY, "no-exp");

        initializer.run(null);

        verify(transactionManager).commit(transaction);
    }
}
