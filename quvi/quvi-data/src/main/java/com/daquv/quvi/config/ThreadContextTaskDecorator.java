package com.daquv.quvi.config;

import com.daquv.quvi.config.observability.RequestDbStats;
import com.daquv.quvi.util.ThreadContextSnapshot;
import org.springframework.core.task.TaskDecorator;

/**
 * Submitter thread 의 문맥({@link ThreadContextSnapshot})을 worker thread 로 옮기는 TaskDecorator. Spring
 * ThreadPoolTaskExecutor 의 setTaskDecorator(...)에 등록해서 사용한다.
 *
 * <p>SecurityContext 를 함께 옮기는 이유: 사람이 시킨 일은 풀을 건너도 그 사람의 일이다. 신원이
 * 안 넘어오면 Semantic Layer Editor 판정({@code VersionWriteGuard.requireEditor})이 "사람이 없는 경로" 로
 * 보고 통과시킨다 — 역할이 없는 운영자가 agent 를 시켜 정의를 고칠 수 있게 된다.
 *
 * <p>데코레이트된 풀에서 도는 DB 작업이 요청 누적에서 빠지면 "총 3초인데 db 0ms" 처럼 판별표가 거짓말을
 * 하므로 {@link RequestDbStats} 도 같은 길로 옮긴다.
 */
public class ThreadContextTaskDecorator implements TaskDecorator {
    @Override
    public Runnable decorate(Runnable runnable) {
        ThreadContextSnapshot submitter = ThreadContextSnapshot.capture();
        return () -> {
            try (ThreadContextSnapshot.Binding bound = submitter.bind()) {
                runnable.run();
            }
        };
    }
}
