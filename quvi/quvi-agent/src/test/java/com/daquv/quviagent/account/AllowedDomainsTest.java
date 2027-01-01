package com.daquv.quviagent.account;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * invariant — with allowed domains set, an ID token passes only with a verified email whose whole domain is one of them; one
 * of Google's passes only when its {@code hd} is one of them too, since a personal Google account can carry a company address.
 *
 * Rule: PID-I41
 */
class AllowedDomainsTest {

    private static final String GOOGLE = "https://accounts.google.com";
    private static final AllowedDomains DOMAINS = AllowedDomains.of(List.of("example.com, Partner.Example"));

    private static JsonNode claims(Map<String, Object> claims) {
        return JsonMappers.DEFAULT.valueToTree(claims);
    }

    @Test
    void onlyAWholeDomainOfTheListPasses() {
        for (String in : List.of("a@example.com", "a@EXAMPLE.Com", "a@partner.example")) {
            assertThat(DOMAINS.allowsEmail(in)).as(in).isTrue();
        }
        for (String out : List.of("a@personal.example", "a@sub.example.com", "a@notexample.com", "a@example.com.evil.example",
                "a@example.co", "a@example.com.", "a@evil.example@example.com", "a@example.com@evil.example", "example.com",
                "@example.com", "a@", "", "a@example.com ", "a@ex\u0430mple.com", "a@example\uFF0Ecom")) {
            assertThat(DOMAINS.allowsEmail(out)).as(out).isFalse();
        }
        // U+212A 는 소문자가 ASCII 'k' 다.
        assertThat(AllowedDomains.of(List.of("kite.example")).allowsEmail("a@\u212Aite.example")).isFalse();
    }

    @Test
    void anUnverifiedOrMissingEmailDoesNotPass() {
        JsonNode in = claims(Map.of("email", "a@example.com"));
        assertThat(DOMAINS.refusal("https://idp.example", in, true)).isEmpty();
        assertThat(DOMAINS.refusal("https://idp.example", in, false)).contains("NO_VERIFIED_EMAIL");
        assertThat(DOMAINS.refusal("https://idp.example", claims(Map.of()), true)).contains("NO_VERIFIED_EMAIL");
    }

    @Test
    void aGoogleAccountPassesOnlyAsAMemberOfAListedOrganization() {
        assertThat(DOMAINS.refusal(GOOGLE, claims(Map.of("email", "a@example.com", "hd", "example.com")), true)).isEmpty();
        assertThat(DOMAINS.refusal(GOOGLE, claims(Map.of("email", "a@example.com")), true)).contains("DOMAIN_NOT_ALLOWED");
        assertThat(DOMAINS.refusal(GOOGLE, claims(Map.of("email", "a@example.com", "hd", "other.example")), true))
                .contains("DOMAIN_NOT_ALLOWED");
        assertThat(DOMAINS.refusal(GOOGLE, claims(Map.of("email", "a@other.example", "hd", "example.com")), true))
                .contains("DOMAIN_NOT_ALLOWED");
        assertThat(DOMAINS.googleHint(GOOGLE)).contains("*");
        assertThat(DOMAINS.googleHint("https://idp.example")).isEmpty();
    }

    @Test
    void withNoDomainsNothingIsAsked() {
        assertThat(AllowedDomains.ANY.refusal(GOOGLE, claims(Map.of()), false)).isEmpty();
        assertThat(AllowedDomains.ANY.googleHint(GOOGLE)).isEmpty();
    }
}
