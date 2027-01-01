package com.daquv.quviagent.pccall;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import com.daquv.quviagent.mcp.McpServer;
import com.daquv.quviagent.mcpregistry.McpServers;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpServer;

/**
 * invariant — a registered server's delivery is made only for a customer domain the turn's person may use with its agent switch on,
 * always asked, listed only to an app that runs deliveries, and with a package on the creating server's own origin, a 64-digit
 * sha256, a whole size and a plain file name; anything else is refused in words before a call exists. A package whose server stops
 * sending midway ends as unreadable and leaves no file; one that is only slow is read whole.
 *
 * Rule: RD-I34, SHL-C13
 */
class ShipSendsTest {

    private static final String REFUSED = "not usable";

    private final McpServers servers = mock(McpServers.class);
    private final PcCallUses uses = new PcCallUses() {
        @Override
        public boolean mayUse(String server, String target, String userId) {
            return true;
        }

        @Override
        public String useEnded(String server, String target, String userId) {
            return null;
        }

        @Override
        public String takeUpRefusal(String server, String target, String userId) {
            return null;
        }

        @Override
        public String shipRefusal(String domain, String userId) {
            return "acme".equals(domain) && "maker".equals(userId) ? null : REFUSED;
        }
    };
    private final ShipSends ships = new ShipSends(servers, uses, HttpClient.newHttpClient(), Duration.ofSeconds(1));

    ShipSendsTest() {
        when(servers.attachable()).thenReturn(List.of(new McpServer("packager", URI.create("https://packager.example/mcp"), false, false),
                new McpServer("other", URI.create("https://other.example/mcp"), false, false)));
    }

    private static ObjectNode args() {
        return JsonMappers.DEFAULT.createObjectNode().put("url", "https://packager.example/files/p1").put("sha256", "AB".repeat(32))
                .put("size", 1024).put("name", "release.tar");
    }

    private static PcCalls.NewCall call(String server, String userId, String domain, ObjectNode args, boolean auto) {
        return new PcCalls.NewCall("s1", userId, server, PcCalls.SHIP_SEND, domain, args, auto, null, null);
    }

    private void refused(PcCalls.NewCall c, int status, String words) {
        assertThatThrownBy(() -> ships.admit(c)).isInstanceOfSatisfying(PcCalls.Refused.class, e -> {
            assertThat(e.status()).isEqualTo(status);
            assertThat(e.getMessage()).contains(words);
        });
    }

    @Test
    void aDeliveryIsMadeAsked_andListedOnlyToAnAppThatRunsOne() {
        PcCalls.NewCall made = ships.admit(call("packager", "maker", " acme ", args(), false));

        assertThat(made.kind()).isEqualTo(PcCalls.SHIP_SEND);
        assertThat(made.target()).isEqualTo("acme");
        assertThat(made.unasked()).isFalse();
        assertThat(made.requires()).containsExactly(ShipSends.CAPABILITY);
        assertThat(ShipSendArgs.parse(made.arguments()).sha256()).isEqualTo("ab".repeat(32));
    }

    @Test
    void aDomainThePersonMayNotUseOrWhoseSwitchIsOff_isRefusedInWords() {
        refused(call("packager", "maker", "beta", args(), false), 403, REFUSED);
        refused(call("packager", "someone-else", "acme", args(), false), 403, REFUSED);
        refused(call("packager", "maker", " ", args(), false), 400, "target must name the customer domain");
    }

    @Test
    void aDeliveryIsNeverRunUnasked() {
        refused(call("packager", "maker", "acme", args(), true), 400, "always asked");
    }

    @Test
    void thePackageIsReadOnlyFromTheCreatingServersOwnOrigin() {
        refused(call("other", "maker", "acme", args(), false), 400, "creating server's own origin");
        refused(call("packager", "maker", "acme", args().put("url", "https://packager.example:8443/files/p1"), false), 400, "own origin");
        refused(call("packager", "maker", "acme", args().put("url", "http://packager.example/files/p1"), false), 400, "own origin");
        refused(call("gone", "maker", "acme", args(), false), 400, "own origin");
        refused(call("packager", "maker", "acme", args().put("url", "https://u:p@packager.example/files/p1"), false), 400, "no user name");
        refused(call("packager", "maker", "acme", args().put("url", "file:///etc/passwd"), false), 400, "http(s)");
        assertThat(ships.admit(call("packager", "maker", "acme", args().put("url", "https://PACKAGER.example:443/x?t=1"), false)))
                .as("the default port and the host's case are one origin").isNotNull();
    }

    @Test
    void theDigestTheSizeAndTheNameAreChecked() {
        refused(call("packager", "maker", "acme", args().put("sha256", "abc"), false), 400, "sha256");
        refused(call("packager", "maker", "acme", args().put("size", 0), false), 400, "size");
        refused(call("packager", "maker", "acme", args().put("size", 1.5), false), 400, "size");
        refused(call("packager", "maker", "acme", args().put("size", "1024"), false), 400, "size");
        refused(call("packager", "maker", "acme", args().put("size", ShipSendArgs.MAX_SIZE + 1), false), 400, "size");
        for (String name : new String[] {"", ".", "..", "a/b.tar", "a\\b.tar", "a\nb.tar"}) {
            refused(call("packager", "maker", "acme", args().put("name", name), false), 400, "name");
        }
        refused(call("packager", "maker", "acme", args().put("tag", "v1\nv2"), false), 400, "tag");
        assertThat(ShipSendArgs.forApp(args()).has("url")).as("the app never reads the address").isFalse();
    }

    @Test
    @Timeout(30)
    void aServerThatStopsSendingMidway_failsTheDownloadInWords_andASlowOneIsReadWhole(@TempDir Path dir) throws Exception {
        byte[] bytes = new byte[600];
        Arrays.fill(bytes, (byte) 7);
        CountDownLatch over = new CountDownLatch(1);
        HttpServer packager = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        packager.createContext("/stalls", exchange -> {
            exchange.sendResponseHeaders(200, bytes.length);
            OutputStream out = exchange.getResponseBody();
            out.write(bytes, 0, 100);
            out.flush();
            await(over, 60_000);
            exchange.close();
        });
        packager.createContext("/slow", exchange -> {
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                for (int at = 0; at < bytes.length; at += 100) {
                    await(over, 250);
                    out.write(bytes, at, 100);
                    out.flush();
                }
            }
        });
        packager.start();
        try {
            URI origin = URI.create("http://127.0.0.1:" + packager.getAddress().getPort());
            when(servers.attachable()).thenReturn(List.of(new McpServer("packager", origin.resolve("/mcp"), false, false)));
            ObjectNode args = args().put("sha256", HexFormat.of().formatHex(ShipSends.sha256().digest(bytes))).put("size", bytes.length);
            Path file = dir.resolve("p.pkg");

            ships.download(new PcCalls.ShipCall("c1", "packager", "maker", "acme", args.deepCopy().put("url", origin + "/slow")), file);
            assertThat(Files.readAllBytes(file)).as("longer than the limit in all, never between two reads").isEqualTo(bytes);

            assertThatThrownBy(() -> ships.download(
                    new PcCalls.ShipCall("c2", "packager", "maker", "acme", args.deepCopy().put("url", origin + "/stalls")), file))
                    .isInstanceOf(ShipSends.Unreadable.class).hasMessageContaining("packager").hasMessageContaining("1초");
            assertThat(file).doesNotExist();
        } finally {
            over.countDown();
            packager.stop(0);
        }
    }

    private static void await(CountDownLatch over, long ms) {
        try {
            over.await(ms, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
