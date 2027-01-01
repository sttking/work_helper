package com.daquv.quvi.service.mcp.oauth;

import com.daquv.quvi.service.mcpevent.SubscriptionRowsInMemory;
import com.daquv.quvi.repository.UniverseConfigRepository;
import com.daquv.quvi.fixture.UniverseConfigRows;
import com.daquv.quvi.config.PublicBaseUrl;
import com.daquv.quvi.dto.mcpevent.McpEventSubscription;
import com.daquv.quvi.dto.notification.NotificationMailRequest;
import com.daquv.quvi.entity.McpAuthMode;
import com.daquv.quvi.entity.McpUserGrant;
import com.daquv.quvi.entity.RemoteMcpServer;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.McpAuthStateRepository;
import com.daquv.quvi.repository.McpUserGrantRepository;
import com.daquv.quvi.repository.RemoteMcpServerRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.atrest.SecretCipher;
import com.daquv.quvi.service.mcp.RemoteMcpServerService;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthSigningKey;
import com.daquv.quvi.service.mcp.webhook.WebhookSecretStore;
import com.daquv.quvi.service.mcpevent.McpEventStore;
import com.daquv.quvi.service.notification.NotificationMailSettings;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 암호화가 켜진 배포에서는 저장값을 새 입력 없이 이어 쓰는 저장도 평문을 쓰지 않는다. 키가 없던 때
 * 평문으로 저장된 메일 통로 SMTP 비밀번호는 비밀번호 칸을 비운 다시 저장에, Webhook 비밀 헤더의 값은 다른 헤더의 값을
 * 고치는 저장에, MCP Event webhook 구독의 서명 비밀은 확인 결과만 바꾸는 구독 저장에, 사용자 grant 의 refresh token 은
 * 인가 서버가 새 refresh token 을 주지 않은 token 갱신에, MCP Server 의 OAuth client secret 은 승인된 MCP Server Version 을
 * 옮기거나 켬/끔을 바꾸는 저장에 암호문으로 바뀌고, 보낼 때 여는 값은 그대로다.
 *
 * Rule: SEC-C2
 */
class PlaintextSecretSealedOnResaveTest {

    private static final String MAIL_PASSWORD = "plain-smtp-pass";
    private static final String HEADER_VALUE = "Bearer plain-header-value";
    private static final String REFRESH_TOKEN = "plain-refresh-token";
    private static final String CLIENT_SECRET = "plain-client-secret";
    private static final String SIGNING_SECRET = "whsec_" + Base64.getEncoder().encodeToString(new byte[32]);

    private final Map<String, String> rows = new HashMap<>();
    private TextStoreService textStore;
    private final SubscriptionRowsInMemory subscriptionRows = new SubscriptionRowsInMemory();
    // SMTP 설정은 배포 행의 컬럼에 산다 — 저장된 값을 한 자리에서 보도록 그 칸도 rows 에 비춘다.
    private final UniverseConfigRepository configs = UniverseConfigRows.inMemory(new HashMap<>(), row -> {
        if (row.getNotificationMailRelay() == null) rows.remove("relay");
        else rows.put("relay", row.getNotificationMailRelay());
    });

    @BeforeEach
    void setUp() {
        textStore = mock(TextStoreService.class);
        when(textStore.read(any(TextStoreEntityType.class), anyString(), anyString()))
                .thenAnswer(inv -> rows.get(key(inv.getArgument(0), inv.getArgument(1), inv.getArgument(2))));
        doAnswer(inv -> rows.put(key(inv.getArgument(0), inv.getArgument(1), inv.getArgument(2)), inv.getArgument(3)))
                .when(textStore).write(any(TextStoreEntityType.class), anyString(), anyString(), anyString());
    }

    @Test
    void aBlankPasswordResaveSealsThePlaintextMailPassword() {
        settings(cipherOff()).save("admin", mailRequest(MAIL_PASSWORD));
        assertThat(rows.values()).anyMatch(json -> json.contains(MAIL_PASSWORD));

        NotificationMailSettings keyed = settings(cipherOn());
        keyed.save("admin", mailRequest(null));

        assertThat(rows.values()).noneMatch(json -> json.contains(MAIL_PASSWORD));
        assertThat(rows.values()).anyMatch(json -> json.contains(SecretCipher.MARKER));
        assertThat(keyed.current().password()).isEqualTo(MAIL_PASSWORD);
    }

    @Test
    void changingOneHeaderValueSealsThePlaintextValueOfAnother() {
        webhookStore(cipherOff()).put(7L, Map.of("Authorization", HEADER_VALUE));
        assertThat(rows.values()).anyMatch(json -> json.contains(HEADER_VALUE));

        WebhookSecretStore keyed = webhookStore(cipherOn());
        keyed.put(7L, Map.of("X-Api-Key", "new-value"));

        assertThat(rows.values()).noneMatch(json -> json.contains(HEADER_VALUE) || json.contains("new-value"));
        assertThat(keyed.open(7L)).containsEntry("authorization", HEADER_VALUE).containsEntry("x-api-key", "new-value");
    }

