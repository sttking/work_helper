package com.daquv.quviagent.session;

import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.adapter.SessionTools;
import com.daquv.quviagent.adapter.ToolChoice;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.runtime.tool.ToolHandler;

/** 사람이 연 모든 대화의 턴에 {@code SendRoomMessage} 와 {@code EditRoom} 을 낸다 — 다른 {@link SessionService.SessionToolset} 의 것에 더한다. */
final class RoomMessageTools implements SessionService.SessionToolset {

    private final SessionService.SessionToolset others;
    private final RoomService rooms;
    private final SessionService sessions;
    private final Accounts accounts;

    RoomMessageTools(SessionService.SessionToolset others, RoomService rooms, SessionService sessions,
                     Accounts accounts) {
        this.others = others;
        this.rooms = rooms;
        this.sessions = sessions;
        this.accounts = accounts;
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
                all.add(SendRoomMessageTool.definition());
                all.add(EditRoomTool.definition());
                return all;
            }

            @Override
            public List<ToolHandler> handlers(Supplier<Set<String>> offered, ToolGate gate) {
                List<ToolHandler> all = new ArrayList<>(rest == null ? List.of() : rest.handlers(offered, gate));
                all.add(new SendRoomMessageTool(rooms, sessions, accounts, gate, sessionId, person));
                all.add(new EditRoomTool(rooms, sessions, accounts, gate, person));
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
