package com.daquv.quvi.agent.common.tool;

import java.util.List;
import java.util.function.BiConsumer;

import com.daquv.quvi.dto.tool.ConversationMessage;
import com.daquv.quvi.dto.tool.ToolCall;

/**
 * 대화에 남은 도구 호출과 그 결과를 짝지어 읽는다 — 대화를 증거로 읽는 쪽({@link ToolDeferral}·{@link SkillHandler})이
 * 같은 짝짓기 규칙을 쓰게 한 곳에 둔다.
 */
final class ToolResults {

    private ToolResults() {
    }

    /**
     * 각 호출과 그 결과 본문(null 일 수 있다)을 대화 순서대로 넘긴다. 결과가 없는 호출(대화가 거기서 끊겼거나
     * 다음 메시지가 tool 이 아님)은 넘기지 않는다.
     */
    static void forEachPair(List<ConversationMessage> conversation, BiConsumer<ToolCall, String> action) {
        if (conversation == null) {
            return;
        }
        int n = conversation.size();
        for (int i = 0; i < n; i++) {
            ConversationMessage msg = conversation.get(i);
            if (!"assistant".equals(msg.getRole()) || msg.getToolCalls() == null) {
                continue;
            }
            // tool-call id 가 아니라 위치로 짝짓는다 — id 를 호출마다 주지 않는 provider(Gemini 는 함수 이름을 id 로
            // 쓴다)에서는 같은 도구의 두 호출이 같은 id 라 id 로 짝지으면 앞의 결과가 사라진다.
            List<ToolCall> calls = msg.getToolCalls();
            for (int k = 0; k < calls.size() && i + 1 + k < n; k++) {
                ConversationMessage result = conversation.get(i + 1 + k);
                if (!"tool".equals(result.getRole())) {
                    break;
                }
                action.accept(calls.get(k), result.getContent());
            }
        }
    }
}
