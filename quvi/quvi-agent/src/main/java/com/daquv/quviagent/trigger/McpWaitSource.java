package com.daquv.quviagent.trigger;

import com.daquv.quviagent.mcp.McpToolSpec;
import com.daquv.quviagent.session.WaitSource;
import com.fasterxml.jackson.databind.JsonNode;

/** {@link SourceServers} 로 읽는 {@link WaitSource}. */
final class McpWaitSource implements WaitSource {

    private final SourceServers servers;

    McpWaitSource(SourceServers servers) {
        this.servers = servers;
    }

    @Override
    public void check(String person, String server, String tool) {
        try {
            McpToolSpec found = servers.tools(person, server).stream().filter(t -> t.name().equals(tool)).findFirst()
                    .orElseThrow(() -> new Unread("the MCP Server " + server + " lists no tool " + tool));
            // 트리거와 달리 사람이 카드로 확인한 적이 없다 — 밝히지 않은 도구도 읽기로 치지 않는다.
            if (!Boolean.TRUE.equals(found.readOnly())) {
                throw new Unread("the tool " + tool + " does not say that it only reads (readOnlyHint true)");
            }
        } catch (SourceServers.Unreadable e) {
            throw new Unread(e.getMessage());
        }
    }

    @Override
    public JsonNode read(String person, Long universeId, String server, String tool, String arguments) {
        try {
            return servers.call(person, universeId, new McpSettings(server, null, tool, arguments, null, null, null, null),
                    null);
        } catch (SourceServers.Unreadable e) {
            throw new Unread(e.getMessage());
        }
    }
}
