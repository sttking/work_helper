package com.daquv.quviagent.account;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.OptionalLong;
import java.util.function.Supplier;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * 시간 기반 일회용 비밀번호(RFC 6238, HMAC-SHA1·6자리·30초) — quvi-data 의 것과 같은 모양이라 넘겨받은 등록이 그대로 맞는다. 시계가
 * 어긋난 기기를 받아 주려고 앞뒤 한 단계씩 더 보고, {@code lastStep} 이하의 단계는 받지 않는다.
 */
final class Totp {

    static final String TYPE = "TOTP";

    private static final int SECRET_BYTES = 20;
    private static final int DIGITS = 6;
    private static final long PERIOD_SECONDS = 30;
    private static final int DRIFT_STEPS = 1;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final Supplier<String> issuer;
    private final Clock clock;

    Totp(Supplier<String> issuer, Clock clock) {
        this.issuer = issuer;
        this.clock = clock;
    }

    TotpEnrollment provision(String userId) {
        byte[] raw = new byte[SECRET_BYTES];
        RANDOM.nextBytes(raw);
        String secret = Base32.encode(raw);
        String shown = encode(issuer.get());
        String uri = "otpauth://totp/" + shown + ":" + encode(userId) + "?secret=" + secret + "&issuer="
                + shown + "&algorithm=SHA1&digits=" + DIGITS + "&period=" + PERIOD_SECONDS;
        return new TotpEnrollment(secret, uri);
    }

    /** 맞은 단계, 아니면 비어 있다. */
    OptionalLong verify(String secret, String response, long lastStep) {
        String code = response == null ? "" : response.replace(" ", "").strip();
        if (code.length() != DIGITS || !code.chars().allMatch(Character::isDigit)) {
            return OptionalLong.empty();
        }
        byte[] key = Base32.decode(secret);
        long now = currentStep();
        long matched = -1;
        // 맞는 단계를 찾아도 끝까지 돈다 — 어느 단계에서 맞았는지가 응답 시간에 새지 않게.
        for (long step = now - DRIFT_STEPS; step <= now + DRIFT_STEPS; step++) {
            boolean equal = MessageDigest.isEqual(codeAt(key, step).getBytes(StandardCharsets.UTF_8),
                    code.getBytes(StandardCharsets.UTF_8));
            if (equal && step > lastStep && step > matched) {
                matched = step;
            }
        }
        return matched < 0 ? OptionalLong.empty() : OptionalLong.of(matched);
    }

    long currentStep() {
        return clock.instant().getEpochSecond() / PERIOD_SECONDS;
    }

    static String codeAt(byte[] key, long step) {
        try {
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(key, "HmacSHA1"));
            byte[] counter = new byte[8];
            long s = step;
            for (int i = 7; i >= 0; i--) {
                counter[i] = (byte) (s & 0xFF);
                s >>= 8;
            }
            byte[] hash = mac.doFinal(counter);
            int offset = hash[hash.length - 1] & 0x0F;
            int binary = ((hash[offset] & 0x7F) << 24) | ((hash[offset + 1] & 0xFF) << 16)
                    | ((hash[offset + 2] & 0xFF) << 8) | (hash[offset + 3] & 0xFF);
            return String.format("%06d", binary % 1_000_000);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String encode(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
