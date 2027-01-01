package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.service.mcp.server.oauth.McpOAuthSigningKey;
import org.junit.jupiter.api.Test;

import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 서명된 값은 그 용도의 키로 낸 것만 열리고, 고치거나 다른 용도의 것을 내밀면 열리지 않는다.
 */
class McpSignedEnvelopeTest {

    private static final String KEY = Base64.getEncoder().encodeToString(new byte[32]);
    private final McpOAuthSigningKey signingKey = new McpOAuthSigningKey(KEY, null);

    @Test
    void opensWhatItSealedAndRefusesAlteredOrForeignOnes() {
        McpSignedEnvelope full = new McpSignedEnvelope(signingKey, "purpose-a", McpSignedEnvelope.FULL_TAG);
        McpSignedEnvelope cut = new McpSignedEnvelope(signingKey, "purpose-a", 16);
        McpSignedEnvelope other = new McpSignedEnvelope(signingKey, "purpose-b", McpSignedEnvelope.FULL_TAG);

        String sealed = full.seal("Ym9keQ");

        assertThat(full.open(sealed)).contains("Ym9keQ");
        assertThat(full.open("Ym9keR" + sealed.substring(6))).isEmpty();
        assertThat(full.open(sealed.substring(0, sealed.length() - 1) + "A")).isEmpty();
        assertThat(full.open("Ym9keQ")).isEmpty();
        assertThat(full.open(".abc")).isEmpty();
        assertThat(other.open(sealed)).isEmpty();
        // 자른 태그는 짧고, 전체 태그로 낸 것과 서로 열리지 않는다
        String shortSealed = cut.seal("Ym9keQ");
        assertThat(shortSealed.length()).isLessThan(sealed.length());
        assertThat(cut.open(shortSealed)).contains("Ym9keQ");
        assertThat(full.open(shortSealed)).isEmpty();
    }
}
