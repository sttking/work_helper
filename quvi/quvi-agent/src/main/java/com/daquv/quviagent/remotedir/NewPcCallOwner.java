package com.daquv.quviagent.remotedir;

import java.util.Optional;
import java.util.regex.Pattern;

import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;

import com.daquv.quviagent.coordination.AgentInstance;
import com.daquv.quviagent.coordination.InstanceRole;
import com.daquv.quviagent.coordination.RequestOwner;
import com.daquv.quviagent.mcp.McpCall;
import com.daquv.quviagent.nativeapp.LinkHolder;
import com.daquv.quviagent.pccall.PcCallTokens;
import com.daquv.quviagent.support.RoutedPath;

import jakarta.servlet.http.HttpServletRequest;

/**
 * 새 PC call 은 그 사람의 앱이 이어진 인스턴스가 만든다 — 파일을 싣고 앱의 연결로 돌리는 것이 거기 있어서다(RD-A10). 앱이 어디에도 없으면 답하지
 * 않는다: 받은 쪽이 그 까닭을 말한다.
 */
@Component
class NewPcCallOwner implements RequestOwner {

    private static final Pattern REMOTE = Pattern.compile("/remote/(?:exec|pull|push|secret)");

    private final InstanceRole role;
    private final RemoteCalls remote;
    private final PcCallTokens tokens;
    private final LinkHolder holder;

    NewPcCallOwner(InstanceRole role, RemoteCalls remote, PcCallTokens tokens, LinkHolder holder) {
        this.role = role;
        this.remote = remote;
        this.tokens = tokens;
        this.holder = holder;
    }

    @Override
    public Optional<AgentInstance> of(HttpServletRequest request) {
        if (!role.shared() || !"POST".equals(request.getMethod())) {
            return Optional.empty();
        }
        String path = RoutedPath.of(request);
        Optional<String> person = REMOTE.matcher(path).matches()
                ? remote.caller(request.getHeader(HttpHeaders.AUTHORIZATION)).map(RemoteCalls.Caller::ownerId)
                : "/api/pc-calls".equals(path) ? tokens.verify(request.getHeader(McpCall.TURN_HEADER)).map(PcCallTokens.Turn::person)
                        : Optional.empty();
        return person.flatMap(holder::of);
    }
}
