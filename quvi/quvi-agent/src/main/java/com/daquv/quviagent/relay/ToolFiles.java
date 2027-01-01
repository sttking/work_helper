package com.daquv.quviagent.relay;

import java.io.IOException;

/**
 * 한 턴의 도구 호출이 보는 작업 공간 — 도구가 내준 파일이 들어오는 자리이자 도구 인자의 참조가 가리키는 자리다. 바이트는 이 문과
 * 서버 사이로만 오가고 모델에게 가지 않는다.
 *
 * <p>계약: 작업 공간 주인의 턴에만 준다({@link ToolGate#files}) — 다른 참가자의 턴에는 주지 않는다. 구현은 작업 공간의 파일 상한을
 * 따르고, 어길 때 {@link IllegalArgumentException} 을 던진다. 메시지에 바이트는 없다.
 */
public interface ToolFiles {

    /** 들어온 파일 하나 — {@code name} 은 작업 공간 안의 이름({@code outputs/...}). */
    record Placed(String name, long sizeBytes) {
    }

    /**
     * 도구가 내준 파일을 {@code outputs/} 아래에 둔다. 같은 이름이 있으면 덮지 않고 {@code name (2).ext} 로 비켜 둔다.
     *
     * @throws IllegalArgumentException 파일 상한을 넘었거나 쓸 수 없는 이름
     */
    Placed place(String name, byte[] bytes) throws IOException;

    /**
     * 작업 공간의 파일 하나의 내용 — 올린 파일도 만든 파일도 읽는다.
     *
     * @throws java.nio.file.NoSuchFileException 그런 파일이 없을 때
     * @throws IllegalArgumentException 파일 상한을 넘었을 때
     */
    byte[] read(String name) throws IOException;
}
