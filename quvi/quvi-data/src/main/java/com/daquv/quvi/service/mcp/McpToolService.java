package com.daquv.quvi.service.mcp;

import com.daquv.quvi.entity.RemoteMcpServer;
import com.daquv.quvi.dto.tool.ToolDefinition;
import com.daquv.quvi.repository.RemoteMcpServerRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * MCP 도구 소비의 단일 진입점(facade). 상위 코드는 registry/client 디테일을 몰라도 된다.
 *
 * <p>여기 오는 이름은 namespaced({@code alias__rawName}) 다. 실제 {@code tools/call} 직전 raw 이름으로
 * 환원해 출처 서버로 라우팅한다 — 그래서 native Tool 이름과 충돌하지 않는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class McpToolService {

    private final McpToolRegistry registry;
    private final McpToolClient client;
    private final RemoteMcpServerRepository serverRepository;

    /** namespaced 이름 → LLM 노출용 정의. 미등록이면 empty. */
    public Optional<ToolDefinition> resolveDefinition(String namespacedName) {
        return registry.get(namespacedName).map(McpToolEntry::definition);
    }

    /** 현재 발견된 모든 MCP 도구 엔트리 (pipeline tool picker 가 native 와 병합 표시). */
    public List<McpToolEntry> listAvailable() {
        return new ArrayList<>(registry.all().values());
    }

    public boolean contains(String namespacedName) {
        return registry.contains(namespacedName);
    }

    /**
     * 도구 실행. 결과 텍스트를 반환 (tool-result 로 LLM 에 전달).
     *
     * <p><b>MCP per-user 신원.</b> OAUTH 모드 도구는 행위자(resource owner)별 grant 를 골라야 한다.
     * {@code actingUserId} 는 진입 boundary 에서 set 된 <b>인증된 실제 행위자</b>로, config tenant(공용
     * Setting 소유자, 예: {@code qv_dev})와 구분된다 — tenant 키로 grant 를 고르면 cross-user 유출이
     * 난다. 파생/폴백 없이 호출자가 실은 행위자({@code state.actingUserId})를 그대로
     * 넘기며, 비면 OAUTH 는 하위 credential provider 가 fail-closed 한다(공용/타인 grant 대체 금지).
     *
     * @param actingUserId 인증된 실제 행위자(resource owner). null/blank 면 OAUTH 도구는 fail-closed.
     * @throws McpToolClient.McpClientException 미등록 도구거나, 서버가 꺼졌거나 지워졌거나 alias 가 바뀌었거나, 호출 실패 시
     */
    public String callTool(String namespacedName, Map<String, Object> arguments, String actingUserId) {
        McpToolEntry entry = registry.get(namespacedName)
                .orElseThrow(() -> new McpToolClient.McpClientException(
                        "미등록 MCP 도구: " + namespacedName));
        // registry 는 꺼짐·연결 변경을 늦게 따라온다(워커 재동기화·발견 시점, 발견이 실패하면 옛 엔트리가 남는다) —
        // 부르는 순간의 저장소 행으로 닫고, 그 행을 그대로 호출 대상으로 쓴다. 엔트리에서는 raw 이름만 취한다.
        RemoteMcpServer current = serverRepository.findById(entry.server().getId()).orElse(null);
        if (current == null || !current.isEnabled()) {
            throw new McpToolClient.McpClientException("꺼진 MCP Server 의 도구라 부를 수 없습니다: " + namespacedName);
        }
        if (!namespacedName.equals(McpToolRegistry.namespacedName(current.getAlias(), entry.rawName()))) {
            throw new McpToolClient.McpClientException(
                    "MCP Server 의 alias 가 바뀌어 옛 이름으로는 부를 수 없습니다: " + namespacedName);
        }
        // null 은 discovery(list/initialize) 신호이므로 tool-call 경로에선 blank 로 눌러 OAUTH fail-closed 를
        // 명확히 한다(무신원 tool-call 이 무인증으로 새어나가지 않게).
        String actor = actingUserId == null ? "" : actingUserId;
        log.debug("MCP tool 호출: {} (server={}, raw={}, actor={})",
                namespacedName, current.getAlias(), entry.rawName(), actor);
        return client.callTool(current, entry.rawName(), arguments, actor);
    }
}
