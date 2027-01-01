package com.daquv.quvi.service.auth.secondfactor;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.net.URLEncoder;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.OptionalLong;

/**
 * 시간 기반 일회용 비밀번호(RFC 6238, HMAC-SHA1·6자리·30초). 인증 앱(Google Authenticator 등)이 그대로 읽는 모양이다.
 *
 * <p>시계가 어긋난 기기를 받아 주려고 앞뒤 한 단계씩 더 본다. 같은 단계의 코드는 한 번만 받아들인다.
 */
@Component
public class TotpSecondFactor implements SecondFactor {

    public static final String TYPE = "TOTP";

    private static final int SECRET_BYTES = 20;
    private static final int DIGITS = 6;
    private static final long PERIOD_SECONDS = 30;
    private static final int DRIFT_STEPS = 1;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final String issuer;
    private final Clock clock;

    @Autowired
    public TotpSecondFactor(@Value("${quvi.auth.second-factor.issuer:quvi}") String issuer) {
        this(issuer, Clock.systemUTC());
    }

    TotpSecondFactor(String issuer, Clock clock) {
        this.issuer = issuer;
        this.clock = clock;
    }

    @Override
    public String type() {
        return TYPE;
    }

    @Override
    public Provisioning provision(String userId) {
        byte[] raw = new byte[SECRET_BYTES];
        RANDOM.nextBytes(raw);
        String secret = Base32.encode(raw);
        String label = encode(issuer) + ":" + encode(userId);
        String uri = "otpauth://totp/" + label + "?secret=" + secret + "&issuer=" + encode(issuer)
                + "&algorithm=SHA1&digits=" + DIGITS + "&period=" + PERIOD_SECONDS;
        return new Provisioning(secret, uri);
    }

    @Override
    public OptionalLong verify(String secret, String response, long lastStep) {
        String code = response == null ? "" : response.replace(" ", "").trim();
        if (code.length() != DIGITS || !code.chars().allMatch(Character::isDigit)) {
            return OptionalLong.empty();
        }
        byte[] key = Base32.decode(secret);
        long now = currentStep();
        long matched = -1;
        // 맞는 단계를 찾아도 끝까지 돈다 — 어느 단계에서 맞았는지가 응답 시간에 새지 않게.
        for (long step = now - DRIFT_STEPS; step <= now + DRIFT_STEPS; step++) {
            boolean equal = MessageDigest.isEqual(
                    codeAt(key, step).getBytes(StandardCharsets.UTF_8), code.getBytes(StandardCharsets.UTF_8));
            if (equal && step > lastStep && step > matched) {
                matched = step;
            }
        }
        return matched < 0 ? OptionalLong.empty() : OptionalLong.of(matched);
    }

    long currentStep() {
        return clock.instant().getEpochSecond() / PERIOD_SECONDS;
    }

    String codeAt(byte[] key, long step) {
        try {
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(key, "HmacSHA1"));
            byte[] counter = new byte[8];
            for (int i = 7; i >= 0; i--) {
                counter[i] = (byte) (step & 0xFF);
                step >>= 8;
            }
            byte[] hash = mac.doFinal(counter);
            int offset = hash[hash.length - 1] & 0x0F;
            int binary = ((hash[offset] & 0x7F) << 24) | ((hash[offset + 1] & 0xFF) << 16)
                    | ((hash[offset + 2] & 0xFF) << 8) | (hash[offset + 3] & 0xFF);
            int otp = binary % (int) Math.pow(10, DIGITS);
            return String.format("%0" + DIGITS + "d", otp);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String encode(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
