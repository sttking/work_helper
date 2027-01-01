package com.daquv.quviagent.session;

import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.Supplier;

import com.daquv.quviagent.adapter.SessionTools;
import com.daquv.quviagent.adapter.ToolChoice;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.runtime.tool.ToolHandler;

/** 사람이 연 모든 대화의 턴에 {@code OpenAccountCard} 를 낸다 — 다른 {@link SessionService.SessionToolset} 의 것에 더한다. */
final class AccountCardTools implements SessionService.SessionToolset {

    private final SessionService.SessionToolset others;
    private final Predicate<String> noUpdates;

    /** @param noUpdates 업데이트 내역이 꺼진 사람 */
    AccountCardTools(SessionService.SessionToolset others, Predicate<String> noUpdates) {
        this.others = others;
        this.noUpdates = noUpdates;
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
                all.add(OpenAccountCardTool.definition());
                return all;
            }

            @Override
            public List<ToolHandler> handlers(Supplier<Set<String>> offered, ToolGate gate) {
                List<ToolHandler> all = new ArrayList<>(rest == null ? List.of() : rest.handlers(offered, gate));
                all.add(new OpenAccountCardTool(() -> noUpdates.test(person)));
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
