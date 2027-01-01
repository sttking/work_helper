package com.daquv.quvi.service.mcp.server.oauth;

import java.io.IOException;
import java.net.URI;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.daquv.quvi.client.egress.EgressHttpClient;
import com.daquv.quvi.client.egress.EgressTarget;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

import lombok.extern.slf4j.Slf4j;

/**
 * Client ID Metadata Documents(CIMD) — client 가 자기 HTTPS 주소를 {@code client_id} 로 쓰고, 그 주소의 JSON 이 이름과
 * {@code redirect_uris} 를 말한다. QUVI 는 그 문서를 읽어 client 로 세운다(DCR 의 서명된 client_id 와 같은 모양의 client).
 *
 * <p>why: 허용 호스트({@code quvi.oauth.cimd.trusted-hosts}) 안에서만 읽는다. 사용자가 보낸 URL 을 인가 서버가 가져가는 구조라
 * 아무 주소나 읽으면 사내망으로 나가는 SSRF 가 된다 — 비어 있으면 꺼져 있다(기본). 리다이렉트는 따라가지 않는다(egress transport
 * 의 JDK 기본). 문서는 공개 client 의 것만 받는다: 대칭 비밀({@code client_secret*})이 든 문서와 {@code none} 이 아닌 인증 방식은
 * 거절한다.
 *
 * <p>함정: 이 문서가 말하는 {@code redirect_uris} 에 {@code localhost} 가 있으면 같은 PC 의 다른 프로세스가 그 client 를 사칭할 수 있다
 * (CIMD 자체가 막지 못한다). 동의 화면이 {@code redirect_uri} 를 그대로 보여 주는 것이 마지막 방어다.
 */
@Slf4j
@Component
public class McpClientMetadataDocuments {

    /** 문서 크기 상한(글자). 인가 서버가 client 가 정한 크기를 그대로 읽지 않게. */
    static final int MAX_DOCUMENT_CHARS = 8 * 1024;
    // 읽는 단계의 상한(바이트) — 상한 안의 문서는 UTF-8 로 글자당 3바이트를 넘지 않아 통째로 들어온다. 함정: +1 을 빼면 3바이트
    // 글자만으로 된 큰 문서가 정확히 MAX_DOCUMENT_CHARS 글자에서 잘려 크기 검사를 통과한다 — 잘린 앞부분이 늘 상한을 넘게 하는 1바이트다.
    static final int MAX_DOCUMENT_BYTES = MAX_DOCUMENT_CHARS * 3 + 1;
    static final int MAX_CLIENT_ID_CHARS = 2048;
    static final int MAX_REDIRECT_URIS = 10;
    static final int MAX_NAME_CHARS = 100;
    static final long TTL_MS = 5 * 60_000L;
    // why: resolve 는 로그인 전 /oauth/authorize 에서 불린다. 실패를 기억하지 않으면 같은 주소도 요청마다 다시 나가고, 허용 호스트
    // 아래 주소를 바꿔 가며 보내면 요청 스레드가 외부 조회에 묶인다 — 실패는 짧게 기억하고 동시에 나가는 조회 수를 묶는다.
    static final long FAILURE_TTL_MS = 60_000L;
    static final int MAX_CACHED = 256;
    static final int MAX_CONCURRENT_FETCHES = 4;
    private static final long READ_TIMEOUT_MS = 5_000L;

    /** 읽어 검증한 client. {@code name} 은 비지 않는다. */
    public record Client(String name, List<String> redirectUris) {
    }

    @FunctionalInterface
    interface JsonSource {
        String get(String url) throws IOException;
    }

    /** {@code client} 가 null 이면 읽기에 실패한 기억이다. */
    private record Cached(Client client, long fetchedAt) {
        boolean fresh(long now) {
            return now - fetchedAt < (client == null ? FAILURE_TTL_MS : TTL_MS);
        }
    }

    private final JsonSource source;
    private final Clock clock;
    private final List<String> trustedHosts;
    private final Map<String, Cached> cache = new ConcurrentHashMap<>();
    private final Semaphore fetches = new Semaphore(MAX_CONCURRENT_FETCHES);

    @Autowired
    public McpClientMetadataDocuments(EgressHttpClient egress,
                                      @Value("${quvi.oauth.cimd.trusted-hosts:}") String trustedHosts) {
        // 플래그가 켜져도 검증한다: 문서는 client vendor 의 호스트에 있다(고객 인프라 안의 endpoint 가 아니다). 길목에서 위조한
        // redirect_uris 를 받으면 허용 호스트 목록이 아무것도 지키지 못한다.
        this(url -> egress.getJsonCapped(EgressTarget.PUBLIC, url, Map.of("Accept", "application/json"),
                READ_TIMEOUT_MS, MAX_DOCUMENT_BYTES), Clock.systemUTC(),
                trustedHosts);
    }

    McpClientMetadataDocuments(JsonSource source, Clock clock, String trustedHosts) {
        this.source = source;
        this.clock = clock;
        this.trustedHosts = splitHosts(trustedHosts);
    }

    public boolean enabled() {
        return !trustedHosts.isEmpty();
    }

    /** 이 {@code client_id} 가 문서 주소의 모양인가 — 서명된 client_id(DCR) 는 이 모양이 아니다. */
    public static boolean looksLikeClientIdUrl(String clientId) {
        return clientId != null && clientId.regionMatches(true, 0, "https://", 0, "https://".length());
    }

