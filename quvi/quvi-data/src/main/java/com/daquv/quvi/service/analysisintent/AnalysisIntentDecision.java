package com.daquv.quvi.service.analysisintent;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Locale;

import com.daquv.quvi.agent.common.prompt.PromptTemplate;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.dto.tool.ConversationMessage;
import com.daquv.quvi.service.decision.DecisionHistory;
import com.daquv.quvi.service.decision.DecisionNodeSpec;
import com.daquv.quvi.service.decision.DecisionQuestionType;
import com.daquv.quvi.service.agent.StandardStep;
import com.daquv.quvi.util.Hashes;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * ANALYSIS_INTENT 를 Decision Node 로 — 끝난 질문 하나가 어떤 분석을 묻는지, 분석이 아니면 아님을 고른다. turn 마다 판정 대상은 그
 * 질문 하나다. 글자 배정은 고정이다 — Decision Head 는 이 배정으로 배우고 이 배정으로 쓰인다.
 *
 * <p>판정 입력 칸: {@code question}(그 turn 의 질문)·{@code earlierQuestions}(같은 대화의 앞선 질문, prompt 에 실리는 모양 그대로)·
 * {@code earlierAnswer}(바로 앞 turn 의 답 끝부분). Decision Head 의 prompt({@link #render})는 뒤의 둘을 읽지 않는다 — 앞 질문은
 * 앞 turn 들의 교환으로 온다. 글로 받는 것은 생성과 Provider Decision 뿐이다.
 */
public final class AnalysisIntentDecision implements DecisionNodeSpec {

    public static final String NOT_ANALYSIS = "not_analysis";
    public static final String ANALYSIS = "analysis";

    /** turn 마다 하나뿐인 판정 대상의 이름 — Training Set 이 같은 turn 을 두 번 가져오지 않게 하는 열쇠다. */
    static final String ITEM = "question";

    public static final AnalysisIntentDecision SPEC = new AnalysisIntentDecision();

    private static final List<String> LABELS = List.of("A", "B");
    private static final List<String> MEANINGS = List.of(NOT_ANALYSIS, ANALYSIS);
    private static final Map<String, String> MEANING_TEXT = Map.of(
            NOT_ANALYSIS, "not an analysis: it asks for values, a list or a lookup that the returned rows answer as they are, without asking to compare them",
            ANALYSIS, "an analysis: it asks for more than reading the result — why something changed, what a difference means or how"
                    + " groups, periods or items compare (even when the rows side by side answer it), how something moves over time,"
                    + " or whether a change made a difference");
    private static final List<String> FIELDS = List.of("question", "earlierQuestions", "earlierAnswer");


    // prompt 의 모양 — 앞 질문을 글로 엮던 때(앞 turn 의 교환을 잇기 전)에 배운 head 는 이 모양의 prompt 를 본 적이 없다
    private static final String PROMPT_SHAPE = "conversation";

    private AnalysisIntentDecision() {
    }

    /**
     * 필터 값이 받는 판정의 뜻 — 선택지의 뜻과 같다.
     *
     * @return 모르는 값이면 빈 값
     */
    public static Optional<List<String>> meaningsFor(String filter) {
        if (filter == null || filter.isBlank()) {
            return Optional.empty();
        }
        String value = filter.trim().toLowerCase(Locale.ROOT);
        return MEANINGS.contains(value) ? Optional.of(List.of(value)) : Optional.empty();
    }

    /** 필터가 받는 값 전부 — 모르는 값을 거절할 때 알린다. */
    public static List<String> filterValues() {
        return MEANINGS;
    }

    /**
     * 앞 교환 하나에서 읽은 것.
     *
     * @param question   그 교환의 질문. 보낸 user 메시지에서 질문 칸을 찾지 못하면 null
     * @param answer     그때 Decision Head 가 고른 선택지의 뜻. 모르는 글자면 null
     * @param workflowId 그 교환을 보낸 turn. 모르면 null
     */
    public record Exchange(String question, String answer, String workflowId) {
    }

    /**
     * {@code earlier}(user·assistant 가 번갈아)에서 교환을 오래된 것부터 읽는다. 교환의 turn 은 그 user 메시지를 보낸 turn 이다. 질문은 그 교환이 head 에 보낸 글의 질문 칸에서 뽑는다.
     * 저장된 교환은 보낸 그대로라, 노드 prompt 의 머리글이 달라졌거나 고쳐진 교환은 질문을 읽지 못해 null 이 된다.
     */
    public static List<Exchange> exchangesIn(List<DecisionHistory.Sourced> earlier) {
        List<Exchange> out = new ArrayList<>();
        for (int i = 0; i + 1 < earlier.size(); ) {
            ConversationMessage user = earlier.get(i).message();
            ConversationMessage answer = earlier.get(i + 1).message();
            if (!"user".equals(user.getRole()) || !"assistant".equals(answer.getRole())) {
                i++;
                continue;
            }
            int letter = LABELS.indexOf(answer.getContent() == null ? "" : answer.getContent().trim());
            out.add(new Exchange(questionIn(user.getContent()), letter < 0 ? null : MEANINGS.get(letter),
                    earlier.get(i).workflowId()));
            i += 2;
        }
        return out;
    }

    private static final String QUESTION_HEADING = "\n## Question\n";
    private static final String ANSWER_HEADING = "\n\n## Answer\n";

    private static String questionIn(String sent) {
        if (sent == null) {
            return null;
        }
        int from = sent.indexOf(QUESTION_HEADING);
        int to = sent.lastIndexOf(ANSWER_HEADING);
        if (from < 0 || to < from) {
            return null;
        }
        String question = sent.substring(from + QUESTION_HEADING.length(), to).trim();
        return question.isEmpty() ? null : question;
    }

    @Override
    public NodeType nodeType() {
        return NodeType.ANALYSIS_INTENT;
    }

    @Override
    public DecisionQuestionType questionType() {
        return DecisionQuestionType.CHOICE;
    }

    @Override
    public List<String> labels() {
        return LABELS;
    }

    @Override
    public List<String> meanings() {
        return MEANINGS;
    }

    @Override
    public List<String> inputFields() {
        return FIELDS;
    }

    @Override
    public String itemName(ObjectNode input) {
        if (input.path("question").asText("").isBlank()) {
            throw new IllegalArgumentException("question 이 비었습니다");
        }
        return ITEM;
    }

    @Override
    public ObjectNode normalize(ObjectNode input) {
        ObjectNode out = JsonMappers.DEFAULT.createObjectNode();
        for (String f : FIELDS) {
            out.put(f, input.path(f).asText("").trim());
        }
        itemName(out);
        return out;
    }

    @Override
    public Prompt render(StandardStep step, ObjectNode input) {
        // 생성이 판정한 turn 과 사람이 쓴 예제는 앞 질문을 글로 갖는다 — 그대로 그리면 Training Run 이 head 가 판정할 때 본 적 없는
        // prompt 로 head 를 배운다
        PromptTemplate template = template(step, input.path("question").asText(""), "", "");
        return new Prompt(template.getSystemPrompt(), template.getUserPrompt() + answerSlot());
    }

    // head 의 prompt 와 Provider Decision 의 공유 입력이 같은 글에서 나온다 — 두 backend 를 같은 예제로 견줄 수 있게
    private static PromptTemplate template(StandardStep step, String question, String earlierQuestions,
                                           String earlierAnswer) {
        AnalysisIntentPromptBuilder builder = new AnalysisIntentPromptBuilder();
        builder.setNodePromptContent(step.userPromptContent());
        builder.setSystemPromptContent(step.systemPromptContent());
        return builder.build(question, earlierQuestions, earlierAnswer);
    }

    @Override
    public String promptHash(StandardStep step) {
        // 끝맺음 글도 지문에 든다 — 그 글을 고치면 head 가 배운 답 자리가 달라진다
        return Hashes.sha256Hex(nullToEmpty(step.systemPromptContent()) + "\n--\n"
                + nullToEmpty(step.userPromptContent()) + "\n--\n" + answerSlot() + "\n--\n" + PROMPT_SHAPE);
    }

    // 사람이 고를 때 노드의 판정이 보이면 그쪽으로 끌려간다 — 의도의 경계가 사람에게도 애매해서다
    @Override
    public boolean showsReferenceBeforeAnswer() {
        return false;
    }

    static String answerSlot() {
        StringBuilder sb = new StringBuilder("\n\n## Answer\nFor the question under Question, answer with one letter and nothing else:");
        for (int k = 0; k < LABELS.size(); k++) {
            sb.append("\n").append(LABELS.get(k)).append(" = ").append(MEANING_TEXT.get(MEANINGS.get(k)));
        }
        return sb.toString();
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }
}
