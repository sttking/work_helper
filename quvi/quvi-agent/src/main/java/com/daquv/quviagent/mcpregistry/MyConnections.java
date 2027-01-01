package com.daquv.quviagent.mcpregistry;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.contract.McpServersApi;
import com.daquv.quviagent.group.Memberships;
import com.daquv.quviagent.mcp.McpAuthMode;
import com.daquv.quviagent.mcp.McpServer;
import com.daquv.quviagent.mcp.oauth.McpOAuthService;

/** 한 사람이 동의로 붙는 MCP Server(스스로 등록한 것까지)와 지금 연결돼 있는지. 그 사람이 만나지 않는 서버는 없는 것과 같다. */
@Component
class MyConnections {

    private final McpServers servers;
    private final PersonalMcpServers personal;
    private final McpOAuthService grants;
    private final Memberships memberships;

    MyConnections(McpServers servers, PersonalMcpServers personal, McpOAuthService grants, Memberships memberships) {
        this.servers = servers;
        this.personal = personal;
        this.grants = grants;
        this.memberships = memberships;
    }

    List<McpServersApi.PersonalConnection> of(String person) {
        Set<String> off = memberships.restrictions(person, null).serversOff();
        Stream<McpServer> everybodys = servers.attachable().stream()
                .filter(s -> s.authMode() == McpAuthMode.OAUTH && !s.quringIssued() && !off.contains(s.name()));
        return Stream.concat(everybodys, personal.byConsent(person).stream())
                .map(s -> one(person, s)).toList();
    }

    private McpServersApi.PersonalConnection one(String person, McpServer server) {
        Optional<LocalDateTime> at = grants.connectedAt(person, server.url());
        return new McpServersApi.PersonalConnection(server.name(), grants.connectionRef(person, server.url()),
                at.isPresent(), at.map(t -> t.toInstant(ZoneOffset.UTC).toString()).orElse(null));
    }
}
