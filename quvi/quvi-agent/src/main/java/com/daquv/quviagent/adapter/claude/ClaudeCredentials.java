package com.daquv.quviagent.adapter.claude;

import java.nio.file.Path;

import com.daquv.quviagent.adapter.CredentialSource;
import com.daquv.quviagent.adapter.Lease;

/**
 * {@code single} — 구독 하나. 모든 대화가 같은 설정 디렉토리 하나, 또는 장기 토큰 하나를 쓴다. 풀과 사람별 임대는 다른 출처다.
 */
public final class ClaudeCredentials {

    private ClaudeCredentials() {
    }

    public static CredentialSource singleDirectory(Path configDir) {
        return single(new ClaudeLease.ConfigDir(configDir));
    }

    public static CredentialSource singleToken(String longLivedToken) {
        return single(new ClaudeLease.LongLivedToken(longLivedToken));
    }

    private static CredentialSource single(ClaudeLease lease) {
        return new CredentialSource() {
            @Override
            public Lease acquire(String owner, String sessionId) {
                return lease;
            }
        };
    }
}
