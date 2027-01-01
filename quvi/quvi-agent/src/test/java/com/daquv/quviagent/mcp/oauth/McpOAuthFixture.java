package com.daquv.quviagent.mcp.oauth;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;

import com.daquv.quviagent.account.Account;
import com.daquv.quviagent.account.AccountAudit;
import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.atrest.AtRestCipher;
import com.daquv.quviagent.atrest.DeploymentSecrets;
import com.daquv.quviagent.atrest.SignedPayloads;
import com.daquv.quviagent.llm.egress.EgressHttpException;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.TestClock;
import com.daquv.quviagent.mcp.PcRoute;
import com.daquv.quviagent.mcp.PcRouteUnavailable;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 손으로 조립한 {@link McpOAuthService} — grant·대기 줄은 메모리의 표, 인가 서버는 URL 마다 정해 둔 답, token 엔드포인트는
 * {@link #tokenAnswer} 가 답한다. 시계는 손으로 민다.
 */
final class McpOAuthFixture {

    static final String BASE = "https://quring.example";
    static final String SERVER = "https://data.example/mcp/data";
    static final String ISSUER = "https://as.example";
    static final String TOKEN_ENDPOINT = ISSUER + "/token";
    static final String REGISTRATION_ENDPOINT = ISSUER + "/register";

    final TestClock clock = new TestClock(Instant.parse("2026-12-14T00:00:00Z"));
    final MemoryGrants grants = new MemoryGrants();
    final MemoryAuths auths = new MemoryAuths();
    final Map<String, String> documents = new ConcurrentHashMap<>();
    final List<Map<String, String>> tokenForms = new CopyOnWriteArrayList<>();
    final List<String> registrations = new CopyOnWriteArrayList<>();
    final List<String> refusals = new CopyOnWriteArrayList<>();
    final AtRestCipher cipher = AtRestCipher.withKey(new byte[32]);
    final Accounts accounts = mock(Accounts.class);
    volatile Function<Map<String, String>, String> tokenAnswer = form -> tokens("access-1", "refresh-1");
    volatile PcRouteUnavailable unreachable;
    /** 메타데이터와 token 요청마다 탄 길 — 대화의 id, 직접 갔으면 direct. */
    final List<String> along = new CopyOnWriteArrayList<>();
    final McpOAuthService service;
    private final Function<RefreshTurns, McpOAuthService> instances;

    McpOAuthFixture() {
        this(true, false);
    }

    /** @param registration 인가 서버가 Dynamic Client Registration 을 받는가 · @param metadataDocuments CIMD 를 받는가 */
    McpOAuthFixture(boolean registration, boolean metadataDocuments) {
        documents.put("https://data.example/.well-known/oauth-protected-resource/mcp/data",
                "{\"resource\":\"" + SERVER + "\",\"authorization_servers\":[\"" + ISSUER + "\"]}");
        ObjectNode as = JsonMappers.DEFAULT.createObjectNode().put("issuer", ISSUER)
                .put("authorization_endpoint", ISSUER + "/authorize").put("token_endpoint", TOKEN_ENDPOINT);
        as.putArray("code_challenge_methods_supported").add("S256");
        if (registration) {
            as.put("registration_endpoint", REGISTRATION_ENDPOINT);
        }
        if (metadataDocuments) {
            as.put("client_id_metadata_document_supported", true);
        }
        documents.put(ISSUER + "/.well-known/oauth-authorization-server", as.toString());
        when(accounts.usable(anyString())).thenAnswer(i -> "locked".equals(i.getArgument(0)) ? Optional.empty()
                : Optional.of(new Account(i.getArgument(0), "n", Set.of(), List.of(), null)));
        AccountAudit audit = mock(AccountAudit.class);
        doAnswer(i -> refusals.add(i.getArgument(0) + "|" + i.getArgument(1, AuditEntry.Action.class) + "|"
                + i.getArgument(2) + "|" + i.getArgument(3))).when(audit).record(anyString(), any(), anyString(),
                anyString());
        DeploymentSecrets secrets = mock(DeploymentSecrets.class);
        when(secrets.derive(anyString(), anyString())).thenAnswer(i -> (i.getArgument(1, String.class) + "-key-pad-to-32-bytes!!!!!!")
                .substring(0, 32).getBytes());
        OAuthDiscovery discovery = new OAuthDiscovery(url -> {
            along.add(sessionOfRoute());
            if (unreachable != null) {
                throw unreachable;
            }
            String body = documents.get(url);
            if (body == null) {
                throw new EgressHttpException(404, "not found", null);
            }
            return body;
        });
        OAuthTokenClient tokenClient = new OAuthTokenClient(new OAuthTokenClient.Http() {
            @Override
            public String postForm(String url, Map<String, String> form) throws IOException {
                along.add(sessionOfRoute());
                tokenForms.add(new HashMap<>(form));
                try {
                    return tokenAnswer.apply(form);
                } catch (UncheckedEgress e) {
                    throw e.cause;
                }
            }

            @Override
            public String postJson(String url, String body) {
                registrations.add(body);
                return "{\"client_id\":\"dcr-client-" + registrations.size() + "\",\"token_endpoint_auth_method\":\"none\"}";
            }
        });
        instances = turns -> new McpOAuthService(grants, auths, discovery, tokenClient, cipher,
                new SignedPayloads(secrets, clock), secrets, accounts, audit, new NoTransactions(), turns, BASE, clock,
                () -> "quvi");
        service = instance(new RefreshTurns(RefreshTurns.Lease.ALWAYS, 5_000));
    }

    /** 같은 표를 보는 또 하나의 프로세스. */
    McpOAuthService instance(RefreshTurns turns) {
        return instances.apply(turns);
    }

    private static String sessionOfRoute() {
        return PcRoute.current() == null ? "direct" : PcRoute.current().sessionId();
    }

    static String tokens(String access, String refresh) {
        ObjectNode body = JsonMappers.DEFAULT.createObjectNode().put("access_token", access).put("token_type", "Bearer")
                .put("expires_in", 3600);
        if (refresh != null) {
            body.put("refresh_token", refresh);
        }
        return body.toString();
    }

    /** token 엔드포인트가 2xx 밖으로 답한다. */
    static Function<Map<String, String>, String> failing(int status, String body) {
        return form -> {
            throw new UncheckedEgress(new EgressHttpException(status, "HTTP " + status, body));
        };
    }

    /** 사람이 동의를 끝까지 간 grant 하나 — 동의 주소 → authorize → callback. */
    String consent(String person) {
        McpOAuthService.Consent consent = service.resolveTicket(ticketOf(service.consentUrl(person, SERVER)));
        McpOAuthService.AuthorizationStart start = service.startAuthorization(consent);
        String state = queryOf(start.authorizeUrl()).get("state");
        return service.completeCallback(state, "code-" + person, Map.of(McpOAuthService.cookieName(SERVER),
                service.browserBinding(state)));
    }

    QuringMcpClientGrant grantOf(String person) {
        return grants.findByUserIdAndServerUrl(person, SERVER).orElseThrow();
    }

    /** 그 grant 의 access token 을 {@code secondsLeft} 초 뒤 만료로 둔다. */
    void expireIn(String person, long secondsLeft) {
        QuringMcpClientGrant g = grantOf(person);
        grants.put(new QuringMcpClientGrant(g.getGrantId(), g.getUserId(), g.getServerUrl(), g.getClientId(),
                g.getAccessToken(), LocalDateTime.now(clock).plusSeconds(secondsLeft), g.getRefreshToken(),
                g.getScopes(), g.getUpdatedAt()));
    }

    static String ticketOf(String consentUrl) {
        return queryOf(consentUrl).get("ticket");
    }

    static Map<String, String> queryOf(String url) {
        Map<String, String> out = new HashMap<>();
        String query = url.substring(url.indexOf('?') + 1);
        for (String pair : query.split("&")) {
            int eq = pair.indexOf('=');
            out.put(pair.substring(0, eq), URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8));
        }
        return out;
    }

    /** {@link OAuthTokenClient.Http} 는 {@link IOException} 을 던진다 — 답 함수 안에서 그것을 실어 나른다. */
    static final class UncheckedEgress extends RuntimeException {
        final EgressHttpException cause;

        UncheckedEgress(EgressHttpException cause) {
            super(cause);
            this.cause = cause;
        }
    }

    static final class NoTransactions extends AbstractPlatformTransactionManager {
        @Override
        protected Object doGetTransaction() {
            return new Object();
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) {
        }

        @Override
        protected void doCommit(DefaultTransactionStatus status) {
        }

        @Override
        protected void doRollback(DefaultTransactionStatus status) {
        }
    }

    static final class MemoryGrants implements QuringMcpClientGrantRepository {
        final Map<String, QuringMcpClientGrant> rows = new ConcurrentHashMap<>();

        void put(QuringMcpClientGrant g) {
            rows.put(g.getGrantId(), g);
        }

        @Override
        public QuringMcpClientGrant save(QuringMcpClientGrant grant) {
            put(grant);
            return grant;
        }

        @Override
        public Optional<QuringMcpClientGrant> findByUserIdAndServerUrl(String userId, String serverUrl) {
            return rows.values().stream().filter(g -> g.getUserId().equals(userId) && g.getServerUrl().equals(serverUrl))
                    .findFirst();
        }

        @Override
        public List<QuringMcpClientGrant> findAll() {
            return new ArrayList<>(rows.values());
        }

        @Override
        public int refreshed(String grantId, String sent, String access, LocalDateTime expiresAt, String refresh,
                             String scopes, LocalDateTime now) {
            QuringMcpClientGrant g = rows.get(grantId);
            if (g == null || !sent.equals(g.getRefreshToken())) {
                return 0;
            }
            put(new QuringMcpClientGrant(grantId, g.getUserId(), g.getServerUrl(), g.getClientId(), access, expiresAt,
                    refresh, scopes, now));
            return 1;
        }

        @Override
        public int replaced(String grantId, String clientId, String access, LocalDateTime expiresAt, String refresh,
                            String scopes, LocalDateTime now) {
            QuringMcpClientGrant g = rows.get(grantId);
            if (g == null) {
                return 0;
            }
            put(new QuringMcpClientGrant(grantId, g.getUserId(), g.getServerUrl(), clientId, access, expiresAt,
                    refresh, scopes, now));
            return 1;
        }

        @Override
        public int resealed(String grantId, String access, String refresh) {
            QuringMcpClientGrant g = rows.get(grantId);
            put(new QuringMcpClientGrant(grantId, g.getUserId(), g.getServerUrl(), g.getClientId(), access,
                    g.getAccessExpiresAt(), refresh, g.getScopes(), g.getUpdatedAt()));
            return 1;
        }

        @Override
        public int deleteRejected(String grantId, String sent) {
            QuringMcpClientGrant g = rows.get(grantId);
            return g != null && sent.equals(g.getRefreshToken()) && rows.remove(grantId) != null ? 1 : 0;
        }

        @Override
        public int deleteRejectedAccess(String grantId, String sent) {
            QuringMcpClientGrant g = rows.get(grantId);
            return g != null && sent.equals(g.getAccessToken()) && rows.remove(grantId) != null ? 1 : 0;
        }

        @Override
        public int deleteByUserId(String userId) {
            int before = rows.size();
            rows.values().removeIf(g -> g.getUserId().equals(userId));
            return before - rows.size();
        }

        @Override
        public int deleteByUserIdAndServerUrl(String userId, String serverUrl) {
            int before = rows.size();
            rows.values().removeIf(g -> g.getUserId().equals(userId) && g.getServerUrl().equals(serverUrl));
            return before - rows.size();
        }
    }

    static final class MemoryAuths implements QuringMcpClientAuthRepository {
        final Map<String, QuringMcpClientAuth> rows = new ConcurrentHashMap<>();

        @Override
        public QuringMcpClientAuth save(QuringMcpClientAuth auth) {
            rows.put(auth.getState(), auth);
            return auth;
        }

        @Override
        public Optional<QuringMcpClientAuth> findById(String state) {
            return Optional.ofNullable(rows.get(state));
        }

        @Override
        public List<QuringMcpClientAuth> findByStateStartingWith(String prefix) {
            return rows.values().stream().filter(a -> a.getState().startsWith(prefix)).toList();
        }

        @Override
        public int consume(String state) {
            return rows.remove(state) != null ? 1 : 0;
        }

        @Override
        public int deleteExpired(LocalDateTime now) {
            int before = rows.size();
            rows.values().removeIf(a -> a.getExpiresAt().isBefore(now));
            return before - rows.size();
        }

        @Override
        public int deleteByUserId(String userId) {
            int before = rows.size();
            rows.values().removeIf(a -> a.getUserId().equals(userId));
            return before - rows.size();
        }
    }
}
