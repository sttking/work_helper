package com.daquv.quviagent.adapter;

import java.time.ZoneId;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.runtime.tool.ToolHandler;

/**
 * 세션을 연 쪽이 그 대화에만 내는 내장 도구 — 모든 대화의 {@code SendRoomMessage} 와 기본 채팅의 {@code ReadSessions}·{@code EditSessions} 다. 자체 루프도 릴레이도 같은 것을 낸다.
 *
 * <p>계약: 서브에이전트에게는 주지 않는다 — 다른 대화를 여는 것은 그 대화 자신의 일이다.
 */
@FunctionalInterface
public interface SessionTools {

    SessionTools NONE = (person, zone) -> null;

    /** @return 이 사람이 연 턴에 낼 것. 낼 것이 없으면 null */
    Offer forTurn(String person, ZoneId zone);

    interface Offer {

        List<ToolDefinition> definitions();

        /**
         * @param offered 이 턴이 모델에게 내놓은 도구의 이름 — 부를 때 읽는다
         * @param gate    이 턴의 문 — 사람의 확인을 거치는 도구가 쓴다
         */
        List<ToolHandler> handlers(Supplier<Set<String>> offered, ToolGate gate);

        /** 이 도구들로 일하는 규칙 — system prompt 의 끝에 붙는다. 없으면 빈 글. */
        String instructions();

        /**
         * 이 턴에만 맞는 것 — 턴을 연 말 앞에 서고 대화의 기록에는 남지 않는다. 턴마다 다른 것을 {@link #instructions} 에 실으면 system
         * prompt 가 바뀌어 Claude Code 세션이 다시 열리고, 그 세션이 뒤에 남긴 일이 끊긴다. 없으면 빈 글.
         */
        String preamble();
    }
}
