package com.daquv.quviagent.sandbox;

import java.nio.file.Path;
import java.util.List;

/** 호스트에 로그인 디렉토리가 없는 오케스트레이터 — 장기 토큰으로 돈다. 컨테이너 안의 디렉토리만 있고 오가는 파일이 없다. */
public final class BareHome implements OrchestratorHome {

    private final String containerDir;

    public BareHome(String containerDir) {
        this.containerDir = containerDir;
    }

    @Override
    public Path hostDir() {
        return null;
    }

    @Override
    public String containerDir() {
        return containerDir;
    }

    @Override
    public List<String> filesIn() {
        return List.of();
    }

    @Override
    public boolean takesBack(String name) {
        return false;
    }
}
