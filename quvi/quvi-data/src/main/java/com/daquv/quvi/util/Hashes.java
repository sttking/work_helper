package com.daquv.quvi.util;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** 저장·비교되는 키를 만드는 해시. */
public final class Hashes {

    private Hashes() {}

    /** UTF-8 바이트의 SHA-256 을 소문자 hex 64자로. */
    public static String sha256Hex(String text) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            // SHA-256 은 모든 JRE 필수 구현이다. 다른 형식의 키로 조용히 내려가면 저장된 키와 소리 없이
            // 어긋나므로 대체 없이 즉시 실패한다.
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    /** {@link #sha256Hex(String)} 의 앞 {@code bytes} byte 만 소문자 hex 로 — 길이 {@code 2 * bytes}. 범위는 1~32. */
    public static String sha256Hex(String text, int bytes) {
        return sha256Hex(text).substring(0, bytes * 2);
    }
}
