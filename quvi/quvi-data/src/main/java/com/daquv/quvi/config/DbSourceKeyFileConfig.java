package com.daquv.quvi.config;

import java.nio.file.Path;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;

import com.daquv.quvi.service.sql.DbSourceKeyFiles;

import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;

/** DB Source 키 폴더와 BigQuery ADC 허용을 {@link DbSourceKeyFiles} 에 싣는 단일 바인딩. */
@Slf4j
@Configuration
public class DbSourceKeyFileConfig {

    @Value("${app.db-pool.key-dir:" + DbSourceKeyFiles.DEFAULT_KEY_DIR + "}")
    private String keyDir;

    @Value("${app.db-pool.bigquery-application-default-credentials:false}")
    private String bigQueryApplicationDefault;

    @PostConstruct
    void bind() {
        // boolean 으로 바인딩하면 Spring 이 1·yes·on 도 true 로 읽는다 — host 신원을 넘기는 값은 true 하나만 받는다.
        boolean allowAdc = "true".equalsIgnoreCase(this.bigQueryApplicationDefault);
        DbSourceKeyFiles.configure(Path.of(keyDir), allowAdc);
        if (allowAdc) {
            log.warn("BigQuery DB Source 가 키 파일 없이 이 서버의 Application Default Credentials 로 붙을 수 있다"
                    + "(app.db-pool.bigquery-application-default-credentials=true) — 그 신원이 닿는 모든 프로젝트를 System Admin 이 질의할 수 있다.");
        }
    }
}
