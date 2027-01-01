package com.daquv.quvi.config.observability;

import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.stereotype.Component;

/**
 * 기동이 끝나기 전에는 slow query/acquire 로그를 내지 않는다. Liquibase changeset 과 Hibernate
 * 스키마 검증은 정상적으로도 초 단위가 걸려서, 게이트가 없으면 매 기동마다 임계 초과 라인 수백 개가
 * 먼저 쌓이고 정작 운영 중 신호가 그 안에 묻힌다.
 */
@Component
public class SlowLogStartupGate implements ApplicationListener<ApplicationReadyEvent> {

    @Override
    public void onApplicationEvent(ApplicationReadyEvent event) {
        ObservedDataSource.arm();
    }
}
