package com.daquv.quviagent.nativeapp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.contract.NativeApi.AppVersions;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * boundary — what the desktop app screen is told from a release source: the answer has the shape the app's shell fixes
 * (absent members are written as null), the highest released version of the app's own tag is offered with its installer
 * per platform, no release or no source is an answer and not a failure, and a source that cannot be read keeps the last
 * answer but never invents one.
 *
 * Rule: SHL-C5, SHL-C6
 */
class NativeVersionsTest {

    private static final NativeAppSettings SOURCE = new NativeAppSettings("acme/app", null, null, Duration.ofMinutes(10));

    private final AtomicInteger reads = new AtomicInteger();
    private volatile String releases = "[]";
    private volatile boolean down;
    private volatile Instant now = Instant.parse("2026-01-01T00:00:00Z");
    private final Clock clock = new Clock() {
        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    };

    private NativeVersions versions(NativeAppSettings settings) {
        return new NativeVersions(settings, () -> {
            reads.incrementAndGet();
            if (down) {
                throw new IOException("HTTP 503");
            }
            return GithubReleaseSource.parse(JsonMappers.DEFAULT.readTree(releases), settings.tagPrefix());
        }, clock);
    }

    private static String release(String tag, String flags, String... assets) {
        StringBuilder a = new StringBuilder();
        for (int i = 0; i < assets.length; i += 2) {
            a.append(i == 0 ? "" : ",").append("{\"name\":\"").append(assets[i]).append("\",\"size\":").append(assets[i + 1]).append('}');
        }
        return "{\"tag_name\":\"" + tag + "\"" + flags + ",\"assets\":[" + a + "]}";
    }

    private static JsonNode wire(AppVersions v) {
        return JsonMappers.DEFAULT.valueToTree(v);
    }

    @Test
    void theHighestVersionIsOfferedWithTheInstallerOfEachPlatformInTheShapeTheShellFixes() throws IOException {
        releases = "[" + release("native-v1.9.0", "", "Q-Play-Setup-1.9.0.exe", "10")
                + "," + release("native-v1.10.0", "", "Q-Play-Setup-1.10.0.exe", "2048", "Q-Play-1.10.0-mac-universal.dmg", "4096",
                        "Q-Play-1.10.0-mac-universal.zip", "9999", "latest.yml", "300", "Q-Play-Setup-1.10.0.exe.blockmap", "7") + "]";

        JsonNode body = wire(versions(SOURCE).latest());

        assertThat(body.path("desktop").path("version").asText()).isEqualTo("1.10.0");
        assertThat(body.path("desktop").path("windows").toString()).isEqualTo("{\"file\":\"Q-Play-Setup-1.10.0.exe\",\"size\":2048}");
        assertThat(body.path("desktop").path("mac").toString()).isEqualTo("{\"file\":\"Q-Play-1.10.0-mac-universal.dmg\",\"size\":4096}");
    }

    @Test
    void aPlatformWithoutAnInstallerIsWrittenAsNull() throws IOException {
        releases = "[" + release("native-v2.0.0", "", "Q-Play-Setup-2.0.0.exe", "5") + "]";

        JsonNode body = wire(versions(SOURCE).latest());

        assertThat(body.path("desktop").has("mac")).isTrue();
        assertThat(body.path("desktop").path("mac").isNull()).isTrue();
        assertThat(body.path("desktop").path("windows").path("size").asInt()).isEqualTo(5);
    }

    @Test
    void draftsPreReleasesAndOtherTagsAreNotOffered() throws IOException {
        releases = "[" + release("native-v3.0.0", ",\"draft\":true", "a.exe", "1")
                + "," + release("native-v2.5.0", ",\"prerelease\":true", "b.exe", "1")
                + "," + release("v9.0.0", "", "c.exe", "1")
                + "," + release("native-vnext", "", "d.exe", "1")
                + "," + release("native-v1.0.0", "", "Q-Play-Setup-1.0.0.exe", "1") + "]";

        assertThat(versions(SOURCE).latest().desktop().version()).isEqualTo("1.0.0");
    }

    // Rule: MOB-C5
    @Test
    void thePhoneAppsVersionsAreItsOwnAndNeverTheDesktopApps() throws IOException {
        releases = "[" + release("mobile-v9.0.0", "", "quring-9.0.0.apk", "7") + "," + release("mobile-v10.0.0", "", "notes.txt", "1")
                + "," + release("mobile-v11.0.0", ",\"draft\":true", "quring-11.0.0.apk", "1")
                + "," + release("native-v1.0.0", "", "App-Setup-1.0.0.exe", "5") + "]";
        NativeVersions v = versions(SOURCE);

        JsonNode body = wire(v.latest());

        assertThat(body.path("desktop").path("version").asText()).isEqualTo("1.0.0");
        assertThat(body.path("phone").toString()).isEqualTo("{\"version\":\"9.0.0\",\"android\":{\"file\":\"quring-9.0.0.apk\",\"size\":7}}");
        assertThat(v.installer("android")).hasValueSatisfying(f -> assertThat(f.name()).isEqualTo("quring-9.0.0.apk"));

        releases = "[" + release("mobile-v1.0.0", "", "quring-1.0.0.apk", "7") + "]";
        assertThat(versions(SOURCE).latest().desktop()).isNull();
    }

