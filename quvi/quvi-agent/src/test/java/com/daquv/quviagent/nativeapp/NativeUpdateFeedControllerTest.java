package com.daquv.quviagent.nativeapp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockHttpServletResponse;

import com.daquv.quviagent.account.Account;
import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.account.LoginSessions;
import com.daquv.quviagent.support.JsonMappers;

/**
 * invariant — an installed app's update files go only to a person whose login session is live, are served from the
 * latest release's own files, and reading them never moves the session's idle clock.
 *
 * Rule: SHL-C6, MOB-C5
 */
class NativeUpdateFeedControllerTest {

    private static final NativeAppSettings SOURCE = new NativeAppSettings("acme/app", null, null, null);
    private static final String RELEASES = "[{\"tag_name\":\"native-v1.0.0\",\"assets\":["
            + "{\"id\":5,\"name\":\"latest.yml\",\"size\":4},{\"id\":6,\"name\":\"App-Setup-1.0.0.exe\",\"size\":9}]}]";

    private final LoginSessions sessions = mock(LoginSessions.class);
    private final Accounts accounts = mock(Accounts.class);
    private final AssetOpener opener = mock(AssetOpener.class);

    private NativeUpdateFeedController controller(String releases) {
        NativeVersions versions = new NativeVersions(SOURCE, () -> {
            if (releases == null) {
                throw new IOException("HTTP 503");
            }
            return GithubReleaseSource.parse(JsonMappers.DEFAULT.readTree(releases), SOURCE.tagPrefix());
        }, Clock.systemUTC());
        return new NativeUpdateFeedController(sessions, accounts, versions, opener);
    }

    private void signedIn() {
        when(sessions.peek("cookie")).thenReturn(Optional.of("user1"));
        when(accounts.usable("user1")).thenReturn(Optional.of(mock(Account.class)));
    }

    private static AssetOpener.Opened upstream(int status, String body, Map<String, String> headers) {
        return new AssetOpener.Opened(status, headers, new ByteArrayInputStream(body.getBytes()));
    }

    @Test
    void withoutALiveLoginSessionNothingIsOpened() throws IOException {
        when(sessions.peek(null)).thenReturn(Optional.empty());
        MockHttpServletResponse response = new MockHttpServletResponse();

        controller(RELEASES).read("win", "latest.yml", null, null, response);

        assertThat(response.getStatus()).isEqualTo(401);
        verify(opener, never()).open(any(), any());
    }

    @Test
    void anAccountThatCannotSignInAnyMoreReadsNothing() throws IOException {
        when(sessions.peek("cookie")).thenReturn(Optional.of("user1"));
        when(accounts.usable("user1")).thenReturn(Optional.empty());
        MockHttpServletResponse response = new MockHttpServletResponse();

        controller(RELEASES).read("win", "latest.yml", "cookie", null, response);

        assertThat(response.getStatus()).isEqualTo(401);
    }

    @Test
    void aFileOfTheLatestReleaseIsRelayedWithItsRangeAnswerAndNotCached() throws IOException {
        signedIn();
        AssetOpener.Opened answer = upstream(206, "MZ\0\0",
                Map.of("content-range", "bytes 0-3/9", "content-length", "4"));
        when(opener.open(eq("6"), eq("bytes=0-3"))).thenReturn(answer);
        MockHttpServletResponse response = new MockHttpServletResponse();

        controller(RELEASES).read("win", "App-Setup-1.0.0.exe", "cookie", "bytes=0-3", response);

        assertThat(response.getStatus()).isEqualTo(206);
        assertThat(response.getHeader("Content-Range")).isEqualTo("bytes 0-3/9");
        assertThat(response.getHeader("Cache-Control")).isEqualTo("private, no-store");
        assertThat(response.getContentType()).isEqualTo("application/octet-stream");
        assertThat(response.getContentAsByteArray()).hasSize(4);
    }

    @Test
    void theIndexIsReadFromTheSourceOnceHoweverManyAppsAskForIt() throws IOException {
        signedIn();
        when(opener.immutable()).thenReturn(true);
        when(opener.open("5", null)).thenReturn(upstream(503, "", Map.of()), upstream(503, "", Map.of()), upstream(200, "a: 1", Map.of()));
        NativeUpdateFeedController controller = controller(RELEASES);
        MockHttpServletResponse failed = new MockHttpServletResponse();
        controller.read("win", "latest.yml", "cookie", null, failed);
        assertThat(failed.getStatus()).as("a failure is not kept").isEqualTo(502);

        for (int app = 0; app < 3; app++) {
            MockHttpServletResponse response = new MockHttpServletResponse();
            controller.read("win", "latest.yml", "cookie", null, response);
            assertThat(response.getStatus()).isEqualTo(200);
            assertThat(response.getContentAsString()).isEqualTo("a: 1");
            assertThat(response.getHeader("Cache-Control")).isEqualTo("private, no-store");
        }
        verify(opener, times(3)).open("5", null);
    }

