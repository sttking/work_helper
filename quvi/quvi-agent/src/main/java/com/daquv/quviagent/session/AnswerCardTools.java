package com.daquv.quviagent.session;

import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import com.daquv.quviagent.adapter.SessionTools;
import com.daquv.quviagent.adapter.ToolChoice;
import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.runtime.tool.ToolHandler;
import com.daquv.quviagent.store.SessionStore;

import lombok.extern.slf4j.Slf4j;

/**
 * 모든 대화의 턴에 {@code AnswerCard} 를 내고, 열려 있는 질문 카드가 있으면 말 앞에 그 번호와 질문을 알린다 — 다른
 * {@link SessionService.SessionToolset} 의 것에 더한다.
 */
@Slf4j
final class AnswerCardTools implements SessionService.SessionToolset {

    private static final int CARD_CHARS = 500;
    private static final int CARDS_MAX = 20;

    private final SessionService.SessionToolset others;
    private final SessionStore store;
    private final Function<String, SubSessionMessages> messagesOf;

    AnswerCardTools(SessionService.SessionToolset others, SessionStore store,
                    Function<String, SubSessionMessages> messagesOf) {
        this.others = others;
        this.store = store;
        this.messagesOf = messagesOf;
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
                all.add(AnswerCardTool.definition());
                return all;
            }

            @Override
            public List<ToolHandler> handlers(Supplier<Set<String>> offered, ToolGate gate) {
                List<ToolHandler> all = new ArrayList<>(rest == null ? List.of() : rest.handlers(offered, gate));
                all.add(new AnswerCardTool(store, sessionId, person, messagesOf.apply(person)));
                return all;
            }

            @Override
            public String instructions() {
                return rest == null ? "" : rest.instructions();
            }

            @Override
            public String preamble() {
                return openNow(sessionId, person) + (rest == null ? "" : rest.preamble());
            }
        };
    }

    private String openNow(String sessionId, String person) {
        try {
            List<Entry.Question> open = AnswerCardTool.open(store, sessionId, person);
            if (open.isEmpty()) {
                return "";
            }
            return "[Added by the app, not typed by the person: the question cards you asked in this conversation that are still "
                    + "open. The message below answers none of them unless it plainly names one; then write that answer with "
                    + AnswerCardTool.NAME + ". When it is unclear, leave them and ask once. Do not ask them again otherwise.]\n\n"
                    + open.stream().limit(CARDS_MAX).map(q -> "- card " + AnswerCardTool.nameOf(q) + ": "
                            + TurnTexts.clip(q.prompt(), CARD_CHARS)).collect(Collectors.joining("\n"))
                    + "\n\n[End of what the app added. The message follows.]\n\n";
        } catch (RuntimeException e) {
            log.warn("[answer-card] 열린 질문을 읽지 못해 알리지 않고 턴을 연다: {}", e.toString());
            return "";
        }
    }

    @Override
    public ToolChoice toolsOnly(String sessionId) {
        return others.toolsOnly(sessionId);
    }
}
