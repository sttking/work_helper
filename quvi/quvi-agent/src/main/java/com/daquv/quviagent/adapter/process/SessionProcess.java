package com.daquv.quviagent.adapter.process;

import java.io.IOException;
import java.time.Duration;
import java.util.Optional;

/**
 * 어댑터가 오케스트레이터 쪽과 말하는 통로 — 프로세스 하나와 줄 단위 글. 로컬 프로세스({@link LocalSessionProcess})든 컨테이너 안의
 * {@code exec} 든 어댑터는 이것만 안다.
 *
 * <p>계약: {@link #readLine} 은 한 스레드만 부른다. {@link #writeLine} 은 어느 스레드에서든 부를 수 있고 줄이 섞이지 않는다.
 */
public interface SessionProcess extends AutoCloseable {

    /** 줄 하나를 표준입력으로 보낸다. 줄바꿈은 이쪽이 붙인다 — {@code line} 에 줄바꿈이 있으면 안 된다. */
    void writeLine(String line) throws IOException;

    /** 표준출력 한 줄. 프로세스가 끝나 더 없으면 null. 줄이 올 때까지 막힌다. */
    String readLine() throws IOException;

    /** 프로세스가 끝나기를 기다린다. 끝났으면 true. */
    boolean waitForExit(Duration timeout) throws InterruptedException;

    /** 프로세스를 강제로 끝낸다. 두 번 불러도 된다. */
    void destroy();

    /** 끝난 프로세스가 남긴 것. 아직 끝나지 않았거나 알 수 없으면 비어 있다. */
    default Optional<ProcessEnd> end() {
        return Optional.empty();
    }

    @Override
    default void close() {
        destroy();
    }
}
