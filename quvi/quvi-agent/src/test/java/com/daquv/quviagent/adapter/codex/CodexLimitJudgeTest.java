package com.daquv.quviagent.adapter.codex;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.Optional;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import com.daquv.quviagent.adapter.event.LimitKind;
import com.daquv.quviagent.support.JsonMappers;

/**
 * invariant — an outage is judged from the error code the app-server gives a failed workflow, and only from it: the words of the
 * message are never read, and a code that is not an outage is not one.
 * Rule: AGH-I16, AGH-C11
 */
class CodexLimitJudgeTest {

    private static final Instant RESET = Instant.parse("2026-12-15T05:00:00Z");

    static Stream<Arguments> outages() {
        return Stream.of(
                Arguments.of("\"usageLimitExceeded\"", LimitKind.QUOTA, false, RESET),
                Arguments.of("\"apiKeySpendLimitExceeded\"", LimitKind.QUOTA, false, RESET),
                Arguments.of("\"projectSpendLimitExceeded\"", LimitKind.QUOTA, false, RESET),
                Arguments.of("\"organizationSpendLimitExceeded\"", LimitKind.QUOTA, false, RESET),
                Arguments.of("\"sessionBudgetExceeded\"", LimitKind.QUOTA, false, RESET),
                Arguments.of("\"rateLimitExceeded\"", LimitKind.RATE, true, RESET),
                Arguments.of("\"serverOverloaded\"", LimitKind.UNAVAILABLE, true, null),
                Arguments.of("\"internalServerError\"", LimitKind.UNAVAILABLE, true, null),
                Arguments.of("\"flexUnavailable\"", LimitKind.UNAVAILABLE, true, null),
                Arguments.of("\"policyCapacityUnavailable\"", LimitKind.UNAVAILABLE, true, null),
                Arguments.of("\"unauthorized\"", LimitKind.AUTH, false, null),
                Arguments.of("{\"httpConnectionFailed\":{\"httpStatusCode\":401}}", LimitKind.AUTH, false, null),
                Arguments.of("{\"responseStreamConnectionFailed\":{\"httpStatusCode\":403}}", LimitKind.AUTH, false, null),
                Arguments.of("{\"httpConnectionFailed\":{\"httpStatusCode\":429}}", LimitKind.RATE, true, RESET),
                Arguments.of("{\"httpConnectionFailed\":{\"httpStatusCode\":503}}", LimitKind.UNAVAILABLE, true, null),
                Arguments.of("{\"responseStreamDisconnected\":{\"httpStatusCode\":null}}", LimitKind.UNAVAILABLE, true, null),
                Arguments.of("{\"responseTooManyFailedAttempts\":{}}", LimitKind.UNAVAILABLE, true, null));
    }

    @ParameterizedTest
    @MethodSource("outages")
    void anOutageCodeIsALimitOfItsKind(String code, LimitKind kind, boolean retryable, Instant resetAt) throws Exception {
        Optional<CodexLimitJudge.Judgement> j = CodexLimitJudge.judge(JsonMappers.DEFAULT.readTree(code), RESET);
        assertThat(j).hasValueSatisfying(v -> {
            assertThat(v.kind()).isEqualTo(kind);
            assertThat(v.retryable()).isEqualTo(retryable);
            assertThat(v.resetAt()).isEqualTo(resetAt);
        });
    }

    @ParameterizedTest
    @MethodSource("notOutages")
    void aCodeThatIsNotAnOutageIsNotALimit(String code) throws Exception {
        assertThat(CodexLimitJudge.judge(JsonMappers.DEFAULT.readTree(code), RESET)).isEmpty();
    }

    static Stream<String> notOutages() {
        return Stream.of("\"contextWindowExceeded\"", "\"badRequest\"", "\"modelNotFound\"", "\"cyberPolicy\"",
                "\"sandboxError\"", "\"other\"", "\"somethingNew\"", "\"inferenceHookDenied\"",
                "{\"httpConnectionFailed\":{\"httpStatusCode\":400}}",
                "{\"activeTurnNotSteerable\":{\"turnKind\":\"review\"}}", "{\"two\":1,\"keys\":2}", "null", "42");
    }

    @Test
    void noCodeIsNoLimitWhateverTheMessageSays() {
        assertThat(CodexLimitJudge.judge(null, RESET)).isEmpty();
    }
}
