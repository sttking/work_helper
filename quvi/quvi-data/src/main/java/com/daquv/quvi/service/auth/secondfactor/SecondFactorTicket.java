package com.daquv.quvi.service.auth.secondfactor;

import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthSigningKey;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.Base64;

/**
 * 비밀번호는 통과했고 2차 인증이 남았다는 증표. 서명된 문자열 하나라 서버가 아무것도 들고 있지 않고, 어느 instance 가 받아도
 * 같은 답이다.
 *
 * <p>계약: 증표는 <b>그 사람·그 단계(확인·등록)에만</b> 맞고 짧게 산다. 로그인이 아니다 — 이것만으로는 아무 자원도 열리지 않는다.
 * 같은 증표로 여러 번 시도할 수 있으므로 시도 횟수는 증표가 아니라 {@code LoginAttemptGuard} 가 id 단위로 막는다.
 */
@Component
public class SecondFactorTicket {

    public enum Purpose { VERIFY, ENROLL }

    private static final String PREFIX = "sf1.";
    private static final String HMAC = "HmacSHA256";
    // 같은 배포 키로 다른 서명(MCP token·결과 파일 링크)도 만든다 — 섞이지 않게 용도를 붙여 파생한다.
    private static final String KEY_PURPOSE = "quvi-second-factor-ticket-v1";

    private final McpOAuthSigningKey signingKey;
    private final long ttlSeconds;
    private final Clock clock;

    @Autowired
    public SecondFactorTicket(McpOAuthSigningKey signingKey,
                              @Value("${quvi.auth.second-factor.ticket-minutes:5}") long ttlMinutes) {
        this(signingKey, ttlMinutes * 60, Clock.systemUTC());
    }

    SecondFactorTicket(McpOAuthSigningKey signingKey, long ttlSeconds, Clock clock) {
        this.signingKey = signingKey;
        this.ttlSeconds = ttlSeconds;
        this.clock = clock;
    }

    public String issue(String userId, Purpose purpose) {
        long exp = clock.instant().getEpochSecond() + ttlSeconds;
        // userId 를 마지막에 둔다 — id 안에 구분자가 있어도 앞 두 칸은 깨지지 않는다.
        String payload = purpose.name() + "|" + exp + "|" + userId;
        String body = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(payload.getBytes(StandardCharsets.UTF_8));
        return PREFIX + body + "." + sign(body);
    }

    /** @return 증표가 가리키는 로그인 id. 위조·만료·다른 단계의 증표면 {@code SECOND_FACTOR_TICKET_INVALID} */
    public String requireUser(String ticket, Purpose purpose) {
        try {
            if (ticket == null || !ticket.startsWith(PREFIX)) {
                throw invalid();
            }
            String rest = ticket.substring(PREFIX.length());
            int dot = rest.lastIndexOf('.');
            if (dot < 0) {
                throw invalid();
            }
            String body = rest.substring(0, dot);
            String mac = rest.substring(dot + 1);
            if (!MessageDigest.isEqual(sign(body).getBytes(StandardCharsets.UTF_8), mac.getBytes(StandardCharsets.UTF_8))) {
                throw invalid();
            }
            String[] parts = new String(Base64.getUrlDecoder().decode(body), StandardCharsets.UTF_8).split("\\|", 3);
            if (parts.length != 3 || !purpose.name().equals(parts[0])
                    || clock.instant().getEpochSecond() > Long.parseLong(parts[1])) {
                throw invalid();
            }
            return parts[2];
        } catch (IllegalArgumentException e) {
            throw invalid();
        }
    }

    private String sign(String body) {
        try {
            Mac mac = Mac.getInstance(HMAC);
            mac.init(new SecretKeySpec(signingKey.derive(KEY_PURPOSE), HMAC));
            return Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(mac.doFinal(body.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static BusinessException invalid() {
        return new BusinessException(ExceptionMessage.SECOND_FACTOR_TICKET_INVALID);
    }
}
