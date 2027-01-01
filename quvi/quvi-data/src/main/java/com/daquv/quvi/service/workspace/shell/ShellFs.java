package com.daquv.quvi.service.workspace.shell;

import java.io.IOException;
import java.time.Instant;
import java.util.List;

/**
 * {@link Shell} 이 닿는 유일한 세계 — 한 작업 공간. 경로는 작업 공간 기준 상대 경로로, {@code /} 로 잇고 {@code .}·{@code ..}
 * 가 풀린 채 온다({@code ""} 는 뿌리). 작업 공간 밖으로 나가는 경로는 Shell 이 먼저 막는다.
 *
 * <p>agent 에게 보일 거절(쓰기 금지 영역, 파일 크기 한도 등)은 {@link ShellFsException} 으로 던진다 — 그 message 가 그대로
 * agent 에게 간다. 다른 IOException 의 message 는 보이지 않는다(호스트 경로가 실릴 수 있어서).
 */
public interface ShellFs {

    boolean exists(String path);

    boolean isDirectory(String path);

    /** 바로 아래 자식의 이름, 정렬해서. */
    List<String> children(String dir) throws IOException;

    byte[] read(String path) throws IOException;

    long size(String path) throws IOException;

    Instant modified(String path) throws IOException;

    /** 만들거나 덮어쓴다. 부모 디렉터리가 없으면 만든다. */
    void write(String path, byte[] bytes) throws IOException;

    void mkdirs(String dir) throws IOException;

    void move(String from, String to) throws IOException;

    /** 파일 하나 또는 빈 디렉터리 하나. */
    void delete(String path) throws IOException;
}
