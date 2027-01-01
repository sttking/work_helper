package com.daquv.quvi.service.auth.secondfactor;

import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthSigningKey;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * invariant — 증표는 그 사람·그 단계에만 맞고 짧게 산다. 위조하거나 단계를 바꾸면 거절된다.
 * Rule: AR-I23
 */
class SecondFactorTicketTest {

    private static final String KEY = Base64.getEncoder().encodeToString(new byte[32]);
    private static final Instant NOW = Instant.parse("2026-11-02T00:00:00Z");

    private static SecondFactorTicket at(Instant now) {
        return new SecondFactorTicket(new McpOAuthSigningKey(KEY, null), 300, Clock.fixed(now, ZoneOffset.UTC));
    }

    @Test
    void roundTripsTheUserIdEvenWhenItContainsTheSeparator() {
        String t = at(NOW).issue("a|b@x.com", SecondFactorTicket.Purpose.VERIFY);

        assertThat(at(NOW).requireUser(t, SecondFactorTicket.Purpose.VERIFY)).isEqualTo("a|b@x.com");
    }

    @Test
    void aTicketForOneStepDoesNotOpenTheOther() {
        String t = at(NOW).issue("u", SecondFactorTicket.Purpose.ENROLL);

        assertThatThrownBy(() -> at(NOW).requireUser(t, SecondFactorTicket.Purpose.VERIFY))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getMessage()).isEqualTo(ExceptionMessage.SECOND_FACTOR_TICKET_INVALID.getMessage()));
    }

    @Test
    void expiresAfterTheTtl() {
        String t = at(NOW).issue("u", SecondFactorTicket.Purpose.VERIFY);

        assertThat(at(NOW.plus(Duration.ofSeconds(300))).requireUser(t, SecondFactorTicket.Purpose.VERIFY)).isEqualTo("u");
        assertThatThrownBy(() -> at(NOW.plusSeconds(301)).requireUser(t, SecondFactorTicket.Purpose.VERIFY))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void refusesATamperedOrForeignTicket() {
        SecondFactorTicket ticket = at(NOW);
        String t = ticket.issue("victim", SecondFactorTicket.Purpose.VERIFY);
        String forgedBody = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(("VERIFY|" + (NOW.getEpochSecond() + 300) + "|admin").getBytes());
        String forged = "sf1." + forgedBody + t.substring(t.lastIndexOf('.'));

        assertThatThrownBy(() -> ticket.requireUser(forged, SecondFactorTicket.Purpose.VERIFY))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> ticket.requireUser("garbage", SecondFactorTicket.Purpose.VERIFY))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> ticket.requireUser(null, SecondFactorTicket.Purpose.VERIFY))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void aTicketSignedWithAnotherDeploymentKeyIsRefused() {
        String otherKey = Base64.getEncoder().encodeToString(new byte[]{1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16,
                17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32});
        String t = new SecondFactorTicket(new McpOAuthSigningKey(otherKey, null), 300, Clock.fixed(NOW, ZoneOffset.UTC))
                .issue("u", SecondFactorTicket.Purpose.VERIFY);

        assertThatThrownBy(() -> at(NOW).requireUser(t, SecondFactorTicket.Purpose.VERIFY))
                .isInstanceOf(BusinessException.class);
    }
}
