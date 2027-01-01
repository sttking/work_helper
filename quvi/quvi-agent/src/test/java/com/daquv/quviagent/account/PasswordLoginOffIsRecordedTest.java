package com.daquv.quviagent.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.PlatformTransactionManager;

import com.daquv.quviagent.atrest.DeploymentSecrets;
import com.daquv.quviagent.atrest.SignedPayloads;
import com.daquv.quviagent.group.SignupCodeGroups;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.support.JsonMappers;

/**
 * invariant — 비밀번호 로그인을 끈 배포에서도 로그인 시도는 문마다 막힌 로그인 한 줄로 남고, 그 거절은 id 의 실패 횟수에 들지 않으며
 * 이미 멈춘 id 에도 같은 답을 한다.
 *
 * <p>Rule: AU-I8, AR-I29
 */
class PasswordLoginOffIsRecordedTest {

    private final List<AuditEntry> lines = new ArrayList<>();
    // 한 번 틀리면 멈추는 한도 — 거절이 셌다면 바로 드러난다.
    private final LoginAttemptGuard guard =
            new LoginAttemptGuard(1, Duration.ofMinutes(15), Duration.ofMinutes(5), Clock.systemUTC());
    private final SignedPayloads signed;
    private final LoginService login;

    @SuppressWarnings("unchecked")
    PasswordLoginOffIsRecordedTest() {
        DeploymentSecrets secrets = mock(DeploymentSecrets.class);
        when(secrets.derive(anyString(), anyString())).thenReturn(new byte[32]);
        signed = new SignedPayloads(secrets, Clock.systemUTC());
        ObjectProvider<PasswordChanges> changes = mock(ObjectProvider.class);
        when(changes.orderedStream()).thenReturn(Stream.empty());
        login = new LoginService(mock(QuringUserRepository.class), mock(QuringUserRoleRepository.class),
                mock(QuringSignupCodeRepository.class), mock(SignupCodeGroups.class),
                mock(QuviUniverseRepository.class), mock(Accounts.class), mock(PasswordHasher.class), guard,
                mock(SecondFactors.class), mock(LoginSessions.class), signed,
                new AccountAudit(lines::add), changes, mock(PlatformTransactionManager.class), false, false, 5);
    }

    private String ticket(String purpose) {
        return signed.sign(purpose, JsonMappers.DEFAULT.createObjectNode().put("uid", "user1"), 300);
    }

    private static void assertOff(ThrowingCallable attempt) {
        assertThatThrownBy(attempt).isInstanceOfSatisfying(AuthRejected.class, e -> {
            assertThat(e.code()).isEqualTo(AuthRejected.PASSWORD_LOGIN_OFF);
            assertThat(e.status()).isEqualTo(403);
        });
    }

    private void assertRefusedLines(String actor, String... doors) {
        assertThat(lines).extracting(AuditEntry::actor, AuditEntry::action, AuditEntry::tool, AuditEntry::code)
                .containsExactlyElementsOf(Stream.of(doors).map(door -> tuple(actor, AuditEntry.Action.LOGIN_REFUSED,
                        door, AuthRejected.PASSWORD_LOGIN_OFF)).toList());
    }

    @Test
    void aPasswordAttemptIsRecordedUnderTheClaimedId_uncounted_andBeforeThePause() {
        assertOff(() -> login.password(" user1 ", "any-password", null));
        assertThat(guard.isPaused("user1")).isFalse();

        guard.recordFailure("user1");
        assertThat(guard.isPaused("user1")).isTrue();
        assertOff(() -> login.password("user1", "any-password", null));

        assertRefusedLines("user1", "password", "password");
    }

    @Test
    void aStepWithATicketFromBeforeTheSwitchIsRecordedUnderItsPerson() {
        String secondFactor = ticket(LoginService.SECOND_FACTOR_TICKET);
        assertOff(() -> login.secondFactor(secondFactor, "123456", null));
        assertOff(() -> login.beginEnrollment(secondFactor));
        assertOff(() -> login.confirmEnrollment(secondFactor, "123456", null));
        assertOff(() -> login.changeRequiredPassword(ticket(LoginService.PASSWORD_CHANGE_TICKET), "new-password", null));

        assertRefusedLines("user1", "second-factor", "second-factor", "second-factor", "password");
    }

    @Test
    void aStepWithAForgedTicketIsRecordedWithoutAPerson() {
        assertOff(() -> login.secondFactor("qsf.forged.ticket", "123456", null));

        assertRefusedLines(null, "second-factor");
    }
}
