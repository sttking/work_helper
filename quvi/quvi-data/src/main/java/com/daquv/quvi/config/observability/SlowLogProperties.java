package com.daquv.quvi.config.observability;

import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 상시 슬로우 신호의 임계값 — {@code app.slow-log} prefix 전체.
 *
 * <p>계약: 이 빈이 만들어지기 전까지 계측은 <b>완전히 비활성</b>이다. {@link ObservedDataSource}
 * 는 {@link #active()} 가 {@code null} 인 동안 커넥션을 감싸지도 않는다 — Liquibase·Hibernate
 * 부트스트랩이 프록시를 타지 않게 하려는 것이고, 동시에 임계값 기본값이 두 벌로 갈리는 것도 막는다
 * (기본값은 아래 {@code @Value} 한 곳에만 산다).
 */
@Component
public final class SlowLogProperties {

    /** 기동 순서상 아직 설정이 없을 수 있다 — 그때는 계측 자체를 하지 않는다. */
    private static volatile SlowLogProperties active;

    private final boolean enabled;
    private final long requestThresholdMs;
    private final long queryThresholdMs;
    private final long acquireThresholdMs;
    private final long introspectionThresholdMs;

    public SlowLogProperties(@Value("${app.slow-log.enabled:true}") boolean enabled,
                             @Value("${app.slow-log.request-threshold-ms:3000}") long requestThresholdMs,
                             @Value("${app.slow-log.query-threshold-ms:1000}") long queryThresholdMs,
                             @Value("${app.slow-log.acquire-threshold-ms:100}") long acquireThresholdMs,
                             @Value("${app.slow-log.introspection-threshold-ms:1000}") long introspectionThresholdMs) {
        this.enabled = enabled;
        this.requestThresholdMs = requestThresholdMs;
        this.queryThresholdMs = queryThresholdMs;
        this.acquireThresholdMs = acquireThresholdMs;
        this.introspectionThresholdMs = introspectionThresholdMs;
    }

    @PostConstruct
    void publish() {
        active = this;
    }

    /** 설정이 아직 바인딩되지 않았으면 {@code null}. 스프링 밖에서 만들어지는 DataSource 프록시용. */
    static SlowLogProperties active() {
        return active;
    }

    /** 테스트용 되돌리기 — 정적 상태가 다음 테스트로 새지 않게 한다. */
    static void reset() {
        active = null;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public long getRequestThresholdMs() {
        return requestThresholdMs;
    }

    public long getQueryThresholdMs() {
        return queryThresholdMs;
    }

    public long getAcquireThresholdMs() {
        return acquireThresholdMs;
    }

    /** 고객 DB 메타데이터 조회(introspection) 한 건 — 앱 DB 쿼리 임계와 따로 둔다. */
    public long getIntrospectionThresholdMs() {
        return introspectionThresholdMs;
    }
}
