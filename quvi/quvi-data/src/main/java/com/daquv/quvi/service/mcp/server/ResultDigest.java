package com.daquv.quvi.service.mcp.server;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Base64;
import java.util.HexFormat;
import java.util.function.Consumer;

/**
 * 한 결과의 모든 행을 순서대로 이은 서명 — 같은 결과를 다른 실행에서 다시 읽었는지 가르는 값이다. 값(행 내용)은 낼 수 없으므로 서버의
 * 비밀로 서명한다: 서명이 없으면 가려진 칸의 원본을 짐작해 맞춰 보는 길이 된다.
 *
 * <p>계약: 행은 가리기 전 것을 순서대로 한 번씩 {@link #accept} 에 준다. 한 객체는 한 실행에 쓰고 스레드 사이에서 쓰지 않는다.
 */
final class ResultDigest implements Consumer<Object[]> {

    private static final String HMAC = "HmacSHA256";
    private static final byte CELL_END = 0x1f;
    private static final byte ROW_END = 0x1e;
    private static final byte NULL_MARK = 0x00;
    private static final int ID_BYTES = 16;

    private final Mac mac;

    ResultDigest(byte[] key, String endpointId, String userId) {
        try {
            mac = Mac.getInstance(HMAC);
            mac.init(new SecretKeySpec(key, HMAC));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
        // 부른 사람과 endpoint 에 묶는다 — 다른 사람의 같은 결과와 값이 같아지지 않는다.
        mac.update(endpointId.getBytes(StandardCharsets.UTF_8));
        mac.update(ROW_END);
        mac.update(userId.getBytes(StandardCharsets.UTF_8));
        mac.update(ROW_END);
    }

    @Override
    public void accept(Object[] row) {
        if (row != null) {
            for (Object cell : row) {
                if (cell == null) {
                    mac.update(NULL_MARK);
                } else {
                    // byte[] 의 toString 은 실행마다 다르다.
                    String text = cell instanceof byte[] bytes ? Base64.getEncoder().encodeToString(bytes)
                            : String.valueOf(cell);
                    mac.update(text.getBytes(StandardCharsets.UTF_8));
                }
                mac.update(CELL_END);
            }
        }
        mac.update(ROW_END);
    }

    String finish() {
        byte[] full = mac.doFinal();
        return HexFormat.of().formatHex(full, 0, ID_BYTES);
    }
}