    /** 문서를 읽어 검증한 client. 꺼져 있거나, 허용 호스트가 아니거나, 문서가 틀리면 empty. */
    public Optional<Client> resolve(String clientId) {
        if (!enabled() || !acceptableClientId(clientId)) {
            return Optional.empty();
        }
        long now = clock.millis();
        Cached cached = cache.get(clientId);
        if (cached != null && cached.fresh(now)) {
            return Optional.ofNullable(cached.client());
        }
        // 기다리지 않는다 — 기다리면 묶이는 스레드 수가 다시 요청 수를 따라간다. 거절은 기억하지 않아 다음 요청이 다시 읽는다.
        if (!fetches.tryAcquire()) {
            log.warn("client metadata document 동시 조회가 상한({})에 차서 거절한다: host={}", MAX_CONCURRENT_FETCHES,
                    hostOf(clientId));
            return Optional.empty();
        }
        Client client;
        try {
            client = fetch(clientId);
        } finally {
            fetches.release();
        }
        remember(clientId, new Cached(client, now));
        return Optional.ofNullable(client);
    }

    private void remember(String clientId, Cached entry) {
        cache.remove(clientId);
        if (cache.size() >= MAX_CACHED) {
            cache.values().removeIf(c -> !c.fresh(entry.fetchedAt()));
        }
        // 실패 기억이 상한을 채워도 읽은 client 는 자리를 얻는다 — 실패로 채워 정상 client 의 캐시를 막지 못하게.
        if (cache.size() >= MAX_CACHED && entry.client() != null) {
            cache.values().removeIf(c -> c.client() == null);
        }
        if (cache.size() < MAX_CACHED) {
            cache.put(clientId, entry);
        }
    }

    private boolean acceptableClientId(String clientId) {
        if (!looksLikeClientIdUrl(clientId) || clientId.length() > MAX_CLIENT_ID_CHARS) {
            return false;
        }
        try {
            URI u = URI.create(clientId);
            String path = u.getRawPath();
            return "https".equalsIgnoreCase(u.getScheme()) && u.getHost() != null && u.getRawUserInfo() == null
                    && u.getRawFragment() == null && path != null && path.length() > 1 && !hasDotSegment(path)
                    && hostAllowed(u.getHost().toLowerCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static boolean hasDotSegment(String path) {
        for (String segment : path.split("/", -1)) {
            if (segment.equals(".") || segment.equals("..")) {
                return true;
            }
        }
        return false;
    }

    /** 정확히 같은 호스트이거나, {@code *.example.com} 항목이 가리키는 하위 호스트(점 하나 이상 앞선 이름). */
    private boolean hostAllowed(String host) {
        for (String entry : trustedHosts) {
            if (entry.startsWith("*.") ? host.endsWith(entry.substring(1)) && host.length() > entry.length() - 1
                    : host.equals(entry)) {
                return true;
            }
        }
        return false;
    }

    private Client fetch(String clientId) {
        String body;
        try {
            body = source.get(clientId);
        } catch (IOException | RuntimeException e) {
            // 본문은 싣지 않는다 — 가져온 쪽이 정한 입력이다.
            log.warn("client metadata document 를 읽지 못했다: host={}, {}", hostOf(clientId), e.getClass().getSimpleName());
            return null;
        }
        if (body == null || body.length() > MAX_DOCUMENT_CHARS) {
            log.warn("client metadata document 크기가 맞지 않는다: host={}", hostOf(clientId));
            return null;
        }
        try {
            JsonNode doc = JsonMappers.DEFAULT.readTree(body);
            Client client = validated(doc, clientId);
            if (client == null) {
                log.warn("client metadata document 가 맞지 않아 거절한다: host={}", hostOf(clientId));
            }
            return client;
        } catch (IOException | RuntimeException e) {
            log.warn("client metadata document 를 해석하지 못했다: host={}", hostOf(clientId));
            return null;
        }
    }

    private static Client validated(JsonNode doc, String clientId) {
        if (doc == null || !doc.isObject() || !clientId.equals(doc.path("client_id").asText(null))) {
            return null;
        }
        // 공개 client 만 — 대칭 비밀이나 비밀을 쓰는 인증 방식은 문서로 주장할 수 없다.
        if (doc.has("client_secret") || doc.has("client_secret_expires_at")) {
            return null;
        }
        if (doc.hasNonNull("token_endpoint_auth_method")
                && !"none".equals(doc.path("token_endpoint_auth_method").asText())) {
            return null;
        }
        JsonNode uris = doc.path("redirect_uris");
        if (!uris.isArray() || uris.isEmpty() || uris.size() > MAX_REDIRECT_URIS) {
            return null;
        }
        List<String> redirectUris = new ArrayList<>();
        for (JsonNode uri : uris) {
            if (!uri.isTextual() || !McpOAuthServer.isAcceptableRedirect(uri.asText())) {
                return null;
            }
            redirectUris.add(uri.asText());
        }
        String name = doc.path("client_name").asText("").strip();
        if (name.isEmpty()) {
            name = hostOf(clientId);
        }
        if (name.length() > MAX_NAME_CHARS) {
            name = name.substring(0, MAX_NAME_CHARS);
        }
        return new Client(name, List.copyOf(redirectUris));
    }

    private static String hostOf(String url) {
        try {
            String host = URI.create(url).getHost();
            return host == null ? "?" : host;
        } catch (IllegalArgumentException e) {
            return "?";
        }
    }

    private static List<String> splitHosts(String csv) {
        List<String> out = new ArrayList<>();
        if (csv != null) {
            for (String s : csv.split(",")) {
                String host = s.strip().toLowerCase(Locale.ROOT);
                if (!host.isEmpty()) {
                    out.add(host);
                }
            }
        }
        return List.copyOf(out);
    }
}
