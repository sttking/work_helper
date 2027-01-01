package com.daquv.quviagent.adapter.codex;

import java.nio.file.Path;

import com.daquv.quviagent.adapter.CredentialSource;
import com.daquv.quviagent.adapter.Lease;

/** {@code single} — 구독 하나. 모든 대화가 같은 Codex 홈 하나를 쓴다. 풀과 사람별 임대는 다른 출처다. */
public final class CodexCredentials {

    private CodexCredentials() {
    }

    public static CredentialSource singleHome(Path codexHome) {
        CodexLease lease = new CodexLease(codexHome);
        return new CredentialSource() {
            @Override
            public Lease acquire(String owner, String sessionId) {
                return lease;
            }
        };
    }
}
