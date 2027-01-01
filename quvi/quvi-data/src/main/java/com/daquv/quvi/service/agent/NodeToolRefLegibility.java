package com.daquv.quvi.service.agent;

import com.daquv.quvi.agent.common.tool.NodeToolHandlers;
import com.daquv.quvi.entity.McpTransport;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.repository.RemoteMcpServerRepository;
import com.daquv.quvi.service.mcp.McpToolService;
import com.daquv.quvi.service.tool.ToolService;
import com.daquv.quvi.service.mcp.McpToolRegistry;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.HashSet;
import java.util.Set;

/**
 * node 에 저장된 도구 이름이 런타임에 실제로 무엇으로 해석되는가, 그리고 안 되면 왜 안 되는가.
 *
 * <p>2026-08 조사에서 한 node 의 저장된 도구 24개 중 21개가 해석에 실패하고 있었는데 화면은 개수만
 * 찍어 정상으로 보였다. 그래서 <b>해석 실패의 이유를 가른다</b> — "서버가 잠깐 죽었다" 와
 * "은퇴했다" 를 같은 표시로 뭉뚱그리면 운영자가 살아 있는 MCP 도구를 지운다.
 *
 * <p>이 판정이 채널 밖(코어)에 있는 이유는 같은 사실을 콘솔과 화면이 함께 말해야 하기 때문이다.
 * 표시 문자열까지 여기 있는 것은 그 문자열이 곧 판정의 이름이어서다 — 채널이 다시 지으면 같은
 * 상태가 자리마다 다른 말로 불린다.
 */
@Service
@RequiredArgsConstructor
public class NodeToolRefLegibility {

    private final ToolService toolService;
    private final McpToolService mcpToolService;
    private final RemoteMcpServerRepository mcpServerRepository;

    /**
     * 그 범위에서 지금 살아 있는 네이티브 도구 이름들.
     *
     * <p>호출자가 화면당 1회 만들어 돌려 쓴다 — 이름마다 조회하면 화면 한 장에 왕복이 수십 번이다.
     */
    public Set<String> activeNativeToolNames(Long versionId) {
        return new HashSet<>(toolService.activeToolNames(versionId));
    }

    public boolean resolvesAtRuntime(String toolName, Set<String> activeNative) {
        return activeNative.contains(toolName)
                || mcpToolService.resolveDefinition(toolName).isPresent();
    }

    /** 해석 실패의 이유를 가른다. */
    public String missingTag(String toolName) {
        if (!toolName.contains(McpToolRegistry.NAMESPACE_SEPARATOR)) return "[MISSING]";
        return aliasRegistered(toolName) ? "[mcp · server not connected]" : "[mcp · no server with this alias]";
    }

    /** 해석 안 되는 이름에 대고 운영자가 취할 조치. 꼬리표는 상태만 말하므로 무엇을 할지는 여기만 안다. */
    public String missingHint(String toolName) {
        if (toolName.contains(McpToolRegistry.NAMESPACE_SEPARATOR)) {
            return aliasRegistered(toolName)
                    ? "MCP server not connected — not retired. Turn it off and it will not attach even when the "
                    + "server returns"
                    : "No MCP server has this alias any more — its alias changed or it was deleted, so this name "
                    + "never resolves again. Turn on the tool under its current name and turn this one off";
        }
        return "Resolves to no tool — silently dropped at run time; safe to turn off";
    }

    // alias 가 바뀌면 node 에 저장된 옛 이름은 서버가 붙어 있어도 해석되지 않는다 — "연결 안 됨" 이라고 하면 운영자는 오지 않을
    // 서버를 기다린다. 해석 실패한 이름에만 묻는다.
    private boolean aliasRegistered(String toolName) {
        return mcpServerRepository.findAll().stream()
                .filter(server -> server.getTransport() != McpTransport.WEBHOOK)
                .anyMatch(server -> toolName.startsWith(McpToolRegistry.namespacedName(server.getAlias(), "")));
    }

    /**
     * 정의는 실리는데 그 node 에 핸들러가 없는 이름. 해석 실패보다 나쁘다 — 모델이 도구를 보고 부르고,
     * 부를 때마다 실패한다.
     */
    public String unhandledTag() {
        return "[not run by this node]";
    }

    public String unhandledHint() {
        return "This node has no code for this tool — the model is shown it but every call fails; turn it off";
    }

    /**
     * 제품이 이 node 에 기본으로 붙이는데 이 node 에는 꺼진 도구. 기본 배선은 node 가 처음 만들어질 때만 걸려, 그 도구가 나오기 전에
     * 만든 node 는 받지 못한다. 고장이 아니다 — 운영자가 일부러 꺼 둔 것일 수도 있다.
     */
    public String unreceivedDefaultTag() {
        return "[product default · off here]";
    }

    public String unreceivedDefaultHint(NodeType nodeType) {
        return "A product default for this node that it does not have — a node created before the tool shipped keeps "
                + "its wiring, or someone turned it off. Turning it on gives it to "
                + (nodeType == NodeType.QUVI_BOT ? "the agent and its MCP surface" : "this node")
                + " once this Branch is merged into main";
    }

    /** 정상이면 빈 문자열, 해석 안 되면 {@link #missingTag}, 그 node 에 핸들러가 없으면 {@link #unhandledTag}. */
    public String tagOf(NodeType nodeType, String toolName, Set<String> activeNative) {
        if (!resolvesAtRuntime(toolName, activeNative)) return missingTag(toolName);
        if (activeNative.contains(toolName) && !NodeToolHandlers.handles(nodeType, toolName)) {
            return unhandledTag();
        }
        return "";
    }
}
