package com.daquv.quvi.service.mcp.oauth;

import com.daquv.quvi.config.PublicBaseUrl;
import com.daquv.quvi.entity.McpAuthState;
import com.daquv.quvi.entity.RemoteMcpServer;
import com.daquv.quvi.service.atrest.DeploymentSecrets;
import com.daquv.quvi.service.atrest.SecretCipher;
import com.daquv.quvi.service.mcp.McpToolClient;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthSigningKey;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — consent ticket 은 at-rest 키가 없거나 공개 fallback 키뿐인 배포에서도 이 배포가 낸 것만 풀리고
 * 행위자를 드러내지 않는다. 손으로 쓴 {@code exp|userId} 가 ticket 으로 통하면 누구나 남의 이름으로 grant 를 묶는다.
 * 같은 배포의 다른 instance 가 낸 ticket 은 풀린다.
 *
 * <p>{@code @Isolated}: 복호 실패 로그를 붙잡는다 — logger 가 JVM 전역이다.
 *
 * Rule: SEC-A7
 */
@Isolated
class McpOAuthConsentTicketForgeryTest {

    private static final String VICTIM = "victim@daquv.com";
    private static final RemoteMcpServer SERVER = RemoteMcpServer.builder().id(1L).alias("acme").build();

    /** 한 배포의 공유 DB(text_store) — 같은 map 을 쓰는 서비스는 같은 배포의 instance 다. */
    private Map<String, String> deploymentStore;
    /** 같은 배포의 공유 DB(auth_state). */
    private Map<String, McpAuthState> deploymentAuthStates;

    private Logger logger;
    private ListAppender<ILoggingEvent> appender;

    @BeforeEach
    void setUp() {
        deploymentStore = new HashMap<>();
        deploymentAuthStates = new HashMap<>();
        logger = (Logger) LoggerFactory.getLogger(McpOAuthService.class);
        appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(appender);
    }

    @Test
    void handWrittenTicket_isRefused_withoutAtRestKey() {
        McpOAuthService service = instance(deploymentStore, deploymentAuthStates, keylessCipher(false));

        assertThatThrownBy(() -> service.resolveConsentTicket("4102444800|1|ticket-x|" + VICTIM, "acme"))
                .isInstanceOf(McpToolClient.McpClientException.class);
    }

    @Test
    void handWrittenTicket_isRefused_withPublicFallbackKey() {
        SecretCipher fallback = keylessCipher(true);
        McpOAuthService service = instance(deploymentStore, deploymentAuthStates, fallback);

        assertThatThrownBy(() -> service.resolveConsentTicket(fallback.encrypt("4102444800|1|ticket-x|" + VICTIM), "acme"))
                .isInstanceOf(McpToolClient.McpClientException.class);
    }

    @Test
    void mintedTicket_hidesTheActor_withoutAtRestKey() {
        McpOAuthService service = instance(deploymentStore, deploymentAuthStates, keylessCipher(false));

        String ticket = service.mintConsentTicket(SERVER, VICTIM);

        assertThat(ticket).doesNotContain(VICTIM).doesNotContain("victim");
        assertThat(service.resolveConsentTicket(ticket, "acme")).isEqualTo(VICTIM);
    }

    @Test
    void ticketFromAnotherInstanceOfTheSameDeployment_resolves() {
        McpOAuthService minted = instance(deploymentStore, deploymentAuthStates, keylessCipher(false));
        McpOAuthService other = instance(deploymentStore, deploymentAuthStates, keylessCipher(false));

        assertThat(other.resolveConsentTicket(minted.mintConsentTicket(SERVER, VICTIM), "acme")).isEqualTo(VICTIM);
    }

    @Test
    void ticketFromAnotherDeployment_isRefused() {
        McpOAuthService elsewhere = instance(new HashMap<>(), new HashMap<>(), keylessCipher(false));
        McpOAuthService here = instance(deploymentStore, deploymentAuthStates, keylessCipher(false));

        String foreign = elsewhere.mintConsentTicket(SERVER, VICTIM);

        assertThatThrownBy(() -> here.resolveConsentTicket(foreign, "acme"))
                .isInstanceOf(McpToolClient.McpClientException.class);
    }

    @Test
    void undecryptableTicket_isLoggedAsWarning_withCause_andWithoutTheTicket() {
        McpOAuthService elsewhere = instance(new HashMap<>(), new HashMap<>(), keylessCipher(false));
        McpOAuthService here = instance(deploymentStore, deploymentAuthStates, keylessCipher(false));
        String foreign = elsewhere.mintConsentTicket(SERVER, VICTIM);

        assertThatThrownBy(() -> here.resolveConsentTicket(foreign, "acme"))
                .isInstanceOf(McpToolClient.McpClientException.class)
                .hasCauseInstanceOf(Exception.class);

        assertThat(appender.list).filteredOn(e -> e.getLevel() == Level.WARN)
                .singleElement()
                .satisfies(e -> assertThat(e.getFormattedMessage()).doesNotContain(foreign));
    }

    private static McpOAuthService instance(Map<String, String> store, Map<String, McpAuthState> authStates,
                                            SecretCipher atRest) {
        DeploymentSecrets secrets = mock(DeploymentSecrets.class);
        when(secrets.find(any(DeploymentSecrets.Name.class)))
                .thenAnswer(inv -> Optional.ofNullable(store.get(inv.<DeploymentSecrets.Name>getArgument(0).name())));
        when(secrets.insertIfAbsent(any(DeploymentSecrets.Name.class), anyString()))
                .thenAnswer(inv -> {
                    String mine = inv.getArgument(1);
                    String kept = store.putIfAbsent(inv.<DeploymentSecrets.Name>getArgument(0).name(), mine);
                    return kept == null ? mine : kept;
                });
        return new McpOAuthService(McpOAuthConsentTicketTest.servers(), null,
                McpOAuthConsentTicketTest.pendingTickets(authStates), null, null,
                atRest, new McpOAuthSigningKey("", secrets), new PublicBaseUrl(""), null,
                new RefreshTurns(RefreshTurns.Lease.ALWAYS, 1_000));
    }

    private static SecretCipher keylessCipher(boolean allowInsecureFallbackKey) {
        return new SecretCipher("", allowInsecureFallbackKey);
    }
}
