package com.daquv.quviagent.session;

import java.io.IOException;

import com.daquv.quviagent.relay.ToolFiles;

/**
 * 자기 도구를 쓰는 오케스트레이터의 턴이 보는 작업 공간 — 그 오케스트레이터는 파일을 컨테이너에서 읽고 쓰므로, 닿기 전에 컨테이너가 쓴 것을
 * 가져오고 새로 둔 것은 바로 컨테이너로 보낸다. 먼저 가져와야 컨테이너에만 있는 같은 이름의 파일을 덮지 않는다.
 */
final class OrchestratorToolFiles implements ToolFiles {

    private final ToolFiles inner;
    private final Runnable pullFiles;
    private final Runnable pushFiles;

    OrchestratorToolFiles(ToolFiles inner, Runnable pullFiles, Runnable pushFiles) {
        this.inner = inner;
        this.pullFiles = pullFiles;
        this.pushFiles = pushFiles;
    }

    @Override
    public Placed place(String name, byte[] bytes) throws IOException {
        pullFiles.run();
        Placed placed = inner.place(name, bytes);
        pushFiles.run();
        return placed;
    }

    @Override
    public byte[] read(String name) throws IOException {
        pullFiles.run();
        return inner.read(name);
    }
}
