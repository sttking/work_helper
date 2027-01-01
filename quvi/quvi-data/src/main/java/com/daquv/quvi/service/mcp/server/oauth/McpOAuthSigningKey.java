package com.daquv.quvi.service.mcp.server.oauth;

import com.daquv.quvi.service.atrest.DeploymentSecrets;
import com.daquv.quvi.service.atrest.DeploymentSecrets.Name;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Optional;

/**
 * MCP authorization server 의 서명 키.
 *
 * <p>at-rest 키가 있으면 거기서 용도를 붙여 파생한다 — 배포에 새 비밀을 더하지 않는다. 없으면 처음 쓸 때 무작위로 뽑아
 * 배포 비밀 table 에 둔다. 기동마다 새로 뽑지 않는 것은 refresh token 이 몇 주를 살기 때문이다 — 재기동마다 키가 바뀌면 배포할
 * 때마다 MCP client 를 쓰는 사람 전원이 다시 로그인해야 한다. 7일을 사는 링크 둘(결과 파일·알림 응답)도 at-rest 키가 없으면
 * 이 키에서 파생한다.
 */
@Slf4j
@Component
public class McpOAuthSigningKey {

    private static final String HMAC = "HmacSHA256";
    // 용도 표지 — 같은 at-rest 키로 결과 파일 링크도 서명한다. 섞이지 않게 용도를 붙여 파생한다.
    private static final byte[] PURPOSE = "quvi-mcp-oauth-v1".getBytes(StandardCharsets.UTF_8);

    private final String atRestKeyB64;
    private final DeploymentSecrets secrets;
    private volatile byte[] key;

    public McpOAuthSigningKey(@Value("${quvi.security.at-rest-key:}") String atRestKeyB64,
                              DeploymentSecrets secrets) {
        this.atRestKeyB64 = atRestKeyB64;
        this.secrets = secrets;
    }

    byte[] key() {
        byte[] k = key;
        if (k == null) {
            synchronized (this) {
                if (key == null) {
                    key = load();
                }
                k = key;
            }
        }
        return k;
    }

    /** 이 키에서 용도를 붙여 파생한 32바이트. 같은 배포의 instance 는 모두 같은 값을 얻는다. */
    public byte[] derive(String purpose) {
        return hmac(key(), purpose);
    }

    /**
     * at-rest 키가 없던 때 DB 에 둔 키에서 파생한 값 — at-rest 키가 들어와 {@link #derive} 가 옮겨 간 뒤에도 그 키는 남아 있다.
     * 그런 키를 둔 적이 없으면 empty.
     */
    public Optional<byte[]> deriveFromStored(String purpose) {
        return secrets.find(Name.MCP_OAUTH_SIGNING_KEY).filter(stored -> !stored.isBlank())
                .map(stored -> hmac(Base64.getDecoder().decode(stored.trim()), purpose));
    }

    /**
     * at-rest 키가 없던 때 DB 에 평문으로 둔 키를 지운다. at-rest 키가 없으면 아무것도 하지 않는다 — 그때는 그 키가 지금 서명 키다.
     * 지운 뒤 {@link #deriveFromStored} 는 empty 라, 그 키에서 뜬 값이 필요한 쪽이 먼저 떠서 간직해 둔 뒤에만 부른다.
     */
    public void forgetStored() {
        if (atRestKeyB64 == null || atRestKeyB64.isBlank()) {
            return;
        }
        if (secrets.delete(Name.MCP_OAUTH_SIGNING_KEY)) {
            log.info("at-rest 키가 들어와 DB 에 평문으로 두었던 MCP OAuth 서명 키를 지웠다.");
        }
    }

    private static byte[] hmac(byte[] key, String purpose) {
        try {
            Mac mac = Mac.getInstance(HMAC);
            mac.init(new SecretKeySpec(key, HMAC));
            return mac.doFinal(purpose.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private byte[] load() {
        if (atRestKeyB64 != null && !atRestKeyB64.isBlank()) {
            try {
                Mac mac = Mac.getInstance(HMAC);
                mac.init(new SecretKeySpec(Base64.getDecoder().decode(atRestKeyB64.trim()), HMAC));
                return mac.doFinal(PURPOSE);
            } catch (GeneralSecurityException e) {
                throw new IllegalStateException(e);
            }
        }
        String stored = secrets.find(Name.MCP_OAUTH_SIGNING_KEY).orElse(null);
        if (stored == null || stored.isBlank()) {
            byte[] random = new byte[32];
            new SecureRandom().nextBytes(random);
            String mine = Base64.getEncoder().encodeToString(random);
            // 덮어쓰지 않는다 — 동시에 처음 쓴 instance 둘이 덮어쓰면 서로 다른 키를 캐시한 채 남아, 한쪽이 낸 token·링크가
            // 다른 쪽에서 열리지 않고 진 쪽이 재기동하면 제가 낸 것이 모두 닫힌다. 먼저 넣은 키로 모두 맞춘다.
            stored = secrets.insertIfAbsent(Name.MCP_OAUTH_SIGNING_KEY, mine);
            if (mine.equals(stored)) {
                log.warn("quvi.security.at-rest-key 미설정 — MCP OAuth 서명 키를 새로 뽑아 DB 에 평문으로 두었다. "
                        + "at-rest 키를 설정하면 그 키에서 파생하고 이 칸은 쓰지 않는다.");
            }
        }
        return Base64.getDecoder().decode(stored.trim());
    }
}