    // What the Windows app asked for between two real releases: every changed block of a 128 MB installer in one request.
    private static final String CHANGED_BLOCKS = "bytes=56461-110004, 142773-159707, 105561496-105717323, 105728921-107183312, 107192437-107485143, 107505450-107540854, 107550697-107718838, 107741669-107886257, 107895430-108302851, 108331177-108354608, 108366133-108744824, 108753103-109160106, 109263830-112211220, 127326985-127346971, 127578404-127591812, 127619192-127703661";
    private static final long INSTALLER = 127_703_662L;

    private MockHttpServletResponse installer(Path dir, String range) throws IOException {
        signedIn();
        Path file = Files.createDirectories(dir.resolve("1.0.0")).resolve("App-Setup-1.0.0.exe");
        Files.writeString(file.resolveSibling("latest.yml"), "a: 1");
        try (RandomAccessFile sparse = new RandomAccessFile(file.toFile(), "rw")) {
            sparse.setLength(INSTALLER);
            for (long[] block : blocks(CHANGED_BLOCKS)) {
                sparse.seek(block[0]);
                sparse.writeLong(block[0] + 1);
                sparse.seek(block[1]);
                sparse.write(7);
            }
        }
        DirectoryReleaseSource source = new DirectoryReleaseSource(new NativeAppSettings("", null, null, null, dir.toString(), null));
        MockHttpServletResponse response = new MockHttpServletResponse();
        new NativeUpdateFeedController(sessions, accounts, new NativeVersions(SOURCE, source, Clock.systemUTC()), source)
                .read("win", "App-Setup-1.0.0.exe", "cookie", range, response);
        return response;
    }

    private static List<long[]> blocks(String range) {
        return Arrays.stream(range.substring("bytes=".length()).split(", ")).map(b -> b.split("-"))
                .map(b -> new long[] {Long.parseLong(b[0]), Long.parseLong(b[1])}).toList();
    }

    @Test
    void theBlocksTheWindowsAppAsksForInOneRequestComeAsPartsInTheirOrder(@TempDir Path dir) throws IOException {
        MockHttpServletResponse response = installer(dir, CHANGED_BLOCKS);

        assertThat(response.getStatus()).isEqualTo(206);
        // The app takes the boundary with this pattern and gives the whole update up without it.
        Matcher type = Pattern.compile("^multipart/.+?\\s*;\\s*boundary=(?:\"([^\"]+)\"|([^\\s\";]+))\\s*$").matcher(response.getHeader("Content-Type"));
        assertThat(type.matches()).isTrue();
        String boundary = type.group(2);
        ByteBuffer body = ByteBuffer.wrap(response.getContentAsByteArray());
        String before = "--";
        for (long[] block : blocks(CHANGED_BLOCKS)) {
            String head = before + boundary + "\r\nContent-Type: application/octet-stream\r\nContent-Range: bytes " + block[0] + "-" + block[1]
                    + "/" + INSTALLER + "\r\n\r\n";
            byte[] got = new byte[head.length()];
            body.get(got);
            assertThat(new String(got, StandardCharsets.US_ASCII)).isEqualTo(head);
            assertThat(body.getLong(body.position())).isEqualTo(block[0] + 1);
            body.position(body.position() + (int) (block[1] - block[0]));
            assertThat(body.get()).isEqualTo((byte) 7);
            before = "\r\n--";
        }
        byte[] end = new byte[body.remaining()];
        body.get(end);
        assertThat(new String(end, StandardCharsets.US_ASCII)).isEqualTo("\r\n--" + boundary + "--\r\n");
    }

    @Test
    void rangesThatOverlapGoBackOrLeaveTheFileOpenItWhole() {
        assertThat(NativeFiles.parts("bytes=0-1, 4-9", 10)).hasSize(2);
        for (String range : new String[] {"bytes=0-5, 4-9", "bytes=4-9, 0-1", "bytes=0-1, 4-10", "bytes=0-1, 4-", "bytes=0-1, -2",
                "bytes=0-1, 99999999999999999999-99999999999999999999", "bytes=" + "0-0,".repeat(200) + "1-1"}) {
            assertThat(NativeFiles.parts(range, 10)).as(range).isEmpty();
        }
    }

