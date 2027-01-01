package com.daquv.quviagent.relay;

import java.io.IOException;
import java.net.URI;
import java.util.Optional;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;

import com.daquv.quviagent.coordination.AgentInstance;
import com.daquv.quviagent.coordination.InstanceRole;
import com.daquv.quviagent.coordination.PeerForward;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;

/**
 * 다른 인스턴스가 낸 턴 토큰으로 온 릴레이 요청을 그 인스턴스에 넘긴다 — 턴의 게이트는 낸 프로세스의 메모리에만 있다. 낸 프로세스가
 * 죽었거나 닿지 않으면 그대로 지나가 {@link RelayFace} 가 503 으로 답한다.
 */
@Slf4j
final class RelayForwardFilter extends OncePerRequestFilter {

    private final Relay relay;
    private final InstanceRole role;
    private final PeerForward forward;
    private final int relayPort;

    /** @param relayPort 릴레이의 전용 포트 — 어느 인스턴스나 같다. 0 이면 릴레이가 API 포트에 선다 */
    RelayForwardFilter(Relay relay, InstanceRole role, PeerForward forward, int relayPort) {
        this.relay = relay;
        this.role = role;
        this.forward = forward;
        this.relayPort = relayPort;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Optional<URI> peer = "POST".equals(request.getMethod()) && !PeerForward.forwarded(request)
                ? relay.holder(RelayFace.bearer(request.getHeader(HttpHeaders.AUTHORIZATION))).flatMap(this::addressOf)
                : Optional.empty();
        if (peer.isEmpty()) {
            chain.doFilter(request, response);
            return;
        }
        try {
            forward.send(peer.get(), request, response);
        } catch (PeerForward.Unreached e) {
            log.info("[relay] {}", e.getMessage());
            chain.doFilter(request, response);
        } catch (IOException e) {
            if (response.isCommitted()) {
                throw e;
            }
            // 503 이 아니다 — 저쪽이 도구를 이미 불렀을 수 있어 다시 보내면 안 된다.
            log.warn("[relay] the instance that runs the turn was lost while it answered: {}", e.toString());
            response.reset();
            response.setStatus(HttpServletResponse.SC_BAD_GATEWAY);
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.getWriter().write("{\"error\":\"workflow_instance_lost\"}");
        }
    }

    private Optional<URI> addressOf(AgentInstance holder) {
        return role.addressOf(holder.instanceId(), holder.bootId()).map(api -> relayPort == 0 ? api
                : URI.create(api.getScheme() + "://" + api.getHost() + ":" + relayPort));
    }
}
