package com.daquv.quvi.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;

import com.daquv.quvi.service.sql.JdbcDialectConfig;

import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;

/** {@code app.db-pool.trust-server-certificate} 를 직결 풀 조립({@link JdbcDialectConfig})에 싣는 단일 바인딩. */
@Slf4j
@Configuration
public class DbSourceTlsConfig {

    @Value("${app.db-pool.trust-server-certificate:false}")
    private String trustServerCertificate;

    @PostConstruct
    void bind() {
        // boolean 으로 바인딩하면 Spring 이 1·yes·on 도 true 로 읽는다 — 검증을 넘기는 값은 true 하나만 받는다.
        boolean trust = "true".equalsIgnoreCase(this.trustServerCertificate);
        JdbcDialectConfig.configureTrustServerCertificate(trust);
        if (trust) {
            log.warn("DB Source TLS 서버 인증서 검증 skip(app.db-pool.trust-server-certificate=true) — MSSQL 직결은 "
                    + "암호화하되 서버를 확인하지 않는다. 신뢰된 내부망 전용. 고객 CA 를 JVM cacerts 에 import 하면 검증을 유지한다.");
        }
    }
}
