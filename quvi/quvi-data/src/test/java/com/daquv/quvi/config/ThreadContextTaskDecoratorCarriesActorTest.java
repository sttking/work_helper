package com.daquv.quvi.config;

import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.service.sl.VersionWriteGuard;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: incident — 2026-10-13, agent 의 tool 이 도는 풀에서 신원이 넘어오지 않아
 * Semantic Layer Editor 판정이 "사람이 없는 경로" 로 보고 통과했다. Editor 역할이 없는 Universe Admin·master 가
 * agent 를 시켜 branch 의 정의를 고칠 수 있었다. 사람이 시킨 일은 풀을 건너도 그 사람의 일이다.
 */
@DisplayName("ThreadContextTaskDecorator 를 단 풀은 시킨 사람의 신원을 worker 스레드까지 옮긴다")
class ThreadContextTaskDecoratorCarriesActorTest {

    private final ThreadPoolTaskExecutor executor = decoratedPool();

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
        executor.shutdown();
    }

    @Test
    @DisplayName("Editor 가 아닌 운영자가 시킨 정의 편집은 worker 에서도 거절된다")
    void nonEditorIsRejectedOnTheWorker() {
        authenticate(Set.of(QuviRole.UNIVERSE_ADMIN));

        CompletableFuture<Void> run = CompletableFuture.runAsync(VersionWriteGuard::requireEditor, executor);

        assertThatThrownBy(run::join)
                .isInstanceOf(CompletionException.class)
                .hasCauseInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("Editor 가 시킨 편집은 두 번 건너뛴 worker 에서도 그 사람으로 돈다")
    void editorIdentitySurvivesChainedHops() {
        authenticate(Set.of(QuviRole.SL_EDITOR));

        String onSecondHop = CompletableFuture.supplyAsync(AuthContext::getCurrentUserId, executor)
                .thenApplyAsync(first -> {
                    VersionWriteGuard.requireEditor();
                    return first + "/" + AuthContext.getCurrentUserId();
                }, executor)
                .join();

        assertThat(onSecondHop).isEqualTo("qv_editor/qv_editor");
    }

    @Test
    @DisplayName("worker 는 일이 끝나면 신원을 비운다 — 다음 작업이 남의 신원으로 돌지 않는다")
    void workerForgetsTheActorAfterTheTask() {
        authenticate(Set.of(QuviRole.SL_EDITOR));
        CompletableFuture.runAsync(() -> { }, executor).join();
        SecurityContextHolder.clearContext();

        boolean authenticatedOnWorker = CompletableFuture
                .supplyAsync(AuthContext::isAuthenticated, executor).join();

        assertThat(authenticatedOnWorker).isFalse();
    }

    private static ThreadPoolTaskExecutor decoratedPool() {
        ThreadPoolTaskExecutor pool = new ThreadPoolTaskExecutor();
        pool.setCorePoolSize(1);
        pool.setMaxPoolSize(1);
        pool.setTaskDecorator(new ThreadContextTaskDecorator());
        pool.initialize();
        return pool;
    }

    private static void authenticate(Set<QuviRole> roles) {
        User user = User.builder().userId("qv_editor").build();
        QuviUserDetails details = new QuviUserDetails(user, roles);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
    }
}
