package com.daquv.quviagent.runtime.llm;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * 같은 대화의 LLM 요청을 provider 의 같은 cache 로 보내는 라우팅 키 — 대화(Session)마다 하나. key file 의 header 값
 * {@code {cache_key}} 자리에 실린다(gateway 의 세션 고정 header). quvi-data 의 {@code LlmCacheKey} 와 같은 값을 만든다.
 *
 * <p>provider 로 나가는 값이라 id 를 그대로 싣지 않고 hash 한다 — 같은 대화면 같은 키이고, 키에서 대화를 되찾을 수 없다.
 */
public final class LlmCacheKey {

    private LlmCacheKey() {
    }

    /** 대화가 없으면 null — 싣지 않는다. */
    public static String of(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            return null;
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(("s:" + sessionId).getBytes(StandardCharsets.UTF_8));
            return "quvi-" + HexFormat.of().formatHex(digest, 0, 16);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
