package com.daquv.quvi.config;

import com.daquv.quvi.service.sql.mask.AdminScreenGroup;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.SimpleAsyncTaskExecutor;
import org.springframework.web.servlet.config.annotation.AsyncSupportConfigurer;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class WebMvcConfig implements WebMvcConfigurer {

    @Value("${app.mvc.async-timeout-ms:1200000}")
    private long asyncTimeoutMs;

    @Override
    public void configureAsyncSupport(AsyncSupportConfigurer configurer) {
        configurer.setDefaultTimeout(asyncTimeoutMs);
        // 내려받기의 StreamingResponseBody 는 요청 thread 가 넘긴 일인데, 기본 executor 는 요청의 DB 누적기와 로그 스탬프를
        // 옮기지 않아 그 본문이 읽는 DB 가 요청 줄의 db 합계에서 빠진다. 스레드 모양(요청마다 한 thread, 상한 없음)은 기본값 그대로 둔다.
        SimpleAsyncTaskExecutor executor = new SimpleAsyncTaskExecutor("QuviMvcAsync-");
        executor.setTaskDecorator(new ThreadContextTaskDecorator());
        configurer.setTaskExecutor(executor);
    }

    // Console 묶음에서 SQL 결과를 내는 요청 — Eval(scope 읽기 포함), Trace, Issue(질문의 근거 표). 콘솔 agent 는 실행기가 스스로 세운다.
    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new MaskingGroupInterceptor(AdminScreenGroup.CONSOLE))
                .addPathPatterns("/api/eval/**", "/scope/evals/**", "/trace/**", "/issues/**");
    }
}