    @Test
    void anAnswerWhosePartFailsOnTheWayIsLeftWithoutItsEnd() throws IOException {
        signedIn();
        AssetOpener source = (handle, range) -> range.equals("bytes=0-1") ? upstream(206, "MZ", Map.of("content-range", "bytes 0-1/9"))
                : upstream(503, "no", Map.of());
        NativeVersions versions = new NativeVersions(SOURCE,
                () -> GithubReleaseSource.parse(JsonMappers.DEFAULT.readTree(RELEASES), SOURCE.tagPrefix()), Clock.systemUTC());
        MockHttpServletResponse response = new MockHttpServletResponse();

        new NativeUpdateFeedController(sessions, accounts, versions, source).read("win", "App-Setup-1.0.0.exe", "cookie", "bytes=0-1, 4-5", response);

        assertThat(response.getStatus()).isEqualTo(206);
        assertThat(response.getHeader("Content-Length")).isNull();
        assertThat(response.getContentAsString()).endsWith("\r\n\r\nMZ");
    }

    @Test
    void theIndexIsServedAsYamlAndAMalformedRangeIsNotPassedOn() throws IOException {
        signedIn();
        AssetOpener.Opened answer = upstream(200, "a: 1", Map.of());
        when(opener.open(eq("5"), eq(null))).thenReturn(answer);
        MockHttpServletResponse response = new MockHttpServletResponse();

        controller(RELEASES).read("win", "latest.yml", "cookie", "bytes=abc; drop table", response);

        assertThat(response.getContentType()).startsWith("text/yaml");
        assertThat(response.getContentAsString()).isEqualTo("a: 1");
    }

    @Test
    void aFileThatIsNotInTheLatestReleaseIs404() throws IOException {
        signedIn();
        MockHttpServletResponse response = new MockHttpServletResponse();

        controller(RELEASES).read("win", "other.exe", "cookie", null, response);

        assertThat(response.getStatus()).isEqualTo(404);
    }

    @Test
    void anUnreadableSourceIsARetryable502() throws IOException {
        signedIn();
        MockHttpServletResponse response = new MockHttpServletResponse();

        controller(null).read("win", "latest.yml", "cookie", null, response);

        assertThat(response.getStatus()).isEqualTo(502);
        assertThat(response.getContentAsString()).contains("\"retryable\":true");
    }

    @Test
    void theIdleClockOfTheSessionIsNeverMovedByTheFeed() throws IOException {
        signedIn();

        controller(RELEASES).read("win", "other.exe", "cookie", null, new MockHttpServletResponse());

        verify(sessions, never()).resolve(any());
    }

    private static final String PHONE = "[{\"tag_name\":\"mobile-v1.2.0\",\"assets\":[{\"id\":8,\"name\":\"quring-1.2.0.apk\",\"size\":3}]},"
            + "{\"tag_name\":\"mobile-v1.3.0\",\"draft\":true,\"assets\":[{\"id\":9,\"name\":\"quring-1.3.0.apk\",\"size\":3}]},"
            + "{\"tag_name\":\"mobile-v1.1.0\",\"assets\":[{\"id\":7,\"name\":\"quring-1.1.0.apk\",\"size\":3}]}]";

    @Test
    void thePhoneAppIsToldItsHighestReleasedVersionAndGivenThatFileOnly() throws IOException {
        signedIn();
        MockHttpServletResponse index = new MockHttpServletResponse();
        controller(PHONE).read("android", "latest.json", "cookie", null, index);
        assertThat(JsonMappers.DEFAULT.readTree(index.getContentAsString())).isEqualTo(JsonMappers.DEFAULT.readTree(
                "{\"version\":\"1.2.0\",\"android\":{\"file\":\"quring-1.2.0.apk\",\"size\":3}}"));

        when(opener.open(eq("8"), eq("bytes=1-"))).thenReturn(upstream(206, "PK", Map.of("content-range", "bytes 1-2/3")));
        MockHttpServletResponse file = new MockHttpServletResponse();
        controller(PHONE).read("android", "quring-1.2.0.apk", "cookie", "bytes=1-", file);
        assertThat(file.getStatus()).isEqualTo(206);

        MockHttpServletResponse older = new MockHttpServletResponse();
        controller(PHONE).read("android", "quring-1.1.0.apk", "cookie", null, older);
        assertThat(older.getStatus()).isEqualTo(404);
    }

    @Test
    void thePhoneAppsIndexTooIsOnlyForASignedInPersonAndIsMissingWhileNothingIsReleased() throws IOException {
        when(sessions.peek(null)).thenReturn(Optional.empty());
        MockHttpServletResponse out = new MockHttpServletResponse();
        controller(PHONE).read("android", "latest.json", null, null, out);
        assertThat(out.getStatus()).isEqualTo(401);

        signedIn();
        MockHttpServletResponse none = new MockHttpServletResponse();
        controller(RELEASES).read("android", "latest.json", "cookie", null, none);
        assertThat(none.getStatus()).isEqualTo(404);
    }
}
