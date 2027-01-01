package com.daquv.quvi.service.mcp.server.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

import com.daquv.quvi.config.PublicBaseUrl;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.repository.OAuthCodeUseRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.atrest.DeploymentSecrets;
import com.daquv.quvi.service.mcp.oauth.PkceUtil;

/**
 * Purpose: property — token·introspect 의 거절(이미 쓰인 code, PKCE 불일치, 틀린 client 비밀) 하나는 사유와 client 이름을 실은
 * WARN 한 줄을 남기고, 그 줄에는 code·verifier·비밀 값이 없다.
 */
// 옆 클래스가 Spring 컨텍스트를 띄우면 LoggingSystem 이 logback 을 다시 초기화하며 appender 를 떼어 낸다.
@Isolated
class McpOAuthRejectionLogTest {

    private static final String BASE = "https://quvi.example.com";
    private static final String FRONT = "https://mcp.example.com/mcp";
    private static final String FRONT_NAME = "Acme MCP";
    private static final String CLIENT = "mcp-fuse";
    private static final String SECRET = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
    private static final String WRONG_SECRET = "wrong-secret-value";
    private static final String USER = "kim";

    private final Map<String, String> store = new HashMap<>();
    private McpOAuthServer server;
    private Logger logger;
    private ListAppender<ILoggingEvent> appender;

    @BeforeEach
    void setUp() {
        TextStoreService textStore = mock(TextStoreService.class);
        when(textStore.read(any(TextStoreEntityType.class), anyString(), anyString()))
                .thenAnswer(inv -> store.get(key(inv.getArgument(0), inv.getArgument(1), inv.getArgument(2))));
        doAnswer(inv -> store.put(key(inv.getArgument(0), inv.getArgument(1), inv.getArgument(2)), inv.getArgument(3)))
                .when(textStore).write(any(TextStoreEntityType.class), anyString(), anyString(), anyString());
        // quvi_oauth_code_use — 기본키 충돌로 한 번만 들어간다.
        Set<String> usedCodes = new HashSet<>();
        OAuthCodeUseRepository codeUses = mock(OAuthCodeUseRepository.class);
        when(codeUses.insert(anyString(), anyLong())).thenAnswer(inv -> {
            if (!usedCodes.add(inv.getArgument(0))) {
                throw new DataIntegrityViolationException("duplicate key");
            }
            return 1;
        });
        when(codeUses.existsById(anyString())).thenAnswer(inv -> usedCodes.contains(inv.<String>getArgument(0)));

        UserRepository users = mock(UserRepository.class);
        when(users.findLive(anyString())).thenReturn(Optional.empty());
        when(users.findLive(USER)).thenReturn(Optional.of(new User(USER, "pw", USER, false)));

        McpOAuthSigningKey signingKey = new McpOAuthSigningKey(Base64.getEncoder().encodeToString(new byte[32]),
                mock(DeploymentSecrets.class));
        server = new McpOAuthServer(new McpOAuthTokens(signingKey),
                new McpOAuthGrantStore(textStore, InMemoryGrantRows.create(), codeUses), users,
                new McpOAuthFrontResource(FRONT, FRONT_NAME, CLIENT, sha256(SECRET)),
                new McpClientMetadataDocuments(url -> "", Clock.systemUTC(), ""), new PublicBaseUrl(BASE));

        logger = (Logger) LoggerFactory.getLogger(McpOAuthServer.class);
        appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(appender);
    }

    @Test
    void aWrongVerifierAndThenTheReusedCodeEachLeaveOneWarn() {
        String verifier = PkceUtil.newVerifier();
        String wrongVerifier = PkceUtil.newVerifier();
        String code = codeFor(verifier);

        assertThatThrownBy(() -> server.token(exchange(code, wrongVerifier, SECRET), null))
                .isInstanceOf(McpOAuthServer.OAuthError.class).hasMessageContaining("PKCE");
        assertSingleWarn("PKCE verification failed", code, verifier, wrongVerifier, SECRET);

        appender.list.clear();
        server.token(exchange(code, verifier, SECRET), null);
        assertThatThrownBy(() -> server.token(exchange(code, verifier, SECRET), null))
                .isInstanceOf(McpOAuthServer.OAuthError.class).hasMessageContaining("already used");
        assertSingleWarn("code already used", code, verifier, SECRET);
    }

    @Test
    void aWrongOrMissingClientSecretLeavesOneWarn() {
        String verifier = PkceUtil.newVerifier();
        String code = codeFor(verifier);

        assertThatThrownBy(() -> server.token(exchange(code, verifier, WRONG_SECRET), null))
                .isInstanceOfSatisfying(McpOAuthServer.OAuthError.class,
                        e -> assertThat(e.code()).isEqualTo("invalid_client"));
        assertSingleWarn("client authentication failed", code, verifier, WRONG_SECRET);

        appender.list.clear();
        Map<String, String> noClient = new LinkedHashMap<>(exchange(code, verifier, null));
        noClient.remove("client_id");
        assertThatThrownBy(() -> server.token(noClient, null))
                .isInstanceOfSatisfying(McpOAuthServer.OAuthError.class,
                        e -> assertThat(e.code()).isEqualTo("invalid_client"));
        assertSingleWarn("client authentication failed", code, verifier);

        appender.list.clear();
        String basic = "Basic " + Base64.getEncoder()
                .encodeToString((CLIENT + ":" + WRONG_SECRET).getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(() -> server.introspect(Map.of("token", "some-token"), basic))
                .isInstanceOfSatisfying(McpOAuthServer.OAuthError.class,
                        e -> assertThat(e.code()).isEqualTo("invalid_client"));
        assertSingleWarn("client authentication failed", WRONG_SECRET, "some-token");
    }

    private void assertSingleWarn(String reason, String... absent) {
        List<ILoggingEvent> warns = appender.list.stream().filter(e -> e.getLevel() == Level.WARN).toList();
        assertThat(warns).singleElement().satisfies(e -> {
            assertThat(e.getFormattedMessage()).contains(reason, FRONT_NAME);
            assertThat(e.getFormattedMessage()).doesNotContain(absent);
        });
    }

    private String codeFor(String verifier) {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("response_type", "code");
        params.put("client_id", CLIENT);
        params.put("redirect_uri", FRONT + "/connect/identify");
        params.put("code_challenge", PkceUtil.challengeS256(verifier));
        params.put("code_challenge_method", "S256");
        params.put("resource", FRONT);
        params.put("state", "s");
        return server.issueCode(USER, server.validateAuthorize(params), null);
    }

    private static Map<String, String> exchange(String code, String verifier, String secret) {
        Map<String, String> form = new LinkedHashMap<>();
        form.put("grant_type", "authorization_code");
        form.put("client_id", CLIENT);
        form.put("code", code);
        form.put("redirect_uri", FRONT + "/connect/identify");
        form.put("code_verifier", verifier);
        if (secret != null) {
            form.put("client_secret", secret);
        }
        return form;
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String key(Object type, Object entityId, Object field) {
        return type + "|" + entityId + "|" + field;
    }
}
