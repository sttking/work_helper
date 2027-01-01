package com.daquv.quviagent.adapter.codex;

import java.nio.file.Path;

import com.daquv.quviagent.adapter.Lease;

/**
 * Codex 어댑터가 해석하는 임대 — 로그인한 Codex 홈 디렉토리({@code CODEX_HOME}). thread 기록(rollout)이 이 디렉토리에 있어 이어
 * 열려면 같은 것이어야 한다.
 */
public record CodexLease(Path home) implements Lease {

    public CodexLease {
        if (home == null) {
            throw new IllegalArgumentException("home 이 필요하다");
        }
    }
}
