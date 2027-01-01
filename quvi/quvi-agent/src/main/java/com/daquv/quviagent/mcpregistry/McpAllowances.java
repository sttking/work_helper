package com.daquv.quviagent.mcpregistry;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.allowance.AllowanceSource;
import com.daquv.quviagent.mcp.McpAuthMode;
import com.daquv.quviagent.mcp.McpServer;
import com.daquv.quviagent.mcp.PersonalServers;
import com.daquv.quviagent.mcp.oauth.McpOAuthService;
import com.daquv.quviagent.words.Words;

/**
 * 사람이 자기 이름으로 연결한 MCP Server — 동의한 연결과 맡긴 개인 키, 스스로 등록한 서버(거두면 등록째 지운다). 거두면 quring 이 쥔 것을 지운다. 연결의 수명은 그 서버의 것이라 배포의 기간이
 * 걸리지 않는다(BND-A2).
 */
@Component
class McpAllowances implements AllowanceSource {

    private final McpServers servers;
    private final McpOAuthService grants;
    private final PersonalMcpServers personal;

    McpAllowances(McpServers servers, McpOAuthService grants, PersonalMcpServers personal) {
        this.servers = servers;
        this.grants = grants;
        this.personal = personal;
    }

    @Override
    public String kind() {
        return "mcp-server";
    }

    @Override
    public List<Allowance> of(String person, boolean own) {
        List<Allowance> out = new ArrayList<>();
        for (McpServer s : consented()) {
            grants.connection(person, s.url()).ifPresent(c -> out.add(new Allowance(s.name(), s.name(), null,
                    own && c.account() != null ? Words.say("card.allowance.as", "account", c.account()) : null, null)));
        }
        servers.listMyCredentials(person).forEach(c -> out.add(new Allowance(c.serverName(), c.serverName(), null,
                own ? Words.say("card.allowance.key") : null, Instant.parse(c.updatedAt()))));
        personal.list(person).forEach(s -> out.add(new Allowance(s.name(), s.name(), null, own
                ? Words.say("card.allowance.mine", "address", s.address()) : Words.say("card.allowance.theirs"), s.updatedAt())));
        return out;
    }

    @Override
    public boolean withdraw(String actor, String person, String id) {
        if (id != null && id.startsWith(PersonalServers.PREFIX)) {
            return personal.remove(actor, person, id);
        }
        Optional<McpServer> server = consented().stream().filter(s -> s.name().equals(id)).findFirst();
        boolean disconnected = server.isPresent() && grants.disconnect(actor, person, server.get().url());
        return servers.deleteCredential(actor, person, id) || disconnected;
    }

    private List<McpServer> consented() {
        return servers.attachable().stream().filter(s -> s.authMode() == McpAuthMode.OAUTH && !s.quringIssued()).toList();
    }
}
