package com.daquv.quvi.agent.common.tool;

import com.daquv.quvi.service.tool.ToolHandler;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.common.AgentDomainState;
import com.daquv.quvi.exception.agent.UserActionRequiredException;
import com.daquv.quvi.service.mcp.McpToolClient;
import com.daquv.quvi.service.mcp.McpToolService;
import com.daquv.quvi.service.mcp.oauth.McpConsentRequiredException;
import com.daquv.quvi.util.CancelScope;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.util.Map;

/**
 * 외부 MCP 도구를 실행하는 generic tool handler. native 핸들러들과 동일한
 * {@link ToolHandler} 계약을 만족하므로 {@code AbstractToolCallingNode} 는
 * 도구가 native 인지 MCP 인지 구분하지 못한다 — 발견된 MCP 도구는 그저 "또 하나의 handler".
 *
 * <p>{@code S} 제네릭이라 nl2sql / quvibot / report 한 클래스로 전부 커버한다. read-only
 * 경로는 domain state 를 건드리지 않는다. preview-confirm 게이트·argument provenance binding 은 write 도구용으로
 * 여전히 미구현.
 *
 * <p>{@code canHandle} 은 registry 등록(namespaced) 도구만 true 라 native 이름과 겹치지
 * 않는다. 추가로 {@code AbstractToolCallingNode} 의 activeToolNames 검증이 node toolDefinitions
 * 밖 호출을 이미 차단하므로, 이 핸들러는 핸들러 리스트 맨 끝에 두어도 안전하다.
 */
@Slf4j
@RequiredArgsConstructor
public class McpToolHandler<S extends AgentDomainState> implements ToolHandler<S> {

    private final McpToolService mcpToolService;

    @Override
    public boolean canHandle(String toolName) {
        return mcpToolService.contains(toolName);
    }

    @Override
    public String execute(S state, String toolName, Map<String, Object> arguments) {
        // 중지는 나가 있는 호출을 그 자리에서 끊는다 — 응답 대기는 인터럽트로 깨어난다. 플래그만으로는 응답이나
        // 응답 시간 상한이 올 때까지 이 스레드를 문다. hook 은 인터럽트만 건다(취소를 부른 스레드를 막지 않는다).
        CancelScope turnCancel = state.agentContext().getCancelScope();
        Thread caller = Thread.currentThread();
        CancelScope.Registration onCancel = turnCancel == null ? null : turnCancel.onCancel(caller::interrupt);
        try {
            // 진입 boundary 에서 set 된 인증된 실제 행위자(resource owner)로서 호출. state.getUserId() 는 설정을
            // 푸는 신원이지 인증된 호출자가 아니라 MCP 인증에 쓰면 다른 사용자의 토큰으로 호출된다.
            // actingUserId 가 비면 OAUTH 도구는 McpToolService 하위 credential provider 에서 fail-closed.
            String result = mcpToolService.callTool(
                    toolName, arguments, state.getActingUserId());
            return ToolResponse.success(result);
        } catch (McpConsentRequiredException e) {
            // 계정 연결 없음은 "도구 실패"가 아니라 사용자 행동 요구다 — 어떤 후속 tool call 로도 복구되지
            // 않으므로 tool-result 로 돌려주지 않고 턴을 끝낸다. 안내 링크를 tool-result 로만 주면 모델이
            // 그걸 무시하고 남은 경로로 답을 지어낸다 (예: 캘린더를 못 읽은 채 "일정 없음").
            // errorAnswer 를 채워야 executor 가 CompletionException 메시지 대신 이 문구를 finalAnswer 로 낸다.
            log.warn("MCP consent 필요 — 턴 종료: tool={}", toolName);
            // 시도됐고 정책이 막았다 — 기록해야 검증 대상이 된다. 예외로 나가는 경로라 여기서
            // 남기지 않으면 이 시도는 어떤 기록에도 남지 않는다.
            state.addRefusedToolCall(ToolCallJson.of(toolName, arguments), ToolResponse.CONSENT_REQUIRED);
            state.setErrorAnswer(e.getMessage());
            throw new UserActionRequiredException(e.getMessage(), e);
        } catch (McpToolClient.McpClientException e) {
            log.warn("MCP tool 실행 실패: tool={}, error={}", toolName, e.getMessage());
            return ToolResponse.error(ToolResponse.MCP_TOOL_ERROR, e.getMessage());
        } finally {
            if (onCancel != null) {
                onCancel.close();
                // 이 스레드는 풀로 돌아간다 — 중지가 남긴 인터럽트를 지우지 않으면 다음 작업이 엉뚱한 자리에서 맞는다.
                if (turnCancel.isCancelled()) {
                    Thread.interrupted();
                }
            }
        }
    }
}
