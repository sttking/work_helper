package com.daquv.quviagent.toolscreen;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.mcp.McpToolSpec;
import com.daquv.quviagent.mcpregistry.McpServerPermissions;
import com.daquv.quviagent.permission.Permissions;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.runtime.tool.CardToolHandler;
import com.daquv.quviagent.runtime.tool.SaveToolResultTool;
import com.daquv.quviagent.runtime.tool.ToolImages;
import com.daquv.quviagent.runtime.tool.ToolScreenHandler;
import com.daquv.quviagent.workspace.Workspace;

import lombok.extern.slf4j.Slf4j;

/** 자체 루프의 한 턴에 Tool Screen 이 붙은 도구의 실행기를 세우는 곳. */
@Slf4j
@Component
public class TurnToolScreens {

    private final ToolScreenStore screens;
    private final ToolResultStore results;
    private final Permissions permissions;

    TurnToolScreens(ToolScreenStore screens, ToolResultStore results, Permissions permissions) {
        this.permissions = permissions;
        this.screens = screens;
        this.results = results;
    }

    /**
     * @param offered    이 턴이 내놓은 MCP 도구
     * @param onlyServer 붙은 서버가 하나일 때 그 이름 — 그때 {@link ToolGate#toolServers} 는 비어 있다. 아니면 null
     * @return 이 턴의 도구에 붙은 것이 없으면 null
     */
    public ToolScreenHandler handler(ToolGate gate, String sessionId, String person, List<McpToolSpec> offered,
                                     String onlyServer, ToolImages images) {
        if (sessionId == null || person == null || offered.isEmpty()) {
            return null;
        }
        Set<ToolScreenHandler.Target> drawn = new HashSet<>();
        try {
            screens.attached().forEach(a -> drawn.add(new ToolScreenHandler.Target(a.server(), a.tool())));
        } catch (RuntimeException e) {
            // 화면은 결과를 보이는 모습일 뿐이다 — 읽지 못한 턴은 붙지 않은 것으로 간다.
            log.warn("the attached Tool Screens could not be read: {}", e.toString());
            return null;
        }
        if (drawn.isEmpty()) {
            return null;
        }
        Map<String, ToolScreenHandler.Target> attached = targets(gate, offered, onlyServer);
        attached.values().retainAll(drawn);
        return attached.isEmpty() ? null : new ToolScreenHandler(gate, results, sessionId, person, attached,
                CardToolHandler.screens(offered), images);
    }

    /** 이 사람이 Tool Screen 을 만들 수 있는가 — 만들 결과를 두는 도구가 서는 조건이다. */
    public boolean makes(String person) {
        return person != null && permissions.holds(person, McpServerPermissions.MCP_SERVER_REGISTER);
    }

    /** 결과를 파일로 두는 도구 — {@link #makes} 인 사람의 턴에만. */
    public SaveToolResultTool saver(ToolGate gate, String sessionId, List<McpToolSpec> offered, String onlyServer,
                                    Workspace files, String userId) {
        return new SaveToolResultTool(gate, targets(gate, offered, onlyServer), files, userId, sessionId);
    }

    private static Map<String, ToolScreenHandler.Target> targets(ToolGate gate, List<McpToolSpec> offered,
                                                                 String onlyServer) {
        Map<String, String> servers = gate.toolServers();
        Map<String, ToolScreenHandler.Target> targets = new HashMap<>();
        for (McpToolSpec spec : offered) {
            String server = servers.getOrDefault(spec.name(), servers.isEmpty() ? onlyServer : null);
            if (server != null) {
                targets.put(spec.name(), new ToolScreenHandler.Target(server, gate.ownToolName(spec.name())));
            }
        }
        return targets;
    }
}
