package com.daquv.quviagent.issuer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.daquv.quviagent.account.Account;
import com.daquv.quviagent.account.AccountAudit;
import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.account.Role;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Purpose: invariant — the token a registered outside server receives names the person and that one server and carries
 * the scopes it was given and nothing of quvi's own: no role, Custom Role, Universe, Request Attribute or Inquiry
 * Purpose. With no scope there is no {@code scope} claim.
 *
 * Rule: PID-C1, QAP-I2
 */
class ScopedTokensCarryNothingOfQuviTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String ERP = "https://mcp.example.com/erp";

    private PersonRunChecks tokens;

    @BeforeEach
    void setUp() {
        SigningKeys keys = mock(SigningKeys.class);
        when(keys.sign(any(ObjectNode.class), anyString())).thenAnswer(inv -> "e30."
                + Base64.getUrlEncoder().withoutPadding().encodeToString(
                        inv.getArgument(0, ObjectNode.class).toString().getBytes(StandardCharsets.UTF_8)) + ".sig");
        Accounts accounts = mock(Accounts.class);
        when(accounts.usable("user1")).thenReturn(Optional.of(new Account("user1", "User One",
                Set.of(Role.SL_EDITOR), List.of(11L), 7L, List.of(7L), Map.of("region", "north"))));
        IssuerSettings settings = IssuerSettings.of("https://quring.example", null,
                Duration.ofMinutes(5), Duration.ofMinutes(5), Duration.ofMinutes(60), Duration.ofDays(30));
        tokens = new PersonRunChecks(accounts, mock(AccountAudit.class),
                new AccessTokens(keys, settings.issuer(), Clock.systemUTC()), settings);
    }

    @Test
    void theTokenForARegisteredServerCarriesTheScopesAndNoClaimOfQuvis() {
        JsonNode claims = claims(tokens.mintFor("user1", ERP, Set.of("erp.orders.write", "erp.orders.read"))
                .orElseThrow());

        assertThat(claims.path("sub").asText()).isEqualTo("user1");
        assertThat(claims.path("aud").asText()).isEqualTo(ERP);
        assertThat(claims.path("scope").asText()).isEqualTo("erp.orders.read erp.orders.write");
        List<String> names = new ArrayList<>();
        claims.fieldNames().forEachRemaining(names::add);
        assertThat(names).containsExactlyInAnyOrder("iss", "sub", "aud", "iat", "exp", "jti", "client_id", "name",
                "scope");
    }

    @Test
    void aPersonWithNoScopeGetsATokenWithoutAScopeClaim_andAnUnusableAccountGetsNone() {
        assertThat(claims(tokens.mintFor("user1", ERP, Set.of()).orElseThrow()).has("scope")).isFalse();
        assertThat(tokens.mintFor("locked", ERP, Set.of("erp.orders.read"))).isEmpty();
        assertThat(tokens.mintFor("user1", " ", Set.of("erp.orders.read"))).isEmpty();
    }

    @Test
    void aTokenAskedToLiveAMinuteLivesAMinute_andOtherwiseAsLongAsAPersonToken() {
        JsonNode short1 = claims(tokens.mintFor("user1", ERP, Set.of(), Duration.ofSeconds(60)).orElseThrow());
        JsonNode usual = claims(tokens.mintFor("user1", ERP, Set.of()).orElseThrow());

        assertThat(short1.path("exp").asLong() - short1.path("iat").asLong()).isEqualTo(60);
        assertThat(usual.path("exp").asLong() - usual.path("iat").asLong()).isEqualTo(300);
    }

    private static JsonNode claims(String jwt) {
        try {
            return JSON.readTree(Base64.getUrlDecoder().decode(jwt.split("\\.")[1]));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
