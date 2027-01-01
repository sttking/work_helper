package com.daquv.quviagent.session;

import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

import com.daquv.quviagent.adapter.SessionTools;
import com.daquv.quviagent.adapter.ToolChoice;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.runtime.tool.ToolHandler;

/** 사람이 연 모든 대화의 턴에 {@code WaitFor} 를 낸다 — 다른 {@link SessionService.SessionToolset} 의 것에 더한다. */
final class WaitTools implements SessionService.SessionToolset {

    private final SessionService.SessionToolset others;
    // 기다림은 턴을 여는 쪽이라 이 도구함보다 나중에 선다.
    private final Supplier<SessionWaits> waits;

    WaitTools(SessionService.SessionToolset others, Supplier<SessionWaits> waits) {
        this.others = others;
        this.waits = waits;
    }

    @Override
    public SessionTools.Offer offer(String sessionId, String person, ZoneId zone) {
        SessionTools.Offer rest = others.offer(sessionId, person, zone);
        if (person == null) {
            return rest;
        }
        return new SessionTools.Offer() {
            @Override
            public List<ToolDefinition> definitions() {
                List<ToolDefinition> all = new ArrayList<>(rest == null ? List.of() : rest.definitions());
                all.add(WaitForTool.definition());
                return all;
            }

            @Override
            public List<ToolHandler> handlers(Supplier<Set<String>> offered, ToolGate gate) {
                List<ToolHandler> all = new ArrayList<>(rest == null ? List.of() : rest.handlers(offered, gate));
                all.add(new WaitForTool(waits.get(), sessionId, person, zone));
                return all;
            }

            @Override
            public String instructions() {
                return rest == null ? "" : rest.instructions();
            }

            @Override
            public String preamble() {
                return rest == null ? "" : rest.preamble();
            }
        };
    }

    @Override
    public ToolChoice toolsOnly(String sessionId) {
        return others.toolsOnly(sessionId);
    }
}
