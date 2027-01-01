package com.daquv.quvi.service.mcp;

import com.daquv.quvi.entity.McpAuthMode;
import com.daquv.quvi.entity.McpTransport;
import com.daquv.quvi.entity.RemoteMcpServer;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.event.RemoteMcpServerEvents;
import com.daquv.quvi.repository.McpAuthStateRepository;
import com.daquv.quvi.repository.RemoteMcpServerRepository;
import com.daquv.quvi.repository.McpUserGrantRepository;
import com.daquv.quvi.service.mcp.oauth.OAuthDiscoveryService;
import com.daquv.quvi.service.atrest.SecretCipher;
import com.daquv.quvi.util.Strings;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 원격 MCP Server 연결 행을 고친다. 등록·수정·삭제 요청과 승인은 {@link McpServerVersionService} 가 지고, 여기는
 * 승인된 것을 행에 옮긴다.
 *
 * <p>연결 정보만 다룬다 — 도구 발견/캐시는 {@link McpToolDiscoveryService}/{@link McpToolRegistry}
 * 책임. OAUTH 연결 변경 시 기존 grant/discovery 캐시는 무효가 되므로 정리한다.
 *
 * <p>client_secret 은 {@link SecretCipher} 로 암호화해 {@code oauthClientSecretEnc} 에 저장한다 —
 * 호출자는 평문을 {@link #setOauthClientSecret} 로 넘긴다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RemoteMcpServerService {

    private final RemoteMcpServerRepository remoteMcpServerRepository;
    private final McpUserGrantRepository mcpUserGrantRepository;
    private final McpAuthStateRepository mcpAuthStateRepository;
    private final OAuthDiscoveryService oauthDiscoveryService;
    private final SecretCipher secretCipher;
    private final ApplicationEventPublisher eventPublisher;

    public List<RemoteMcpServer> findAll() {
        return remoteMcpServerRepository.findAll();
    }

    /** 이 MCP Server 에 계정을 이은 사용자 수 — OAuth 서버의 grant 하나가 사용자 하나다. */
    public long grantCount(Long id) {
        return mcpUserGrantRepository.countByMcpServerId(id);
    }

    public RemoteMcpServer findById(Long id) {
        return remoteMcpServerRepository.findById(id)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND, "MCP Server 를 찾을 수 없습니다: " + id));
    }

    /** 승인 전 등록 — 꺼진 채로 선다. 발견·연결은 켜진 행만 보므로 승인 전에는 붙지 않는다. */
    @Transactional
    public RemoteMcpServer createDisabled(Connection c) {
        LocalDateTime now = LocalDateTime.now();
        RemoteMcpServer server = RemoteMcpServer.builder()
                .transport(McpTransport.HTTP)
                .enabled(false)
                .createdAt(now)
                .build();
        c.writeTo(server);
        server.setUpdatedAt(now);
        return remoteMcpServerRepository.save(server);
    }

    /**
     * 승인된 MCP Server Version 을 행에 옮긴다. {@code enable} 이면 켠다(처음 등록의 승인) — 아니면 켬/끔은 그대로다.
     */
    @Transactional
    public RemoteMcpServer apply(Long id, Connection c, boolean enable) {
        RemoteMcpServer server = findById(id);
        String beforeAuthSig = authSig(server);
        c.writeTo(server);
        if (enable) server.setEnabled(true);
        sealCarriedSecret(server);
        server.setUpdatedAt(LocalDateTime.now());
        RemoteMcpServer saved = remoteMcpServerRepository.save(server);
        // 인증 관련(authMode·issuer·client·endpoint) 이 바뀌면 기존 grant 는 무효 — 정리.
        if (!authSig(saved).equals(beforeAuthSig)) {
            invalidateAuth(saved, "apply");
        }
        connectionChanged("apply");
        return saved;
    }

    @Transactional
    public RemoteMcpServer setEnabled(Long id, boolean enabled) {
        RemoteMcpServer server = findById(id);
        server.setEnabled(enabled);
        sealCarriedSecret(server);
        server.setUpdatedAt(LocalDateTime.now());
        RemoteMcpServer saved = remoteMcpServerRepository.save(server);
        connectionChanged("enabled");
        return saved;
    }

    /**
     * MCP Server Version 하나가 정하는 연결 칸. 켬/끔과 OAuth client secret 은 MCP Server Version 밖이다.
     * {@code transport} 가 {@link McpTransport#WEBHOOK} 이면 Webhook 이고 {@code endpoint} 는 그 URL 이다.
     */
    public record Connection(String alias, McpTransport transport, String endpoint, String description,
                             McpAuthMode authMode, String oauthIssuer, String oauthClientId, String oauthScopes) {

        void writeTo(RemoteMcpServer server) {
            server.setAlias(alias);
            server.setTransport(transport == null ? McpTransport.HTTP : transport);
            server.setEndpoint(endpoint);
            server.setDescription(description);
            server.setAuthMode(authMode == null ? McpAuthMode.NONE : authMode);
            server.setOauthIssuer(Strings.stripToNull(oauthIssuer));
            server.setOauthClientId(Strings.stripToNull(oauthClientId));
            server.setOauthScopes(Strings.stripToNull(oauthScopes));
        }
    }

    /**
     * 평문 client_secret 을 암호화해 저장. null/blank 면 변경 없음.
     *
     * @return 저장돼 있던 값과 다른 값이었는가 — 저장된 값을 열지 못하면 다른 것으로 본다
     */
    @Transactional
    public boolean setOauthClientSecret(Long id, String plaintextSecret) {
        if (plaintextSecret == null || plaintextSecret.isBlank()) {
            return false;
        }
        RemoteMcpServer server = findById(id);
        boolean changed = !plaintextSecret.trim().equals(openQuietly(server.getOauthClientSecretEnc()));
        server.setOauthClientSecretEnc(secretCipher.encrypt(plaintextSecret.trim()));
        server.setUpdatedAt(LocalDateTime.now());
        remoteMcpServerRepository.save(server);
        invalidateAuth(server, "secret");
        connectionChanged("secret");
        return changed;
    }

    private String openQuietly(String stored) {
        try {
            return secretCipher.open(stored);
        } catch (IllegalStateException e) {
            return null;
        }
    }

    @Transactional
    public void delete(Long id) {
        mcpUserGrantRepository.deleteByMcpServerId(id);
        mcpAuthStateRepository.deleteByMcpServerId(id);
        remoteMcpServerRepository.deleteById(id);
        oauthDiscoveryService.evict();
        connectionChanged("delete");
    }

    /**
     * 연결 관리자에게 워커를 다시 맞추라고 알린다. 직접 호출이 아니라 이벤트인 이유는 커밋 경계다 —
     * 상세는 {@link RemoteMcpServerEvents}.
     */
    private void connectionChanged(String reason) {
        eventPublisher.publishEvent(new RemoteMcpServerEvents.ConnectionConfigChanged(reason));
    }

    // client secret 은 MCP Server Version 밖이라 행을 고칠 때 그대로 이어 쓰인다 — 키가 없던 때의 평문이면 이때 봉인한다.
    private void sealCarriedSecret(RemoteMcpServer server) {
        server.setOauthClientSecretEnc(secretCipher.reseal(server.getOauthClientSecretEnc()));
    }

    // 모든 사용자가 다시 동의해야 하는 일이다 — "계정 연결 필요" 가 한꺼번에 뜰 때 log 로 이 변경과 잇는다.
    private void invalidateAuth(RemoteMcpServer server, String reason) {
        long revoked = mcpUserGrantRepository.deleteByMcpServerId(server.getId());
        oauthDiscoveryService.evict();
        log.info("MCP grant 일괄 폐기 (alias={}, serverId={}, reason={}, count={})",
                server.getAlias(), server.getId(), reason, revoked);
    }

    /** 토큰 유효성·discovery 에 영향을 주는 필드 시그니처. 바뀌면 grant 무효. */
    private static String authSig(RemoteMcpServer s) {
        return s.getAuthMode() + "|" + s.getEndpoint() + "|" + s.getOauthClientId()
                + "|" + s.getOauthIssuer() + "|" + s.getOauthScopes();
    }
}
