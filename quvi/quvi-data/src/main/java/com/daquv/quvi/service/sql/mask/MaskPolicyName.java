package com.daquv.quvi.service.sql.mask;

import java.nio.charset.StandardCharsets;

/** API 응답에 싣는 마스킹 정책명 — quvi-data 는 해석하지 않으므로 받을 때 크기만 맞춘다. */
public final class MaskPolicyName {

    // 저장 칸이 VARCHAR(200) 이고 DBMS 에 따라 byte 로 센다 — 한글 정책명은 글자 수보다 byte 가 먼저 찬다.
    private static final int MAX_BYTES = 200;

    private MaskPolicyName() {
    }

    /** null 은 그대로(바꾸지 않음), 빈 값은 빈 문자열(지움). 넘치면 이유를 담아 던진다. */
    public static String normalize(String raw) {
        if (raw == null) {
            return null;
        }
        String stripped = raw.strip();
        if (stripped.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) {
            throw new IllegalArgumentException("Masking policy name is longer than " + MAX_BYTES + " bytes.");
        }
        return stripped;
    }
}