    @Test
    void noReleaseIsAnAnswerWithDesktopNull() throws IOException {
        releases = "[" + release("v9.0.0", "", "c.exe", "1") + "]";

        JsonNode body = wire(versions(SOURCE).latest());

        assertThat(body.has("desktop")).isTrue();
        assertThat(body.path("desktop").isNull()).isTrue();
    }

    @Test
    void aDeploymentWithoutASourceAnswersNothingReleasedAndReadsNothing() throws IOException {
        for (String repo : new String[] {"", "not-a-repo", "a/b/c"}) {
            NativeVersions v = versions(new NativeAppSettings(repo, null, null, null));

            assertThat(v.latest().desktop()).as(repo).isNull();
        }
        assertThat(reads).hasValue(0);
    }

    @Test
    void theTagPrefixIsTheDeploymentsToChoose() throws IOException {
        releases = "[" + release("app-4.2", "", "x.dmg", "8") + "," + release("native-v9.0.0", "", "y.dmg", "8") + "]";

        AppVersions v = versions(new NativeAppSettings("acme/app", "app-", null, null)).latest();

        assertThat(v.desktop().version()).isEqualTo("4.2");
    }

    @Test
    void theSourceIsReadOncePerCacheWindow() throws IOException {
        releases = "[" + release("native-v1.0.0", "", "a.exe", "1") + "]";
        NativeVersions v = versions(SOURCE);

        v.latest();
        now = now.plus(Duration.ofMinutes(9));
        v.latest();
        assertThat(reads).hasValue(1);

        now = now.plus(Duration.ofMinutes(2));
        v.latest();
        assertThat(reads).hasValue(2);
    }

    @Test
    void aSourceThatCannotBeReadKeepsTheLastAnswerAndNeverInventsOne() throws IOException {
        NativeVersions fresh = versions(SOURCE);
        down = true;
        assertThatThrownBy(fresh::latest).isInstanceOf(IOException.class);

        down = false;
        releases = "[" + release("native-v1.0.0", "", "a.exe", "1") + "]";
        NativeVersions v = versions(SOURCE);
        assertThat(v.latest().desktop().version()).isEqualTo("1.0.0");

        down = true;
        now = now.plus(Duration.ofHours(1));
        assertThat(v.latest().desktop().version()).isEqualTo("1.0.0");
    }

    @Test
    void aMalformedAnswerIsAFailureNotNothingReleased() {
        releases = "{\"message\":\"Not Found\"}";

        // GitHub answers an unknown repository with an object, not a list: it must not read as "no release".
        assertThatThrownBy(() -> versions(SOURCE).latest()).isInstanceOf(IOException.class);
    }

    private static String withFiles(String tag, String... assetNames) {
        StringBuilder assets = new StringBuilder();
        for (int i = 0; i < assetNames.length; i++) {
            assets.append(i == 0 ? "" : ",").append("{\"id\":").append(100 + i).append(",\"name\":\"").append(assetNames[i])
                    .append("\",\"size\":10}");
        }
        return "{\"tag_name\":\"" + tag + "\",\"assets\":[" + assets + "]}";
    }

    @Test
    void anUpdateFileComesOnlyFromTheHighestReleaseThatCarriesThatLinesIndex() throws IOException {
        releases = "[" + withFiles("native-v1.2.0", "App-Setup-1.2.0.exe", "latest.yml")
                + "," + withFiles("native-v1.3.0", "App-1.3.0.dmg")
                + "," + withFiles("native-v1.1.0", "App-Setup-1.1.0.exe", "latest.yml") + "]";
        NativeVersions v = versions(SOURCE);

        assertThat(v.feedAsset("win", "latest.yml")).hasValueSatisfying(a -> assertThat(a.handle()).isEqualTo("101"));
        assertThat(v.feedAsset("win", "App-Setup-1.2.0.exe")).isPresent();
        // a file of an older release is not served under a newer index
        assertThat(v.feedAsset("win", "App-Setup-1.1.0.exe")).isEmpty();
        // the macOS line has no index in any release
        assertThat(v.feedAsset("mac", "App-1.3.0.dmg")).isEmpty();
        assertThat(v.feedAsset("linux", "latest.yml")).isEmpty();
    }

    @Test
    void aSpaceInAnAskedNameIsFoundWhereGithubWroteItAsADot() throws IOException {
        releases = "[" + withFiles("native-v1.0.0", "latest-mac.yml", "My.App-1.0.0-mac.zip") + "]";

        assertThat(versions(SOURCE).feedAsset("mac", "My App-1.0.0-mac.zip")).isPresent();
    }

    @Test
    void draftsPreReleasesAndOtherTagsNeverFeedAnUpdate() throws IOException {
        releases = "[{\"tag_name\":\"native-v9.0.0\",\"draft\":true,\"assets\":[{\"id\":1,\"name\":\"latest.yml\",\"size\":1}]},"
                + "{\"tag_name\":\"native-v8.0.0\",\"prerelease\":true,\"assets\":[{\"id\":2,\"name\":\"latest.yml\",\"size\":1}]},"
                + "{\"tag_name\":\"v7.0.0\",\"assets\":[{\"id\":3,\"name\":\"latest.yml\",\"size\":1}]}]";

        assertThat(versions(SOURCE).feedAsset("win", "latest.yml")).isEmpty();
    }

    @Test
    void withoutASourceThereIsNoFeed() throws IOException {
        assertThat(versions(new NativeAppSettings("", null, null, null)).feedAsset("win", "latest.yml")).isEmpty();
        assertThat(reads.get()).isZero();
    }
}
