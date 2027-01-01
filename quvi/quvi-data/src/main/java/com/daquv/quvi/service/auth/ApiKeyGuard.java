package com.daquv.quvi.service.auth;

import com.daquv.quvi.entity.ApiKey;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * API key 한 장이 유효한지 판정하는 단일 자리.
 *
 * <p>검증은 두 단계다 — Ed25519 서명이 맞고, DB 에 ACTIVE 로 있어야 한다(해시 조회). 서명이 만료를 함께
 * 잠그므로 이 판정에서는 <b>서명이 유일한 만료 게이트</b>이고 DB {@code expires_at} 은 거부 사유가 아니다(DBA 가 그
 * 값을 어느 방향으로 고쳐도 이 판정의 실효 만료는 안 변한다).
 *
 * <p>계약: 통과한 키는 {@code last_used_at} 이 비동기로, 1분에 한 번까지만 갱신된다 — 조회만 하려는 자리에서
 * 부르면 안 된다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ApiKeyGuard {

    private final ApiKeyLookup apiKeyLookup;
    private final SignedKeyVerifier signedKeyVerifier;
    private final ApiKeyLastUsedUpdater apiKeyLastUsedUpdater;

    // 표시값 어긋남은 통과한 요청에 대한 정합성 메모라 키마다 한 번만 WARN 한다 — 매 호출 남기면 다른 WARN 이 묻힌다.
    // 표시값이 바로잡히면 빠지므로 다시 어긋나면 또 한 번 남는다.
    private final Set<String> reportedExpiryDrift = ConcurrentHashMap.newKeySet();

    // 갱신 문턱을 제출 전에 잰다 — SQL WHERE 의 문턱만으로는 요청마다 공유 dbExecutor 작업 하나와 UPDATE 하나가 든다.
    // 이 instance 의 기억일 뿐이라 instance 사이의 문턱은 여전히 SQL 이 잡는다. 값은 System.nanoTime().
    private final Map<String, Long> lastUsedSubmittedAt = new ConcurrentHashMap<>();

    public Optional<ApiKey> verify(String token) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        // 서명은 CPU 만 쓰는 판정이라 DB 조회보다 먼저 한다 — 위조·쓰레기 토큰이 조회(해시, 못 찾으면 옛 평문까지 두 번)를
        // 치지 않게.
        if (!signedKeyVerifier.verify(token)) {
            if (signedKeyVerifier.isExpired(token)) {
                // 서명이 맞는 키라 위조가 아니다 — 이때만 조회해 어느 키가 만료됐는지 남긴다.
                apiKeyLookup.findActive(token).ifPresentOrElse(
                        key -> log.info("API Key 만료로 거부: keyName={}", key.getKeyName()),
                        () -> log.debug("API Key 인증 실패: 유효하지 않은 키"));
            } else {
                log.debug("API Key 인증 실패: 서명 검증 실패");
            }
            return Optional.empty();
        }
        Optional<ApiKey> found = apiKeyLookup.findActive(token);
        if (found.isEmpty()) {
            log.debug("API Key 인증 실패: 유효하지 않은 키");
            return Optional.empty();
        }
        ApiKey apiKey = found.get();

        // 평문으로 남은 옛 행은 keyHash 가 아직 비어 있을 수 있어 들어온 키의 해시로 센다.
        String keyHash = ApiKeyToken.hash(token);
        if (!apiKey.isExpired()) {
            reportedExpiryDrift.remove(keyHash);
        } else if (reportedExpiryDrift.add(keyHash)) {
            log.warn("API Key: DB expires_at 이 과거이나 서명 exp 는 유효 — 표시값 정합성 확인 필요 "
                    + "(keyName={}, expiresAt={})", apiKey.getKeyName(), apiKey.getExpiresAt());
        }

        recordUse(keyHash, apiKey);
        return Optional.of(apiKey);
    }

    private void recordUse(String keyHash, ApiKey apiKey) {
        long now = System.nanoTime();
        Long last = lastUsedSubmittedAt.get(keyHash);
        if (last != null && now - last < ApiKeyLastUsedUpdater.TOUCH_INTERVAL.toNanos()) {
            return;
        }
        // 동시에 들어온 같은 키의 요청 중 자리를 잡은 하나만 제출한다.
        boolean claimed = last == null
                ? lastUsedSubmittedAt.putIfAbsent(keyHash, now) == null
                : lastUsedSubmittedAt.replace(keyHash, last, now);
        if (!claimed) {
            return;
        }
        try {
            apiKeyLastUsedUpdater.updateLastUsedAt(apiKey.getId());
        } catch (RuntimeException e) {
            // 풀이 차면 @Async 프록시가 호출자 thread 에서 TaskRejectedException 을 던진다 — 부수 기록이 인증을 깨뜨리면
            // 안 된다. 자리는 그대로 두어 포화된 풀에 요청마다 다시 던지지 않고, 다음 문턱에서 다시 남긴다.
            log.warn("API Key Last Used 갱신을 넘기지 못함 (keyName={}): {}", apiKey.getKeyName(), e.toString());
        }
    }
}
