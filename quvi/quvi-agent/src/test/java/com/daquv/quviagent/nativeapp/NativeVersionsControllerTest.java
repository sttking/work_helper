package com.daquv.quviagent.nativeapp;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.time.Clock;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import com.daquv.quviagent.contract.ErrorEnvelope;
import com.daquv.quviagent.contract.NativeApi.AppVersions;
import com.daquv.quviagent.identity.PersonKey;
import com.daquv.quviagent.support.JsonMappers;

/**
 * invariant — only a signed-in person reads the installers list; a source that cannot be read is a retryable 502 in the
 * error envelope, not an empty list. A deployment that names only a release page answers that page and reads no source.
 *
 * Rule: SHL-C5, SHL-A2
 */
class NativeVersionsControllerTest {

    private static final NativeAppSettings SOURCE = new NativeAppSettings("acme/app", null, null, null);

    private NativeVersionsController controller(String releases) {
        NativeVersions versions = new NativeVersions(SOURCE, () -> {
            if (releases == null) {
                throw new IOException("HTTP 503");
            }
            return GithubReleaseSource.parse(JsonMappers.DEFAULT.readTree(releases), SOURCE.tagPrefix());
        }, Clock.systemUTC());
        return new NativeVersionsController(
                auth -> Optional.ofNullable(auth).filter(a -> a.startsWith("Bearer ")).map(a -> new PersonKey(a.substring(7))), versions);
    }

    @Test
    void nothingIsReadWithoutAVerifiedIdentity() {
        ResponseEntity<?> r = controller("[]").read(null);

        assertThat(r.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(((ErrorEnvelope) r.getBody()).code()).isEqualTo("auth.required");
    }

    @Test
    void aSignedInPersonReadsTheListAndItIsNotCached() {
        ResponseEntity<?> r = controller("[{\"tag_name\":\"native-v1.2.3\",\"assets\":[]}]").read("Bearer user1");

        assertThat(r.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(((AppVersions) r.getBody()).desktop().version()).isEqualTo("1.2.3");
        assertThat(r.getHeaders().getCacheControl()).isEqualTo("no-store");
    }

    @Test
    void anUnreadableSourceIsARetryable502() {
        ResponseEntity<?> r = controller(null).read("Bearer user1");

        assertThat(r.getStatusCode()).isEqualTo(HttpStatus.BAD_GATEWAY);
        assertThat(((ErrorEnvelope) r.getBody()).retryable()).isTrue();
    }

    @Test
    void aDeploymentWithOnlyAReleasePageAnswersThePageAndReadsNoSource() throws Exception {
        NativeAppSettings pageOnly = new NativeAppSettings("", null, null, null, null, null, "https://github.com/acme/app/releases");
        NativeVersions versions = new NativeVersions(pageOnly, () -> {
            throw new AssertionError("no source is read");
        }, Clock.systemUTC());
        NativeVersionsController c = new NativeVersionsController(
                auth -> Optional.ofNullable(auth).filter(a -> a.startsWith("Bearer ")).map(a -> new PersonKey(a.substring(7))), versions);

        ResponseEntity<?> r = c.read("Bearer user1");

        assertThat(r.getStatusCode()).isEqualTo(HttpStatus.OK);
        var body = JsonMappers.DEFAULT.readTree(JsonMappers.DEFAULT.writeValueAsString(r.getBody()));
        assertThat(body.path("desktop").isNull()).isTrue();
        assertThat(body.path("releasePage").asText()).isEqualTo("https://github.com/acme/app/releases");
        assertThat(c.read(null).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void aNamedSourceKeepsItsAnswerAndSaysNoPage() {
        ResponseEntity<?> r = controller("[{\"tag_name\":\"native-v1.2.3\",\"assets\":[]}]").read("Bearer user1");

        assertThat(((AppVersions) r.getBody()).releasePage()).isNull();
    }
}
