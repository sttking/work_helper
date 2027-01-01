package com.daquv.quviagent.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.time.Clock;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.atrest.DeploymentSecrets;
import com.daquv.quviagent.atrest.SignedPayloads;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Purpose: invariant — a person who opens a secret card's link signed out and signs in through the company's SSO comes back
 * to that same address with its {@code ?card=} query, while no address outside this platform is ever returned to. The
 * address rides in the signed state cookie, so the longest one kept is one whose cookie a browser still stores (it drops
 * a cookie over 4096 bytes without a word, which would end the sign-in on a state error instead of at the card).
 */
class IdpLoginReturnTest {

    private static final String PAGE = "/quvi-bot/secret-card?card=";

    private static String link(int totalChars) {
        return PAGE + "A".repeat(totalChars - PAGE.length());
    }

    @Test
    void aSecretCardLinkComesBackWithItsQuery() {
        String link = link(2000);

        assertThat(IdpLogin.safeReturn(link)).isEqualTo(link);
    }

    @Test
    void theLongestAddressKeptFitsInAStateCookieABrowserStores() {
        DeploymentSecrets secrets = mock(DeploymentSecrets.class);
        when(secrets.derive(anyString(), anyString())).thenReturn(new byte[32]);
        String kept = IdpLogin.safeReturn(link(IdpLogin.MAX_RETURN_CHARS));
        ObjectNode body = JsonMappers.DEFAULT.createObjectNode().put("s", "s".repeat(32)).put("n", "n".repeat(32))
                .put("v", "v".repeat(64)).put("rt", kept);

        String cookie = new SignedPayloads(secrets, Clock.systemUTC())
                .sign(IdpLogin.STATE_PURPOSE, body, IdpLogin.STATE_SECONDS);

        assertThat(kept).hasSize(IdpLogin.MAX_RETURN_CHARS);
        // 이름·속성(Path, SameSite, Max-Age …)이 쿠키 한 줄의 4096 바이트에 함께 든다.
        String line = "quvi_idp=" + cookie + "; Path=/api/auth/idp; Max-Age=600; Expires=Fri, 18 Dec 2026 00:00:00 GMT;"
                + " HttpOnly; Secure; SameSite=Lax";
        assertThat(line.getBytes(StandardCharsets.UTF_8).length).isLessThan(4096);
    }

    @Test
    void anAddressTooLongForThatCookieGoesToTheFirstScreen() {
        assertThat(IdpLogin.safeReturn(link(IdpLogin.MAX_RETURN_CHARS + 1))).isEqualTo("/");
    }

    @Test
    void noAddressOutsideThisPlatformIsReturnedTo() {
        for (String outside : new String[] {null, "", "https://evil.example/", "//evil.example/", "evil", "/\\evil.example",
                "/ok\nSet-Cookie: x=1"}) {
            assertThat(IdpLogin.safeReturn(outside)).as(String.valueOf(outside)).isEqualTo("/");
        }
    }
}
