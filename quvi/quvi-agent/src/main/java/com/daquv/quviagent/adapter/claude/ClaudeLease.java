package com.daquv.quviagent.adapter.claude;

import java.nio.file.Path;

import com.daquv.quviagent.adapter.Lease;

/** Claude 어댑터가 해석하는 임대 — 로그인한 설정 디렉토리, 또는 장기 토큰. */
public sealed interface ClaudeLease extends Lease {

    /**
     * 세션 기록이 이 디렉토리에 있어 이어 열려면 같은 것이어야 한다. CLI 가 토큰 갱신을 쓰므로 읽기·쓰기가 된다. {@code token} 이
     * 있으면 계정이 그 장기 토큰으로 돈다 — 기록은 여전히 디렉토리에 있다. 토큰은 문자열로 찍히지 않는다.
     */
    record ConfigDir(Path dir, String token) implements ClaudeLease {

        public ConfigDir {
            if (dir == null) {
                throw new IllegalArgumentException("dir 가 필요하다");
            }
            token = token == null || token.isBlank() ? null : token;
        }

        public ConfigDir(Path dir) {
            this(dir, null);
        }

        @Override
        public String toString() {
            return "ConfigDir[dir=" + dir + (token == null ? "" : ", token=…") + "]";
        }
    }

    record LongLivedToken(String token) implements ClaudeLease {

        public LongLivedToken {
            if (token == null || token.isBlank()) {
                throw new IllegalArgumentException("token 이 필요하다");
            }
        }

        @Override
        public String toString() {
            return "LongLivedToken[]";
        }
    }
}
