package com.daquv.quviagent.scim;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Locale;
import java.util.Optional;

import org.springframework.stereotype.Service;

import com.daquv.quviagent.atrest.DeploymentSecrets;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.AuditLog;
import com.daquv.quviagent.support.Hashes;

/**
 * 배포의 SCIM 토큰 — Access Admin 이 내고 갈고 걷는다. 낸 답에서 한 번만 보이고, 남는 것은 그 해시를 at-rest 키로 봉인한 것뿐이다(다른 배포
 * 비밀과 같은 표, 키를 바꾸면 함께 다시 봉인된다).
 *
 * <p>계약: 요청마다 DB 에서 읽는다 — 다른 인스턴스가 갈거나 걷은 토큰은 다음 요청부터 받지 않는다. 토큰·해시는 로그·감사에 싣지 않는다.
 */
@Service
class ScimTokens {

    static final String SECRET = "scimTokenHash";
    private static final String PREFIX = "scim_";
    private static final SecureRandom RANDOM = new SecureRandom();

    enum Check {
        /** 낸 토큰이 없다 — 문이 없는 것과 같다. */
        NOT_ISSUED,
        REFUSED,
        ACCEPTED
    }

    /** 낸 토큰의 상태 — 값은 없다. */
    record Status(boolean issued, Instant issuedAt) {
    }

    /** 방금 낸 토큰 — {@code token} 은 이 답에만 있다. */
    record Issued(String token, Instant issuedAt) {
        @Override
        public String toString() {
            return "Issued[hidden]";
        }
    }

    private final DeploymentSecrets secrets;
    private final AuditLog audit;

    ScimTokens(DeploymentSecrets secrets, AuditLog audit) {
        this.secrets = secrets;
        this.audit = audit;
    }

    Check check(String authorization) {
        Optional<DeploymentSecrets.Kept> kept = secrets.kept(SECRET);
        if (kept.isEmpty()) {
            return Check.NOT_ISSUED;
        }
        if (authorization == null || authorization.length() < 8
                || !authorization.substring(0, 7).toLowerCase(Locale.ROOT).equals("bearer ")) {
            return Check.REFUSED;
        }
        String hash = Hashes.sha256Hex(authorization.substring(7).strip());
        return MessageDigest.isEqual(hash.getBytes(StandardCharsets.US_ASCII),
                kept.get().value().getBytes(StandardCharsets.US_ASCII)) ? Check.ACCEPTED : Check.REFUSED;
    }

    Status status() {
        return secrets.kept(SECRET).map(k -> new Status(true, k.createdAt().toInstant(ZoneOffset.UTC)))
                .orElse(new Status(false, null));
    }

    /** 새 토큰을 내고 앞의 것을 무효로 한다. */
    Issued issue(String actor) {
        byte[] raw = new byte[32];
        RANDOM.nextBytes(raw);
        String token = PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        DeploymentSecrets.Kept kept = secrets.keep(SECRET, Hashes.sha256Hex(token));
        audit.record(new AuditEntry(Instant.now(), null, null, actor, AuditEntry.Action.SCIM_TOKEN_CHANGED,
                "scim-token", null, "issue", null, null));
        return new Issued(token, kept.createdAt().toInstant(ZoneOffset.UTC));
    }

    /** 걷는다 — 그 뒤로 SCIM 문은 없다(404). 없으면 아무것도 하지 않고 줄도 남기지 않는다. */
    void revoke(String actor) {
        if (secrets.drop(SECRET)) {
            audit.record(new AuditEntry(Instant.now(), null, null, actor, AuditEntry.Action.SCIM_TOKEN_CHANGED,
                    "scim-token", null, "revoke", null, null));
        }
    }
}
