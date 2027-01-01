package com.daquv.quviagent.nativeapp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.daquv.quviagent.llm.egress.EgressHttpClient;
import com.sun.net.httpserver.HttpServer;

/**
 * boundary — what quring says to GitHub's releases API: the configured repository's list, a token only when one is set,
 * and a refusal is an error rather than an empty list.
 *
 * Rule: SHL-C5, SHL-C6
 */
class GithubReleaseSourceTest {

    private final List<String> requests = new CopyOnWriteArrayList<>();
    private volatile int status = 200;
    private HttpServer server;
    private String base;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", x -> {
            requests.add(x.getRequestMethod() + " " + x.getRequestURI() + " auth=" + x.getRequestHeaders().getFirst("Authorization"));
            byte[] out = (status == 200 ? "[{\"tag_name\":\"native-v1.0.0\"}]" : "{\"message\":\"Not Found\"}").getBytes(StandardCharsets.UTF_8);
            x.sendResponseHeaders(status, out.length);
            x.getResponseBody().write(out);
            x.close();
        });
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private GithubReleaseSource source(String token) {
        return new GithubReleaseSource(new EgressHttpClient(2_000), new NativeAppSettings("acme/app", null, token, Duration.ofMinutes(1)), base);
    }

    @Test
    void theConfiguredRepositorysReleasesAreReadAnonymouslyUnlessATokenIsSet() throws IOException {
        assertThat(source("").releases()).extracting(Release::version).containsExactly("1.0.0");
        assertThat(requests.get(0)).isEqualTo("GET /repos/acme/app/releases?per_page=100 auth=null");

        source("ghp_read").releases();
        assertThat(requests.get(1)).endsWith("auth=Bearer ghp_read");
    }

    @Test
    void aRefusalIsAnErrorNotAnEmptyList() {
        status = 404;

        assertThatThrownBy(() -> source("").releases()).isInstanceOf(IOException.class);
    }

    @Test
    void anAssetIsOpenedThroughTheApiAndTheTokenDoesNotFollowTheRedirectToStorage() throws Exception {
        server.createContext("/storage/file", x -> {
            requests.add(x.getRequestMethod() + " " + x.getRequestURI() + " auth=" + x.getRequestHeaders().getFirst("Authorization")
                    + " range=" + x.getRequestHeaders().getFirst("Range"));
            byte[] out = "bytes".getBytes(StandardCharsets.UTF_8);
            x.sendResponseHeaders(206, out.length);
            x.getResponseBody().write(out);
            x.close();
        });
        server.createContext("/repos/acme/app/releases/assets/7", x -> {
            requests.add(x.getRequestMethod() + " " + x.getRequestURI() + " auth=" + x.getRequestHeaders().getFirst("Authorization")
                    + " accept=" + x.getRequestHeaders().getFirst("Accept"));
            x.getResponseHeaders().add("Location", base + "/storage/file?sig=1");
            x.sendResponseHeaders(302, -1);
            x.close();
        });

        var answer = source("ghp_read").open("7", "bytes=0-4");

        assertThat(answer.status()).isEqualTo(206);
        assertThat(new String(answer.body().readAllBytes(), StandardCharsets.UTF_8)).isEqualTo("bytes");
        assertThat(requests.get(0)).isEqualTo("GET /repos/acme/app/releases/assets/7 auth=Bearer ghp_read accept=application/octet-stream");
        assertThat(requests.get(1)).isEqualTo("GET /storage/file?sig=1 auth=null range=bytes=0-4");
    }

    @Test
    void severalPartsOfAnAssetAskTheApiForItsAddressOnceUntilThatAddressEnds() throws Exception {
        server.createContext("/storage/file", x -> {
            requests.add("storage " + x.getRequestURI().getQuery() + " " + x.getRequestHeaders().getFirst("Range") + " auth="
                    + x.getRequestHeaders().getFirst("Authorization"));
            boolean ended = "sig=1".equals(x.getRequestURI().getQuery()) && requests.size() > 3;
            x.sendResponseHeaders(ended ? 403 : 206, -1);
            x.close();
        });
        server.createContext("/repos/acme/app/releases/assets/7", x -> {
            requests.add("api");
            x.getResponseHeaders().add("Location", base + "/storage/file?sig=" + requests.stream().filter("api"::equals).count());
            x.sendResponseHeaders(302, -1);
            x.close();
        });
        AssetOpener.PartOpener parts = source("ghp_read").parts("7");

        for (String range : new String[] {"bytes=0-1", "bytes=4-5", "bytes=8-9"}) {
            try (var part = parts.open(range)) {
                assertThat(part.status()).isEqualTo(206);
            }
        }

        assertThat(requests).containsExactly("api", "storage sig=1 bytes=0-1 auth=null", "storage sig=1 bytes=4-5 auth=null",
                "storage sig=1 bytes=8-9 auth=null", "api", "storage sig=2 bytes=8-9 auth=null");
    }

    @Test
    void aRedirectWithoutAnAddressIsAnError() {
        server.createContext("/repos/acme/app/releases/assets/8", x -> {
            x.sendResponseHeaders(302, -1);
            x.close();
        });

        assertThatThrownBy(() -> source("").open("8", null)).isInstanceOf(IOException.class);
    }

    @Test
    void aGithubEnterpriseAddressIsReadInPlaceOfApiGithubCom() throws IOException {
        NativeAppSettings settings = new NativeAppSettings("acme/app", null, null, null, null, base + "/api/v3/");
        server.createContext("/api/v3/repos/acme/app/releases", x -> {
            requests.add(x.getRequestMethod() + " " + x.getRequestURI());
            byte[] out = "[]".getBytes(StandardCharsets.UTF_8);
            x.sendResponseHeaders(200, out.length);
            x.getResponseBody().write(out);
            x.close();
        });

        assertThat(new GithubReleaseSource(new EgressHttpClient(2_000), settings).releases()).isEmpty();
        assertThat(requests).containsExactly("GET /api/v3/repos/acme/app/releases?per_page=100");
    }
}
