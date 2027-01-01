package com.daquv.quviagent.llm.common;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/**
 * Purpose: invariant — what a conversation shows of a provider's 400 is the one line the provider gave as its reason,
 * never the body, the request or a key.
 *
 * Rule: LLM-I29
 */
class ProviderReasonTest {

    private static LlmHttpException refused(int status, String body) {
        return new LlmHttpException("HTTP request failed: " + status, "gemini", status, body);
    }

    @Test
    void theErrorMessageOfAJsonBodyIsTheReason() {
        String reason = ProviderReason.of(new RuntimeException("wrapped", refused(400,
                "{\"error\":{\"code\":400,\"message\":\"maxOutputTokens must be at most 1048576\","
                        + "\"status\":\"INVALID_ARGUMENT\"}}")));

        assertThat(reason).isEqualTo("maxOutputTokens must be at most 1048576");
    }

    @Test
    void aStreamedErrorWrappedInAnArrayIsReadToo() {
        assertThat(ProviderReason.of(refused(400, "[{\"error\":{\"message\":\"bad field\"}}]"))).isEqualTo("bad field");
    }

    @Test
    void onlyTheFirstLineIsKeptAndAKeyOrPathInItIsHidden() {
        String reason = ProviderReason.of(refused(400, "{\"error\":{\"message\":\"bad call to "
                + "https://x.example/v1?key=sk-live-123 at /srv/app/cfg.json\\nsecond line with the request\"}}"));

        assertThat(reason).doesNotContain("sk-live-123").doesNotContain("/srv/app").doesNotContain("second line");
    }

    @Test
    void aLongReasonIsCut() {
        String reason = ProviderReason.of(refused(400, "{\"error\":{\"message\":\"" + "x".repeat(500) + "\"}}"));

        assertThat(reason).hasSize(ProviderReason.MAX_CHARS).endsWith("…");
    }

    @Test
    void aBodyThatIsNotAnErrorObjectGivesNoReason() {
        assertThat(ProviderReason.of(refused(400, "<html>Bad Request</html>"))).isNull();
        assertThat(ProviderReason.of(refused(400, "{\"detail\":\"echoed request\"}"))).isNull();
        assertThat(ProviderReason.of(refused(400, null))).isNull();
    }

    @Test
    void anAuthenticationOrRateLimitRefusalGivesNoReasonBecauseItMayEchoTheKey() {
        String body = "{\"error\":{\"message\":\"Incorrect API key provided: sk-live-123\"}}";

        assertThat(ProviderReason.of(refused(401, body))).isNull();
        assertThat(ProviderReason.of(refused(403, body))).isNull();
        assertThat(ProviderReason.of(refused(429, body))).isNull();
    }

    @Test
    void aServerFailureOrANonHttpFailureGivesNoReason() {
        assertThat(ProviderReason.of(refused(503, "{\"error\":{\"message\":\"overloaded\"}}"))).isNull();
        assertThat(ProviderReason.of(new IllegalStateException("boom"))).isNull();
    }
}
