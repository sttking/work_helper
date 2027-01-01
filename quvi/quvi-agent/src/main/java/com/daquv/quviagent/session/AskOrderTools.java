package com.daquv.quviagent.session;

import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

import com.daquv.quviagent.adapter.SessionTools;
import com.daquv.quviagent.adapter.ToolChoice;
import com.daquv.quviagent.askorder.AskOrders;
import com.daquv.quviagent.askorder.Asks;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.runtime.tool.ToolHandler;

import lombok.extern.slf4j.Slf4j;

/**
 * 쓸 수 있는 Ask Order 가 있는 대화의 턴에 {@code AskInOrder} 를 낸다 — 다른 {@link SessionService.SessionToolset} 의 것에 더한다.
 */
@Slf4j
final class AskOrderTools implements SessionService.SessionToolset {

    private final SessionService.SessionToolset others;
    private final AskOrders orders;
    private final Asks asks;
    // 카드와 기다림은 이 도구함보다 나중에 선다.
    private final Supplier<AskCards> cards;
    private final Supplier<SessionWaits> waits;
    private final SessionService sessions;

    AskOrderTools(SessionService.SessionToolset others, AskOrders orders, Asks asks, Supplier<AskCards> cards,
                  Supplier<SessionWaits> waits, SessionService sessions) {
        this.others = others;
        this.orders = orders;
        this.asks = asks;
        this.cards = cards;
        this.waits = waits;
        this.sessions = sessions;
    }

    @Override
    public SessionTools.Offer offer(String sessionId, String person, ZoneId zone) {
        SessionTools.Offer rest = others.offer(sessionId, person, zone);
        if (person == null || !usable(sessionId, person)) {
            return rest;
        }
        return new SessionTools.Offer() {
            @Override
            public List<ToolDefinition> definitions() {
                List<ToolDefinition> all = new ArrayList<>(rest == null ? List.of() : rest.definitions());
                all.add(AskInOrderTool.definition());
                return all;
            }

            @Override
            public List<ToolHandler> handlers(Supplier<Set<String>> offered, ToolGate gate) {
                List<ToolHandler> all = new ArrayList<>(rest == null ? List.of() : rest.handlers(offered, gate));
                all.add(new AskInOrderTool(orders, asks, cards.get(), waits.get(), sessionId, person,
                        sessions.universe(sessionId), zone));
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

    private boolean usable(String sessionId, String person) {
        try {
            return !orders.usable(person, sessions.universe(sessionId)).isEmpty();
        } catch (RuntimeException e) {
            log.warn("[ask] Ask Order 를 읽지 못해 묻는 도구 없이 턴을 연다: {}", e.toString());
            return false;
        }
    }

    @Override
    public ToolChoice toolsOnly(String sessionId) {
        return others.toolsOnly(sessionId);
    }
}
