package com.daquv.quviagent.nativeapp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

/**
 * boundary — what a deployment writes to name where the desktop app's releases are: a directory of the server, or a GitHub
 * repository at api.github.com or at a GitHub Enterprise address; a directory wins, and nothing named is no source. A release
 * page is used only where no source is named, and a page that is not a plain https address stops the start.
 *
 * Rule: SHL-C5, SHL-A2
 */
class NativeAppSettingsTest {

    @Test
    void aDirectoryIsASourceByItselfAndWinsOverARepository() {
        NativeAppSettings settings = NativeAppSettings.read(new MockEnvironment()
                .withProperty("quvi.agent.native.directory", " /srv/releases ").withProperty("quvi.agent.native.release-repo", "acme/app"));

        assertThat(settings.fromDirectory()).isTrue();
        assertThat(settings.directory()).isEqualTo("/srv/releases");
        assertThat(settings.configured()).isTrue();
    }

    @Test
    void aRepositoryIsReadAtApiGithubComUnlessTheDeploymentNamesAnEnterpriseAddress() {
        assertThat(NativeAppSettings.read(new MockEnvironment().withProperty("quvi.agent.native.release-repo", "acme/app")).githubApi())
                .isEqualTo("https://api.github.com");
        assertThat(NativeAppSettings.read(new MockEnvironment().withProperty("quvi.agent.native.github-api", "https://git.example/api/v3/"))
                .githubApi()).isEqualTo("https://git.example/api/v3");
    }

    @Test
    void nothingNamedIsNoSourceAndTheTokenIsNotPrinted() {
        NativeAppSettings none = NativeAppSettings.read(new MockEnvironment());
        assertThat(none.configured()).isFalse();

        NativeAppSettings withToken = new NativeAppSettings("acme/app", null, "ghp_secret", null);
        assertThat(withToken.toString()).doesNotContain("ghp_secret");
    }

    @Test
    void aReleasePageIsUsedOnlyWhereNoSourceIsNamed() {
        String page = "https://github.com/acme/app/releases";

        NativeAppSettings pageOnly = NativeAppSettings.read(new MockEnvironment().withProperty("quvi.agent.native.release-page", " " + page + " "));
        assertThat(pageOnly.configured()).isFalse();
        assertThat(pageOnly.pageInstead()).isEqualTo(page);

        assertThat(NativeAppSettings.read(new MockEnvironment().withProperty("quvi.agent.native.release-page", page)
                .withProperty("quvi.agent.native.release-repo", "acme/app")).pageInstead()).isNull();
        assertThat(NativeAppSettings.read(new MockEnvironment().withProperty("quvi.agent.native.release-page", page)
                .withProperty("quvi.agent.native.directory", "/srv/releases")).pageInstead()).isNull();
        assertThat(NativeAppSettings.read(new MockEnvironment()).pageInstead()).isNull();
    }

    @Test
    void aReleasePageThatIsNotAPlainHttpsAddressStopsTheStart() {
        for (String bad : new String[] {"http://github.com/acme/app/releases", "github.com/acme/app/releases", "javascript:alert(1)",
                "https://user:pw@github.com/acme/app/releases", "https://github.com/acme/app/releases#latest", "https://", "https://a b/"}) {
            assertThatThrownBy(() -> NativeAppSettings.read(new MockEnvironment().withProperty("quvi.agent.native.release-page", bad)))
                    .as(bad).isInstanceOf(IllegalStateException.class).hasMessageContaining("quvi.agent.native.release-page");
        }
        assertThat(NativeAppSettings.read(new MockEnvironment().withProperty("quvi.agent.native.release-page",
                "https://github.com/acme/app/releases?q=native-v&expanded=true")).pageInstead()).endsWith("expanded=true");
    }
}
