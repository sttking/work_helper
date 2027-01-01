package com.daquv.quvi.fixture;

import java.util.concurrent.Callable;

/**
 * changelog 적용을 JVM 안에서 한 줄로 세운다.
 *
 * <p>Liquibase 의 {@code Scope} 는 스레드에 걸리는 <b>스택</b>인데, 클래스 병렬 실행에서 두 update 가
 * 겹치면 서로의 스코프를 닫으려다 {@code "Cannot end scope X when currently at scope Y"} 로 죽는다.
 * 실패가 자기 테스트와 무관한 모양으로 나타나 원인을 찾기 어렵다.
 *
 * <p>JUnit 의 {@code @ResourceLock} 으로는 안 닿는다 — {@link AppliedChangelog} 의 적용은 테스트가
 * 아니라 static 초기화 안에서 일어난다. 그래서 락을 <b>자원 자리</b>에 둔다.
 */
public final class LiquibaseApply {

    private static final Object MONITOR = new Object();

    private LiquibaseApply() {
    }

    public static <T> T serialized(Callable<T> apply) throws Exception {
        synchronized (MONITOR) {
            return apply.call();
        }
    }

    public static void serialized(ThrowingRunnable apply) throws Exception {
        synchronized (MONITOR) {
            apply.run();
        }
    }

    @FunctionalInterface
    public interface ThrowingRunnable {
        void run() throws Exception;
    }
}
