package com.daquv.quviagent.mcp;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 서버 하나 — 늘 제 이름 아래 서겠다고 밝힌 도구({@link McpToolSpec#underServerName})를 {@code <등록 이름>__<이름>} 으로 세운다.
 * 겹칠 때만 머리를 붙이면, 다른 quring 의 도구가 이 quring 의 내장 도구와 같은 이름이어서 조용히 빠지거나, 내장 도구가 없는 사람에게는
 * 머리 없이 서서 어느 quring 을 고치는지 알 수 없다.
 *
 * <p>계약: 밝히지 않은 도구와 나머지 읽기는 서버의 것 그대로다.
 */
final class ToolsUnderServerName implements McpClient {

    private final String server;
    private final String host;
    private final McpClient inner;
    private volatile Map<String, String> owned = Map.of();

    ToolsUnderServerName(String server, String host, McpClient inner) {
        this.server = server;
        this.host = host;
        this.inner = inner;
    }

    @Override
    public List<McpToolSpec> listTools() {
        Map<String, String> named = new LinkedHashMap<>();
        List<McpToolSpec> out = inner.listTools().stream().map(spec -> {
            if (!spec.underServerName()) {
                return spec;
            }
            String name = server + McpServerSet.SEPARATOR + spec.name();
            named.put(name, spec.name());
            return spec.named(name);
        }).toList();
        owned = Map.copyOf(named);
        return out;
    }

    // 목록을 아직 읽지 않았거나 이번에 못 읽은 서버에도 지난 목록의 이름으로 부름이 온다 — 그때는 머리를 떼어 보낸다.
    @Override
    public String ownToolName(String exposed) {
        String head = server + McpServerSet.SEPARATOR;
        String own = owned.get(exposed);
        return own != null ? own : owned.isEmpty() && exposed.startsWith(head) ? exposed.substring(head.length()) : exposed;
    }

    @Override
    public ToolSource sourceOf(String exposed) {
        return ownToolName(exposed).equals(exposed) ? null : new ToolSource(server, host);
    }

    @Override
    public Map<String, String> toolServers() {
        return inner.toolServers();
    }

    @Override
    public List<String> attachedServers() {
        return inner.attachedServers();
    }

    @Override
    public McpCallResult call(String toolName, Map<String, Object> arguments, McpAnswer answer) {
        return inner.call(ownToolName(toolName), arguments, answer);
    }

    @Override
    public List<McpPrompt> listPrompts() {
        return inner.listPrompts();
    }

    @Override
    public McpContext readContext() {
        return inner.readContext();
    }

    @Override
    public String readSkill(String uri) {
        return inner.readSkill(uri);
    }

    @Override
    public Resource readResource(String uri) {
        return inner.readResource(uri);
    }

    @Override
    public boolean offersSubscription() {
        return inner.offersSubscription();
    }

    @Override
    public Subscription subscribe(String uri, Updates updates) {
        return inner.subscribe(uri, updates);
    }

    @Override
    public String serverName() {
        return inner.serverName();
    }

    @Override
    public List<McpListFailure> listFailures() {
        return inner.listFailures();
    }

    @Override
    public List<McpConsentRequired> consentPending() {
        return inner.consentPending();
    }

    @Override
    public List<McpPcUnreached> pcUnreached() {
        return inner.pcUnreached();
    }

    @Override
    public void close() {
        inner.close();
    }
}
