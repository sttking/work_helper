package com.daquv.quvi.service.sl.retrieval;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.daquv.quvi.entity.RetrievalConfig;
import com.daquv.quvi.repository.RetrievalConfigRepository;
import com.daquv.quvi.service.sl.VersionCacheTtl;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

// 조회 우선순위: (versionId, domain, key) → (NULL, domain, key) → caller code default. Sparse override 모델.
// Loader cache invalidation은 RetrievalConfigChanged event로 — 직접 호출하면 cycle.
// event 는 publish 한 JVM 에만 닿는다 — 다른 instance 의 쓰기는 VersionCacheTtl 안에 따라온다.
@Slf4j
@Service
@RequiredArgsConstructor
public class RetrievalConfigService {

    private final RetrievalConfigRepository repository;
    private final ApplicationEventPublisher eventPublisher;

    // global(versionId == null) 스코프의 stamp 자리 — VersionCacheTtl 은 null 키를 못 받는다.
    private static final Long GLOBAL_STAMP = Long.MIN_VALUE;

    private final Map<CacheKey, Map<String, Double>> cache = new ConcurrentHashMap<>();
    private final VersionCacheTtl ttl = new VersionCacheTtl();

    public OptionalDouble get(Long versionId, RetrievalDomain domain, String key) {
        Map<String, Double> versionMap = loadDomain(versionId, domain);
        Double v = versionMap.get(key);
        if (v != null) {
            return OptionalDouble.of(v);
        }
        if (versionId != null) {
            Map<String, Double> globalMap = loadDomain(null, domain);
            Double g = globalMap.get(key);
            if (g != null) {
                return OptionalDouble.of(g);
            }
        }
        return OptionalDouble.empty();
    }

    public double getOrDefault(Long versionId, RetrievalDomain domain, String key, double codeDefault) {
        return get(versionId, domain, key).orElse(codeDefault);
    }

    public Map<String, Double> resolveAll(Long versionId, RetrievalDomain domain) {
        Map<String, Double> result = new HashMap<>(loadDomain(null, domain));
        if (versionId != null) {
            result.putAll(loadDomain(versionId, domain));
        }
        return result;
    }

    @Transactional
    public void set(Long versionId, RetrievalDomain domain, String key, double value) {
        Optional<RetrievalConfig> existing = versionId == null
                ? repository.findGlobalByDomainAndConfigKey(domain.value(), key)
                : repository.findByVersionIdAndDomainAndConfigKey(versionId, domain.value(), key);

        if (existing.isPresent()) {
            existing.get().updateValue(value);
            repository.save(existing.get());
        } else {
            repository.save(RetrievalConfig.builder()
                    .versionId(versionId)
                    .domain(domain.value())
                    .configKey(key)
                    .configValue(value)
                    .build());
        }
        invalidateAndPublish(versionId, domain);
        log.info("[RetrievalConfig] set versionId={} domain={} key={} value={}",
                versionId, domain.value(), key, value);
    }

    /**
     * 한 version 의 override 를 이 서비스를 거치지 않고(repository 직접 write) 갈아치운 호출자용 —
     * domain 전부를 무효화하고 {@link #set} 과 같은 통보를 낸다.
     *
     * <p>대상이 갓 만들어진 version 이라 캐시가 비어 있는 경우가 대부분이지만, 그 판단을 호출자에게
     * 맡기면 "이번엔 새 version 이니 안 해도 된다" 가 축적되다 한 번 틀린다. 리스너는 map entry 를
     * 지우고 lazy rebuild 할 뿐이라 헛발질 비용이 거의 없다.
     */
    public void invalidateVersion(Long versionId) {
        // null 은 global 스코프 신호라 그대로 흘리면 전 version 의 캐시를 날린다 — version 단위
        // 무효화의 의미가 아니다.
        if (versionId == null) return;
        for (RetrievalDomain domain : RetrievalDomain.values()) {
            invalidateAndPublish(versionId, domain);
        }
    }

    /**
     * 이 version 에 <b>직접</b> 걸린 override 만 (global fall-through·코드 default 제외).
     * UI 가 "이 값이 이 version 에서 튜닝된 것인가, default 로 흘러온 것인가" 를 구분해 표시하는 용도 —
     * carry(version 복사)가 실제로 이월됐는지도 이 표면에서 눈으로 확인된다.
     */
    public Map<String, Double> versionOverrides(Long versionId, RetrievalDomain domain) {
        if (versionId == null) {
            return Map.of();
        }
        return Map.copyOf(loadDomain(versionId, domain));
    }

    public void invalidateCache(Long versionId, RetrievalDomain domain) {
        cache.remove(new CacheKey(versionId, domain));
        if (versionId == null) {
            cache.entrySet().removeIf(e -> e.getKey().domain == domain);
        }
    }

    private void invalidateAndPublish(Long versionId, RetrievalDomain domain) {
        invalidateCache(versionId, domain);
        eventPublisher.publishEvent(new RetrievalConfigChanged(versionId, domain));
        // why: 커밋 전에만 비우면 비운 직후 커밋 전 사이에 다른 트랜잭션의 조회가 아직 옛 행으로 캐시(와 그 값으로
        // 지은 retriever)를 다시 채운다. 커밋이든 rollback 이든 끝난 뒤 한 번 더 비워야 남지 않는다.
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    invalidateCache(versionId, domain);
                    eventPublisher.publishEvent(new RetrievalConfigChanged(versionId, domain));
                }
            });
        }
    }

    private Map<String, Double> loadDomain(Long versionId, RetrievalDomain domain) {
        if (ttl.renew(versionId == null ? GLOBAL_STAMP : versionId)) {
            cache.keySet().removeIf(k -> Objects.equals(k.versionId, versionId));
        }
        return cache.computeIfAbsent(new CacheKey(versionId, domain), this::build);
    }

    private Map<String, Double> build(CacheKey key) {
        List<RetrievalConfig> rows = key.versionId == null
                ? repository.findGlobalByDomain(key.domain.value())
                : repository.findByVersionIdAndDomain(key.versionId, key.domain.value());
        Map<String, Double> map = new HashMap<>();
        for (RetrievalConfig c : rows) {
            map.put(c.getConfigKey(), c.getConfigValue());
        }
        return Map.copyOf(map);
    }

    private record CacheKey(Long versionId, RetrievalDomain domain) {}
}
