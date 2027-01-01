package com.daquv.quvi.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;

import com.daquv.quvi.client.egress.EgressTls;

import jakarta.annotation.PostConstruct;

/** {@code app.egress.insecure-tls} 를 Spring 밖에서 만들어지는 LLM client 가 읽는 {@link EgressTls} 에 싣는 단일 바인딩. */
@Configuration
public class EgressTlsConfig {

    @Value("${app.egress.insecure-tls:false}")
    private String insecureTls;

    @PostConstruct
    void bind() {
        // boolean 으로 바인딩하면 Spring 이 1·yes·on 도 true 로 읽어, true 만 켜는 entrypoint.sh 와 갈린다.
        boolean insecureTls = "true".equalsIgnoreCase(this.insecureTls);
        EgressTls.configure(insecureTls);
        if (insecureTls) {
            // JDK 가 이 프로퍼티를 java.net.http 클래스 로드 시 1회 읽는다 — 어떤 egress client 보다 먼저 건다.
            EgressTls.applyHostnameBestEffort();
        }
    }
}
