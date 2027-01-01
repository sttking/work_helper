package com.daquv.quvi.entity;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;

/**
 * Eval Case 가 Eval 에서 서는 쪽 — train 은 판정 상세를 읽고 고치는 데 쓰고, held-out 은 집계로만 읽어 고친 것이 일반화했는지 잰다.
 *
 * <p>정하지 않은 케이스(열이 NULL)는 {@link #automaticOf} 가 case_key 로 정한다 — 쓰지 않으므로 Version 과 run 이 바뀌어도 같은
 * 쪽에 선다.
 */
public enum EvalSplit {

    TRAIN,
    HELD_OUT;

    /** 자동으로 held-out 에 서는 몫의 분모 — 다섯에 하나. */
    static final int HELD_OUT_ONE_IN = 5;

    /** 사람이 정한 값이 있으면 그것, 없으면 case_key 에서 정한 값. */
    public static EvalSplit of(EvalSplit stored, String caseKey) {
        return stored != null ? stored : automaticOf(caseKey);
    }

    // hashCode 가 아니라 digest 로 가른다 — 문자열 hashCode 의 낮은 자리는 UUID 꼴 키에서 고르게 퍼지지 않는다.
    static EvalSplit automaticOf(String caseKey) {
        if (caseKey == null || caseKey.isBlank()) {
            return TRAIN;
        }
        byte[] digest = sha256(caseKey.trim().toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8));
        int head = ((digest[0] & 0xff) << 24) | ((digest[1] & 0xff) << 16) | ((digest[2] & 0xff) << 8)
                | (digest[3] & 0xff);
        return Integer.remainderUnsigned(head, HELD_OUT_ONE_IN) == 0 ? HELD_OUT : TRAIN;
    }

    /** 도구·파일·화면의 철자({@code train}·{@code heldOut}) 또는 enum 이름. 비거나 모르는 값이면 null. */
    public static EvalSplit parse(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String v = value.strip().replace("-", "").replace("_", "").toLowerCase(Locale.ROOT);
        return switch (v) {
            case "train" -> TRAIN;
            case "heldout" -> HELD_OUT;
            default -> null;
        };
    }

    /** 도구·파일·화면이 쓰는 철자. */
    public String wire() {
        return this == TRAIN ? "train" : "heldOut";
    }

    private static byte[] sha256(byte[] bytes) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(bytes);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
