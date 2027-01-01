package com.daquv.quviagent.mcpregistry;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.permission.LivePermissions;
import com.daquv.quviagent.permission.Permission;

/**
 * 등록한 MCP Server 가 알린 scope 를 Permission 으로 낸다 — 빼면 그 줄들이 함께 지워져 선언도 사라진다. 내장 역할은 갖지 않는다:
 * Access Admin 이 Custom Role 로 준 사람만 갖는다.
 */
@Component
class RegisteredServerPermissions implements LivePermissions {

    private final QuringMcpServerScopeRepository scopes;

    RegisteredServerPermissions(QuringMcpServerScopeRepository scopes) {
        this.scopes = scopes;
    }

    @Override
    public List<Permission> declared() {
        return scopes.findAllByOrderByScopeCdAsc().stream().map(s -> permission(s.getServerName(), s.getScopeCd()))
                .sorted(Comparator.comparing(Permission::name)).toList();
    }

    @Override
    public Optional<Permission> find(String name) {
        if (name == null || name.indexOf('.') < 0) {
            return Optional.empty();
        }
        // 이름의 첫 마디가 서버의 등록 이름이다 — 그 서버의 scope 가운데 이 이름이 되는 것을 찾는다.
        String server = name.substring(0, name.indexOf('.'));
        return scopes.findAllByServerNameOrderByScopeCdAsc(server).stream()
                .map(s -> permission(server, s.getScopeCd())).filter(p -> p.name().equals(name)).findFirst();
    }

    private static Permission permission(String server, String scope) {
        return new Permission(ServerScopes.permission(server, scope), "Whatever the registered MCP Server " + server
                + " gates behind its scope " + scope + ", sent to it as part of the token.");
    }
}
