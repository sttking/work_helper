package com.daquv.quvi.service.mcp.oauth;

import com.daquv.quvi.config.PublicBaseUrl;
import com.daquv.quvi.entity.McpAuthState;
import com.daquv.quvi.entity.RemoteMcpServer;
import com.daquv.quvi.repository.McpAuthStateRepository;
import com.daquv.quvi.repository.RemoteMcpServerRepository;
import com.daquv.quvi.service.atrest.SecretCipher;
import com.daquv.quvi.service.mcp.McpToolClient;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthSigningKey;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: refactor-safety — consent ticket(행위자 userId 운반)의 mint→resolve 왕복 및 변조·만료·형식오류 거부 동작 잠금.
 *
 * <p>ticket 은 consent bootstrap 구간(트리거→브라우저 도착)에서 quvi-data 가 *이미 아는* 행위자를 재로그인 없이 운반하는
 * quvi-data 내부 값이다(AS 로 가지 않음). 여기선 입력→출력 수준의 behavior 만 검증한다 — AES-GCM 이
 * 변조를 잡고, 만료/형식오류가 거부되며, 정상 ticket 은 같은 userId 로 복원되는지.
 *
 * Rule: MC-C6, SEC-A7
 */
class McpOAuthConsentTicketTest {

    private static final RemoteMcpServer SERVER = RemoteMcpServer.builder().id(1L).alias("acme").build();

    private static final Instant MINTED_AT = Instant.parse("2026-01-01T00:00:00Z");

    private McpOAuthService service;
    /** ticket 을 봉인하는 것과 같은 키의 cipher — 만료·형식오류 ticket 을 직접 만들 때 쓴다. */
    private SecretCipher ticketCipher;
    private SecretCipher cipher;
    private McpOAuthSigningKey signingKey;

    @BeforeEach
    void setUp() {
        cipher = new SecretCipher(Base64.getEncoder().encodeToString(
                "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8)), false);
        signingKey = new McpOAuthSigningKey(Base64.getEncoder().encodeToString(new byte[32]), null);
        ticketCipher = SecretCipher.withKey(signingKey.derive(McpOAuthService.CONSENT_TICKET_PURPOSE));
        service = serviceAt(Clock.systemUTC(), new HashMap<>());
    }

    /** {@code clock} 을 시계로 쓰는 서비스 — 같은 {@code rows} 를 넘기면 발급한 대기 행을 함께 본다. */
    private McpOAuthService serviceAt(Clock clock, Map<String, McpAuthState> rows) {
        // mint/resolve 는 키·대기 행·MCP Server 조회만 사용 — 나머지 의존성은 null 로 충분.
        return new McpOAuthService(servers(), null, pendingTickets(rows), null, null,
                cipher, signingKey, new PublicBaseUrl(""), null, new RefreshTurns(RefreshTurns.Lease.ALWAYS, 1_000), clock);
    }

    static RemoteMcpServerRepository servers() {
        RemoteMcpServerRepository servers = mock(RemoteMcpServerRepository.class);
        when(servers.findByAlias(anyString())).thenReturn(Optional.empty());
        when(servers.findByAlias(SERVER.getAlias())).thenReturn(Optional.of(SERVER));
        return servers;
    }

    /** {@code rows} 를 auth_state 표로 쓰는 repository — 같은 map 을 쓰는 서비스는 같은 DB 를 본다. */
    static McpAuthStateRepository pendingTickets(Map<String, McpAuthState> rows) {
        McpAuthStateRepository repo = mock(McpAuthStateRepository.class);
        when(repo.save(any(McpAuthState.class))).thenAnswer(inv -> {
            McpAuthState row = inv.getArgument(0);
            rows.put(row.getState(), row);
            return row;
        });
        when(repo.consumeConsentTicket(anyString(), anyString(), anyLong())).thenAnswer(inv -> {
            McpAuthState row = rows.get(inv.<String>getArgument(0));
            if (row == null || !row.getUserId().equals(inv.getArgument(1))
                    || !row.getMcpServerId().equals(inv.getArgument(2))) {
                return 0;
            }
            rows.remove(row.getState());
            return 1;
        });
        return repo;
    }

    @Test
    void mint_then_resolve_returns_same_user() {
        // Given
        String ticket = service.mintConsentTicket(SERVER, "hong@daquv.com");
        // When / Then
        assertThat(service.resolveConsentTicket(ticket, "acme")).isEqualTo("hong@daquv.com");
    }

    @Test
    void userId_with_pipe_survives_roundtrip() {
        // Given: '|' 를 포함한 userId 도 마지막 칸이라 보존돼야 한다.
        String weird = "a|b@daquv.com";
        String ticket = service.mintConsentTicket(SERVER, weird);
        // When / Then
        assertThat(service.resolveConsentTicket(ticket, "acme")).isEqualTo(weird);
    }

    @Test
    void tampered_ticket_rejected() {
        // Given: 정상 ticket 의 가운데 1글자 변조 → GCM tag 검증 실패.
        String ticket = service.mintConsentTicket(SERVER, "hong@daquv.com");
        char[] c = ticket.toCharArray();
        int mid = c.length / 2;
        c[mid] = (c[mid] == 'A') ? 'B' : 'A';
        String tampered = new String(c);
        // When / Then
        assertThatThrownBy(() -> service.resolveConsentTicket(tampered, "acme"))
                .isInstanceOf(McpToolClient.McpClientException.class);
    }

    @Test
    void expired_ticket_rejected() {
        // Given: exp=0(1970) 으로 직접 암호화한 ticket.
        String expired = ticketCipher.encrypt("0|1|ticket-x|hong@daquv.com");
        // When / Then
        assertThatThrownBy(() -> service.resolveConsentTicket(expired, "acme"))
                .isInstanceOf(McpToolClient.McpClientException.class)
                .hasMessageContaining("만료");
    }

    @Test
    void ticket_resolves_at_the_end_of_its_15_minutes() {
        // Given
        Map<String, McpAuthState> rows = new HashMap<>();
        String ticket = serviceAt(Clock.fixed(MINTED_AT, ZoneOffset.UTC), rows)
                .mintConsentTicket(SERVER, "hong@daquv.com");
        McpOAuthService later = serviceAt(Clock.fixed(MINTED_AT.plus(Duration.ofMinutes(15)), ZoneOffset.UTC), rows);
        // When / Then
        assertThat(later.resolveConsentTicket(ticket, "acme")).isEqualTo("hong@daquv.com");
    }

    @Test
    void ticket_is_rejected_one_second_after_its_15_minutes() {
        // Given
        Map<String, McpAuthState> rows = new HashMap<>();
        String ticket = serviceAt(Clock.fixed(MINTED_AT, ZoneOffset.UTC), rows)
                .mintConsentTicket(SERVER, "hong@daquv.com");
        McpOAuthService later = serviceAt(
                Clock.fixed(MINTED_AT.plus(Duration.ofMinutes(15)).plusSeconds(1), ZoneOffset.UTC), rows);
        // When / Then
        assertThatThrownBy(() -> later.resolveConsentTicket(ticket, "acme"))
                .isInstanceOf(McpToolClient.McpClientException.class)
                .hasMessageContaining("만료");
    }

    @Test
    void malformed_ticket_rejected() {
        // Given: 구분자 '|' 없는 평문을 암호화 → 형식오류.
        String malformed = ticketCipher.encrypt("no-pipe-here");
        // When / Then
        assertThatThrownBy(() -> service.resolveConsentTicket(malformed, "acme"))
                .isInstanceOf(McpToolClient.McpClientException.class);
    }
}