    @Test
    void aCheckResultWriteSealsThePlaintextSubscriptionSigningSecret() {
        McpEventSubscription subscription = new McpEventSubscription();
        subscription.setId("sub_1");
        subscription.setUniverseId(7L);
        subscription.setSecret(SIGNING_SECRET);
        eventStore(cipherOff()).put(subscription);
        assertThat(rows.values()).anyMatch(json -> json.contains(SIGNING_SECRET));

        SecretCipher keyed = cipherOn();
        eventStore(keyed).change(7L, "sub_1", s -> s.setLastCheckAt(Instant.EPOCH));

        assertThat(rows.values()).noneMatch(json -> json.contains(SIGNING_SECRET));
        assertThat(rows.values()).anyMatch(json -> json.contains(SecretCipher.MARKER));
        assertThat(keyed.open(eventStore(keyed).subscription(7L, "sub_1").orElseThrow().getSecret()))
                .isEqualTo(SIGNING_SECRET);
    }

    @Test
    void aTokenRefreshWithoutRotationSealsThePlaintextRefreshToken() {
        RemoteMcpServer server = oauthServer(null);
        McpUserGrant grant = McpUserGrant.builder()
                .userId("user1").mcpServerId(1L)
                .accessTokenEnc("stale-access").accessExpiresAt(LocalDateTime.now().minusMinutes(1))
                .refreshTokenEnc(REFRESH_TOKEN)
                .build();
        McpUserGrantRepository grants = mock(McpUserGrantRepository.class);
        when(grants.findByUserIdAndMcpServerId("user1", 1L)).thenReturn(Optional.of(grant));
        OAuthDiscoveryService discovery = mock(OAuthDiscoveryService.class);
        when(discovery.resolve(any())).thenReturn(new OAuthEndpoints("https://as.example",
                "https://as.example/authorize", "https://as.example/token", List.of("S256")));
        OAuthTokenClient tokenClient = mock(OAuthTokenClient.class);
        when(tokenClient.refresh(anyString(), anyString(), any(), eq(REFRESH_TOKEN), anyString()))
                .thenReturn(new OAuthTokenResponse("fresh-access", null, 3600, null));

        SecretCipher keyed = cipherOn();
        new McpOAuthService(mock(RemoteMcpServerRepository.class), grants, mock(McpAuthStateRepository.class),
                discovery, tokenClient, keyed,
                new McpOAuthSigningKey(Base64.getEncoder().encodeToString(new byte[32]), null),
                new PublicBaseUrl("https://quvi.example"), TransactionOperations.withoutTransaction(),
                new RefreshTurns(RefreshTurns.Lease.ALWAYS, 1_000))
                .userAccessToken(server, "user1");

        assertThat(SecretCipher.isMarked(grant.getRefreshTokenEnc())).isTrue();
        assertThat(keyed.open(grant.getRefreshTokenEnc())).isEqualTo(REFRESH_TOKEN);
    }

    @Test
    void applyingAVersionOrTurningTheServerOnSealsThePlaintextClientSecret() {
        SecretCipher keyed = cipherOn();
        RemoteMcpServerService applied = serverService(oauthServer(CLIENT_SECRET), keyed);
        RemoteMcpServer afterApply = applied.apply(1L, new RemoteMcpServerService.Connection("mcp1", null,
                "https://mcp.example/mcp", "changed", McpAuthMode.OAUTH, null, "client1", null), false);

        assertThat(SecretCipher.isMarked(afterApply.getOauthClientSecretEnc())).isTrue();
        assertThat(keyed.open(afterApply.getOauthClientSecretEnc())).isEqualTo(CLIENT_SECRET);

        RemoteMcpServer afterToggle = serverService(oauthServer(CLIENT_SECRET), keyed).setEnabled(1L, false);

        assertThat(SecretCipher.isMarked(afterToggle.getOauthClientSecretEnc())).isTrue();
        assertThat(keyed.open(afterToggle.getOauthClientSecretEnc())).isEqualTo(CLIENT_SECRET);
    }

    private static RemoteMcpServer oauthServer(String storedClientSecret) {
        return RemoteMcpServer.builder()
                .id(1L).alias("mcp1").endpoint("https://mcp.example/mcp")
                .authMode(McpAuthMode.OAUTH).oauthClientId("client1")
                .oauthClientSecretEnc(storedClientSecret)
                .build();
    }

    private static RemoteMcpServerService serverService(RemoteMcpServer row, SecretCipher cipher) {
        RemoteMcpServerRepository repository = mock(RemoteMcpServerRepository.class);
        when(repository.findById(1L)).thenReturn(Optional.of(row));
        when(repository.save(any(RemoteMcpServer.class))).thenAnswer(inv -> inv.getArgument(0));
        return new RemoteMcpServerService(repository, mock(McpUserGrantRepository.class), mock(McpAuthStateRepository.class),
                mock(OAuthDiscoveryService.class), cipher, mock(ApplicationEventPublisher.class));
    }

    private NotificationMailSettings settings(SecretCipher cipher) {
        return new NotificationMailSettings(configs, cipher,
                false, "", 25, "", "", false, "");
    }

    private McpEventStore eventStore(SecretCipher cipher) {
        return new McpEventStore(textStore, mock(UniverseRepository.class), cipher, subscriptionRows.repository);
    }

    private WebhookSecretStore webhookStore(SecretCipher cipher) {
        return new WebhookSecretStore(textStore, cipher, new ObjectMapper());
    }

    private static NotificationMailRequest mailRequest(String password) {
        return new NotificationMailRequest(true, "smtp.example.com", 587, "mailer", password, true, "q@example.com",
                null);
    }

    private static SecretCipher cipherOff() {
        return SecretCipher.disabled();
    }

    private static SecretCipher cipherOn() {
        return SecretCipher.withKey(new byte[32]);
    }

    private static String key(Object type, Object id, Object field) {
        return type + "/" + id + "/" + field;
    }
}
