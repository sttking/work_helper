package com.daquv.quviagent.session;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import com.daquv.quviagent.adapter.UserQuestion;
import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.ToolHandler;
import com.daquv.quviagent.runtime.tool.ToolResponse;
import com.daquv.quviagent.store.SessionStore;

/**
 * 이 대화에 열려 있는 질문 카드에, 사람이 어느 카드인지 짚어 말한 답을 적는다. 확인을 받지 않는다 — 바뀌는 것은 그 카드뿐이고 카드에
 * 에이전트가 적었다는 표가 남는다. 쓰기 확인과 다른 대화의 카드에는 닿지 않는다.
 */
final class AnswerCardTool implements ToolHandler {

    static final String NAME = "AnswerCard";
    private static final int ANSWERS_MAX = 4;
    private static final int ANSWER_CHARS = 4_000;

    private final SessionStore store;
    private final String sessionId;
    private final String person;
    private final SubSessionMessages messages;

    AnswerCardTool(SessionStore store, String sessionId, String person, SubSessionMessages messages) {
        this.store = store;
        this.sessionId = sessionId;
        this.person = person;
        this.messages = messages;
    }

    static ToolDefinition definition() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("card", Map.of("type", "string", "description", "The card's number, as the person sees it on the card. "
                + "Leave it out to list the open question cards of this conversation"));
        properties.put("answers", Map.of("type", "array", "minItems", 1, "maxItems", ANSWERS_MAX, "items",
                Map.of("type", "string", "maxLength", ANSWER_CHARS), "description", "The person's answer to each question on "
                        + "the card, in the card's order. When they chose an option, its label exactly"));
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", properties);
        return ToolDefinition.builder().name(NAME)
                .description("Writes the answer the person gave in words on an open question card of this conversation, so that "
                        + "the card no longer waits. What the person writes in the chat never answers a card by itself. Use this "
                        + "only when they plainly said which card or question they mean and what they answer — its number, its "
                        + "subject, or \"as recommended\" for one card. When they say that a question no longer matters, answer "
                        + "it with that. When it is unclear which card they mean, or whether they mean a card at all, "
                        + "leave every card as it is and ask them once. Never decide for the person. Then go on with the answer "
                        + "in this turn: it does not come again as a message. Write confirmations are not question cards: only "
                        + "the person approves them, with the button")
                .parameters(schema).build();
    }

    @Override
    public boolean canHandle(String toolName) {
        return NAME.equals(toolName);
    }

    @Override
    public String execute(WorkflowControl control, String toolCallId, String toolName, Map<String, Object> arguments) {
        Map<String, Object> given = arguments == null ? Map.of() : arguments;
        List<Entry.Question> open = open(store, sessionId, person);
        Object card = given.get("card");
        if (card == null || card.toString().isBlank()) {
            return ToolResponse.success(Map.of("cards", open.stream().map(AnswerCardTool::shown).toList()));
        }
        String no = card.toString().strip();
        Entry.Question question = open.stream().filter(q -> no.equals(nameOf(q))).findFirst().orElse(null);
        if (question == null) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "No open question card of this conversation has the number "
                    + no + ": it was answered already, it is a write confirmation, which only the person approves on its card, or "
                    + "it is the card of another session. Nothing was written.");
        }
        List<String> answers = answers(given.get("answers"));
        int asked = Math.max(1, question.questions().size());
        if (answers.size() != asked) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "This card asks " + asked + " question(s); give one answer "
                    + "for each, in order. When the person answered only some of them, leave the card open. Nothing was written.");
        }
        String text = asked == 1 ? answers.get(0) : IntStream.range(0, asked)
                .mapToObj(i -> question.questions().get(i).question() + ": " + answers.get(i)).collect(Collectors.joining("\n"));
        if (!store.closeQuestion(sessionId, person, question.id(), messages.answered(text))) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, "The person answered this card just now; that answer "
                    + "comes to you as their message. Nothing was written.");
        }
        return ToolResponse.success(Map.of("card", no, "answered", text));
    }

    /** 그 사람의 답을 기다리는 이 대화의 질문 — 사람이 대화에 한 말로 답할 수 있는 것. */
    static List<Entry.Question> open(SessionStore store, String sessionId, String person) {
        return store.openQuestions(sessionId, person).stream().map(SessionStore.OpenQuestion::question).toList();
    }

    /** 카드를 짚는 이름 — 번호를 두기 전에 선 카드는 번호가 없어 id 로 짚는다. */
    static String nameOf(Entry.Question question) {
        return question.no() == null ? question.id() : question.no();
    }

    private static Map<String, Object> shown(Entry.Question question) {
        Map<String, Object> card = new LinkedHashMap<>();
        card.put("card", nameOf(question));
        card.put("questions", question.questions().isEmpty() ? List.of(Map.of("question", question.prompt()))
                : question.questions().stream().map(q -> Map.of("question", q.question(), "options",
                        q.options().stream().map(UserQuestion.Option::label).toList())).toList());
        return card;
    }

    private static List<String> answers(Object given) {
        List<String> answers = new ArrayList<>();
        if (given instanceof List<?> list) {
            for (Object one : list) {
                if (one != null && !one.toString().isBlank()) {
                    answers.add(one.toString().strip());
                }
            }
        }
        return answers;
    }
}
