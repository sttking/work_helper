package com.daquv.quviagent.mcpregistry;

import java.util.List;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.permission.Permission;
import com.daquv.quviagent.permission.PermissionSource;

/** MCP Server 등록부가 선언하는 권한. */
@Component
public class McpServerPermissions implements PermissionSource {

    public static final String MCP_SERVER_REGISTER = "quring.mcp-server.register";

    @Override
    public List<Permission> declared() {
        return List.of(new Permission(MCP_SERVER_REGISTER, "Register an outside MCP Server, only at an address the"
                + " deployment allows."));
    }
}
