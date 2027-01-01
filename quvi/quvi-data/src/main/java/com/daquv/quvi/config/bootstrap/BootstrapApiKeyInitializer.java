package com.daquv.quvi.config.bootstrap;

import com.daquv.quvi.dto.auth.ApiKeyResponse;
import com.daquv.quvi.entity.ApiKey;
import com.daquv.quvi.repository.ApiKeyRepository;
import com.daquv.quvi.service.auth.ApiKeyService;
import com.daquv.quvi.service.auth.ApiKeyToken;
import com.daquv.quvi.service.auth.SignedKeyVerifier;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Set;

/**
 * 공급자(Daquv)가 서명해 건넨 API key 를 배포 설정에서 받아 <b>그 key 가 DB 에 없을 때만</b> 등록한다.
 *
 * <p>이 자리가 없으면 key 가 DB 에 들어가는 길은 DBA INSERT 뿐인데, 운영 DB 에 사람이 SQL 을 칠 수 없는
 * 배포(은행 운영망)에서는 그 길이 닫혀 있다. 생성이 아니라 등록이다 — key 를 만드는 자격은 여전히
 * 서명 개인키를 쥔 공급자에게만 있다.
 *
 * <p>계약 셋:
 * <ul>
 *   <li><b>서명을 통과한 key 만</b> 넣는다 — 인증 때 어차피 막힐 key 를 DB 에 남기지 않고, 원인(오타·만료)을
 *       기동 로그에서 바로 보이게 한다. 실패해도 기동은 계속한다 — key 없이 뜨는 것은 지금도 같은 동작이다.
 *   <li><b>같은 key 가 있으면 상태와 무관하게</b> 아무것도 하지 않는다 — REVOKED 를 ACTIVE 로 되살리면
 *       revoke 가 단방향이 아니게 된다.
 *   <li><b>다른 key 를 건드리지 않는다</b> — 새 key 가 들어와도 옛 key 는 그대로다. 이름으로 옛 key 를 골라
 *       revoke 하면 DBA·외부 적재로 들어간 연동 중 key 를 끊을 수 있고, revoke 는 되돌릴 수 없다.
 * </ul>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BootstrapApiKeyInitializer implements ApplicationRunner {

    private static final String DEFAULT_KEY_NAME = "bootstrap";

    private final ApiKeyRepository apiKeyRepository;
    private final SignedKeyVerifier signedKeyVerifier;
    private final CheckpointVersionService versions;
    private final PlatformTransactionManager transactionManager;

    @Value("${quvi.bootstrap-api-key.value:}")
    private String bootstrapKey;

    // 빈 값도 run() 에서 기본값으로 돌린다 — compose 가 빈 env 를 넘기면 placeholder 기본값이 먹지 않는다.
    @Value("${quvi.bootstrap-api-key.name:" + DEFAULT_KEY_NAME + "}")
    private String bootstrapKeyName;

    @Override
    public void run(ApplicationArguments args) {
        if (isBlank(bootstrapKey)) {
            return;
        }
        String key = bootstrapKey.trim();
        String keyName = isBlank(bootstrapKeyName) ? DEFAULT_KEY_NAME : bootstrapKeyName.trim();
        String preview = ApiKeyResponse.preview(key);

        if (!signedKeyVerifier.verify(key)) {
            log.warn("부트스트랩 API key 등록 생략: 서명 검증 실패 또는 만료 (key={}) — 값을 다시 확인할 것", preview);
            return;
        }
        // 해시로 옮기기 전의 옛 평문 행도 같은 key 다.
        if (apiKeyRepository.findByKeyHash(ApiKeyToken.hash(key)).isPresent()
                || apiKeyRepository.findByLegacyApiKey(key).isPresent()) {
            log.debug("부트스트랩 API key 등록 생략: 이미 있다 (key={})", preview);
            return;
        }

        // key 와 그 Version 항목은 함께 서거나 함께 없다 — 따로 커밋하면 항목만 빠진 key 가 남고, 다음 기동은 "이미 있다" 로 돌아가 그 항목을 영영 안 쓴다.
        try {
            Boolean registered = new TransactionTemplate(transactionManager).execute(status -> {
                ApiKey saved;
                try {
                    saved = apiKeyRepository.saveAndFlush(ApiKey.builder()
                            .apiKey(key)
                            .keyName(keyName)
                            .build());
                } catch (DataIntegrityViolationException e) {
                    // 이중화 배포에서 다른 instance 가 같은 key 를 먼저 넣었다 — UNIQUE 가 중복을 막았으니 할 일이 없다. 중복 판정은 INSERT 에만 건다.
                    status.setRollbackOnly();
                    return false;
                }
                versions.record(ApiKeyService.versionItem(saved), null, ApiKeyService.versionState(saved),
                        Set.of(), "배포 설정");
                return true;
            });
            if (Boolean.TRUE.equals(registered)) {
                log.info("부트스트랩 API key 등록: name={}, key={}", keyName, preview);
            } else {
                log.info("부트스트랩 API key 등록 생략: 다른 instance 가 먼저 등록했다 (key={})", preview);
            }
        } catch (RuntimeException e) {
            // 등록이 실패해도 기동은 계속한다 — key 없이 뜨는 것은 지금도 같은 동작이다. 같은 트랜잭션이라 반쯤 들어간 key 는 남지 않는다.
            log.warn("부트스트랩 API key 등록 실패 — 기동은 계속한다 (key={})", preview, e);
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
