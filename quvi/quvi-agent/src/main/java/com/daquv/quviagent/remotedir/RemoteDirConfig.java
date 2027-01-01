package com.daquv.quviagent.remotedir;

import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

import com.fasterxml.jackson.databind.ObjectMapper;

import lombok.extern.slf4j.Slf4j;

/**
 * 원격 서버 출처 빈 조립 — 설정 검증, reach 파일 기동 검증, 고객사 도메인 저장소.
 */
@Slf4j
@Configuration
public class RemoteDirConfig {

    @Bean
    public RemoteDirSettings remoteDirSettings(Environment env) {
        return RemoteDirSettings.read(env);
    }

    @Bean
    public ReachFileReader reachFileReader(RemoteDirSettings settings, ObjectMapper mapper) {
        ReachFileReader reader = new ReachFileReader(settings, mapper);
        reader.validateOnStart();
        return reader;
    }

    @Bean
    public CustomerDomainStore customerDomainStore(RemoteDirSettings settings) {
        return new CustomerDomainStore(settings);
    }

    /** 기동 때 한 번 — 지난 at-rest 키로 봉인한 보관 계정의 비밀을 지금 키로 다시 봉인한다. */
    @Bean
    ApplicationRunner keptAccountsReseal(KeptAccounts accounts) {
        return args -> {
            try {
                int moved = accounts.resealAll();
                if (moved > 0) {
                    log.info("[at-rest] {} kept account secret(s) moved to the current key", moved);
                }
            } catch (RuntimeException e) {
                // 다시 봉인하지 못해도 기동은 막지 않는다 — 지난 키로 열린다.
                log.warn("[kept-account] 기동 때 보관 계정을 다시 봉인하지 못했다: {}", e.getClass().getSimpleName());
            }
        };
    }
}
