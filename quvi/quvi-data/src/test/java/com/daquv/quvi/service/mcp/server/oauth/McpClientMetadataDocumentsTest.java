package com.daquv.quvi.service.mcp.server.oauth;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;

/**
 * Purpose: invariant — client 가 자기 HTTPS 주소를 client_id 로 쓰는 등록(CIMD)은 허용 호스트의 문서만, 그 문서가 자기 주소를
 * client_id 로 말하고 공개 client 이며 redirect_uris 가 맞을 때만 client 가 된다. 허용 호스트를 비우면 꺼져 있고 어떤 주소도
 * 가져가지 않는다(인가 서버가 사용자가 정한 URL 을 읽는 SSRF 를 열지 않는다).
 *
 * Rule: MSF-IA2
 */
class McpClientMetadataDocumentsTest {

    private static final String ID = "https://app.example.com/oauth/client.json";
    private static final String DOC = """
            {"client_id":"https://app.example.com/oauth/client.json","client_name":"Example App",
             "redirect_uris":["https://app.example.com/callback"],"token_endpoint_auth_method":"none"}""";

    private final List<String> fetched = new CopyOnWriteArrayList<>();
    private final AtomicLong now = new AtomicLong(1_000_000L);
    private volatile String body = DOC;
    private volatile boolean fails;
    private volatile CountDownLatch held;

