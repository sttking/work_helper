package com.daquv.quviagent.nativeapp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.time.Clock;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;

import com.daquv.quviagent.identity.PersonKey;
import com.daquv.quviagent.support.JsonMappers;

/**
 * invariant — the installers are downloaded from this server by a signed-in person only, and are the very files the list
 * names for the highest release.
 *
 * Rule: SHL-C5
 */
class NativeDownloadControllerTest {

    private static final NativeAppSettings SOURCE = new NativeAppSettings("acme/app", null, null, null);
    private static final String RELEASES = "[{\"tag_name\":\"native-v1.0.0\",\"assets\":[{\"id\":1,\"name\":\"Old.exe\",\"size\":3}]},"
            + "{\"tag_name\":\"native-v1.1.0\",\"assets\":[{\"id\":2,\"name\":\"App Setup 1.1.0.exe\",\"size\":9},"
            + "{\"id\":3,\"name\":\"App-1.1.0.zip\",\"size\":9}]}]";

    private final AssetOpener opener = mock(AssetOpener.class);

    private NativeDownloadController controller() {
        NativeVersions versions = new NativeVersions(SOURCE,
                () -> GithubReleaseSource.parse(JsonMappers.DEFAULT.readTree(RELEASES), SOURCE.tagPrefix()), Clock.systemUTC());
        return new NativeDownloadController(auth -> Optional.ofNullable(auth).map(PersonKey::new), versions, opener);
    }

    @Test
    void nothingIsOpenedWithoutAVerifiedIdentity() throws IOException {
        MockHttpServletResponse response = new MockHttpServletResponse();

        controller().read("windows", null, null, response);

        assertThat(response.getStatus()).isEqualTo(401);
        verify(opener, never()).open(any(), any());
    }

    @Test
    void theInstallerOfTheHighestReleaseIsSentAsAnAttachmentWithItsNameIntact() throws IOException {
        when(opener.open(eq("2"), eq(null))).thenReturn(new AssetOpener.Opened(200, Map.of("content-length", "9"),
                new ByteArrayInputStream("MZinstall".getBytes())));
        MockHttpServletResponse response = new MockHttpServletResponse();

        controller().read("windows", "user1", null, response);

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getContentAsString()).isEqualTo("MZinstall");
        assertThat(response.getHeader("Content-Disposition")).isEqualTo("attachment; filename*=UTF-8''App%20Setup%201.1.0.exe");
        assertThat(response.getHeader("Cache-Control")).isEqualTo("private, no-store");
    }

    @Test
    void aPlatformThatHasNoInstallerInTheHighestReleaseOrIsUnknownIs404() throws IOException {
        for (String platform : new String[] {"mac", "android", "linux", "../windows"}) {
            MockHttpServletResponse response = new MockHttpServletResponse();

            controller().read(platform, "user1", null, response);

            assertThat(response.getStatus()).as(platform).isEqualTo(404);
        }
    }
}
