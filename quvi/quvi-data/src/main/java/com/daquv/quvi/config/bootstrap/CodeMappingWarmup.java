package com.daquv.quvi.config.bootstrap;

import com.daquv.quvi.service.sl.codemapping.CodeMappingService;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * 애플리케이션 시작 시 Universe 마다 active main 의 Code Mapping 을 미리 적재한다.
 * 한 Universe 의 실패는 {@link CodeMappingService#eagerLoadAll()} 안에서 흡수되어 나머지 Universe 의 적재를 막지 않는다.
 */
@Component
@RequiredArgsConstructor
public class CodeMappingWarmup implements ApplicationRunner {

    private final CodeMappingService codeMappingService;

    @Override
    public void run(ApplicationArguments args) {
        codeMappingService.eagerLoadAll();
    }
}