    private McpClientMetadataDocuments documents(String trustedHosts) {
        Clock clock = new Clock() {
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
                return Instant.ofEpochMilli(now.get());
            }
        };
        return new McpClientMetadataDocuments(url -> {
            fetched.add(url);
            if (held != null) {
                try {
                    held.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            if (fails) {
                throw new IOException("down");
            }
            return body;
        }, clock, trustedHosts);
    }

    @Test
    void withoutTrustedHostsItIsOff_andNothingIsFetched() {
        McpClientMetadataDocuments off = documents("");

        assertThat(off.enabled()).isFalse();
        assertThat(off.resolve(ID)).isEmpty();
        assertThat(fetched).isEmpty();
    }

    @Test
    void aTrustedHostsDocumentBecomesAClient() {
        McpClientMetadataDocuments docs = documents("app.example.com");

        McpClientMetadataDocuments.Client client = docs.resolve(ID).orElseThrow();

        assertThat(client.name()).isEqualTo("Example App");
        assertThat(client.redirectUris()).containsExactly("https://app.example.com/callback");
    }

    @Test
    void aHostOutsideTheListIsNeverFetched() {
        McpClientMetadataDocuments docs = documents("other.example.com");

        assertThat(docs.resolve(ID)).isEmpty();
        assertThat(fetched).isEmpty();
    }

    @Test
    void aWildcardEntryCoversSubdomainsButNotTheBareDomain() {
        McpClientMetadataDocuments docs = documents("*.example.com");

        assertThat(docs.resolve(ID)).isPresent();
        assertThat(docs.resolve("https://example.com/oauth/client.json")).isEmpty();
        assertThat(docs.resolve("https://evilexample.com/oauth/client.json")).isEmpty();
    }

    @Test
    void onlyAnHttpsUrlWithAPathAndNothingSneakyIsAClientId() {
        McpClientMetadataDocuments docs = documents("app.example.com");

        for (String id : List.of("http://app.example.com/oauth/client.json", "https://app.example.com",
                "https://app.example.com/", "https://app.example.com/oauth/client.json#frag",
                "https://user@app.example.com/oauth/client.json", "https://app.example.com/a/../client.json",
                "https://app.example.com/a/./client.json")) {
            assertThat(docs.resolve(id)).as(id).isEmpty();
        }
        assertThat(fetched).isEmpty();
    }

    @Test
    void aDocumentThatNamesAnotherClientIdIsRefused() {
        body = DOC.replace("oauth/client.json\",\"client_name", "oauth/other.json\",\"client_name");

        assertThat(documents("app.example.com").resolve(ID)).isEmpty();
    }

    @Test
    void aDocumentCannotClaimASecretOrASecretBasedAuthMethod() {
        body = DOC.replace("\"token_endpoint_auth_method\":\"none\"", "\"client_secret\":\"s\"");
        assertThat(documents("app.example.com").resolve(ID)).isEmpty();
        body = DOC.replace("\"none\"", "\"client_secret_basic\"");
        assertThat(documents("app.example.com").resolve(ID)).isEmpty();
    }

    @Test
    void redirectUrisMustBePresentAndAcceptable() {
        body = DOC.replace("\"redirect_uris\":[\"https://app.example.com/callback\"]", "\"redirect_uris\":[]");
        assertThat(documents("app.example.com").resolve(ID)).isEmpty();
        body = DOC.replace("https://app.example.com/callback", "javascript:alert(1)");
        assertThat(documents("app.example.com").resolve(ID)).isEmpty();
        body = DOC.replace("\"redirect_uris\":[\"https://app.example.com/callback\"],", "");
        assertThat(documents("app.example.com").resolve(ID)).isEmpty();
    }

    @Test
    void anOversizedOrUnreadableDocumentIsRefused() {
        body = DOC + " ".repeat(McpClientMetadataDocuments.MAX_DOCUMENT_CHARS);
        assertThat(documents("app.example.com").resolve(ID)).isEmpty();
        body = "not json";
        assertThat(documents("app.example.com").resolve(ID)).isEmpty();
        fails = true;
        assertThat(documents("app.example.com").resolve(ID)).isEmpty();
        assertThat(fetched).hasSize(3);
    }

    @Test
    void aDocumentCutAtTheReadCapIsStillOverTheSizeLimit() {
        // 읽는 단계는 MAX_DOCUMENT_BYTES 에서 끊고 앞부분만 준다. 바이트당 글자가 가장 적은 경우(3바이트 글자만)에도 잘린 앞부분이
        // 글자 상한을 넘어야 잘린 문서가 크기 검사를 지나지 못한다.
        byte[] large = "가".repeat(McpClientMetadataDocuments.MAX_DOCUMENT_CHARS + 1).getBytes(StandardCharsets.UTF_8);
        body = new String(Arrays.copyOf(large, McpClientMetadataDocuments.MAX_DOCUMENT_BYTES), StandardCharsets.UTF_8);

        assertThat(body.length()).isGreaterThan(McpClientMetadataDocuments.MAX_DOCUMENT_CHARS);
        assertThat(documents("app.example.com").resolve(ID)).isEmpty();
    }

    @Test
    void aDocumentIsReadOncePerTtl() {
        McpClientMetadataDocuments docs = documents("app.example.com");

        docs.resolve(ID);
        docs.resolve(ID);
        assertThat(fetched).hasSize(1);

        now.addAndGet(McpClientMetadataDocuments.TTL_MS + 1);
        docs.resolve(ID);
        assertThat(fetched).hasSize(2);
    }

    @Test
    void aFailedReadIsRememberedBriefly_soRepeatedRequestsDoNotReachOutEachTime() {
        McpClientMetadataDocuments docs = documents("app.example.com");
        fails = true;

        docs.resolve(ID);
        docs.resolve(ID);
        assertThat(fetched).hasSize(1);

        fails = false;
        now.addAndGet(McpClientMetadataDocuments.FAILURE_TTL_MS);
        assertThat(docs.resolve(ID)).isPresent();
        assertThat(fetched).hasSize(2);
    }

    @Test
    void noMoreThanTheCapOfReadsAreInFlight_andTheOneOverIsRefusedWithoutReachingOut() throws Exception {
        McpClientMetadataDocuments docs = documents("*.example.com");
        held = new CountDownLatch(1);
        List<Thread> inFlight = new ArrayList<>();
        for (int i = 0; i < McpClientMetadataDocuments.MAX_CONCURRENT_FETCHES; i++) {
            String id = "https://a" + i + ".example.com/oauth/client.json";
            Thread t = new Thread(() -> docs.resolve(id));
            t.start();
            inFlight.add(t);
        }
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (fetched.size() < McpClientMetadataDocuments.MAX_CONCURRENT_FETCHES && System.nanoTime() < deadline) {
            Thread.onSpinWait();
        }
        assertThat(fetched).hasSize(McpClientMetadataDocuments.MAX_CONCURRENT_FETCHES);

        assertThat(docs.resolve(ID)).isEmpty();
        assertThat(fetched).doesNotContain(ID);

        held.countDown();
        for (Thread t : inFlight) {
            t.join(10_000L);
        }
        held = null;
        // 상한으로 거절한 것은 실패로 기억하지 않는다 — 자리가 나면 바로 읽는다.
        assertThat(docs.resolve(ID)).isPresent();
        assertThat(fetched).contains(ID);
    }

    @Test
    void aMissingNameFallsBackToTheHost() {
        body = DOC.replace("\"client_name\":\"Example App\",", "");

        assertThat(documents("app.example.com").resolve(ID).orElseThrow().name()).isEqualTo("app.example.com");
    }
}
