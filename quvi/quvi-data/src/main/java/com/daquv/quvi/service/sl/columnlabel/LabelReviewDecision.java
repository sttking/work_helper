package com.daquv.quvi.service.sl.columnlabel;

import java.util.List;
import java.util.Map;

import com.daquv.quvi.agent.common.prompt.PromptTemplate;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.service.decision.DecisionNodeSpec;
import com.daquv.quvi.service.decision.DecisionQuestionType;
import com.daquv.quvi.service.agent.StandardStep;
import com.daquv.quvi.util.Hashes;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * LABEL_REVIEW 를 Decision Node 로 — column 하나마다 그대로 저장 / 고쳐서 저장 / 보류 중 하나를 고른다. node 의 prompt 를 그대로
 * 그리고 끝에 그 column 하나만 묻는 끝맺음을 붙인다. 글자 배정은 고정이다 — Decision Head 는 이 배정으로 배우고 이 배정으로 쓰인다.
 *
 * <p>판정 입력 칸: {@code column}·{@code label}(그 turn 의 label)·{@code columns}(prompt 의 column 목록 그대로)·{@code question}·
 * {@code sql}·{@code semanticReferences}.
 */
public final class LabelReviewDecision implements DecisionNodeSpec {

    public static final String ASIS = "asis";
    public static final String REWORD = "reword";
    public static final String HOLD = "hold";

    public static final LabelReviewDecision SPEC = new LabelReviewDecision();

    private static final List<String> LABELS = List.of("A", "B", "C");
    private static final List<String> MEANINGS = List.of(ASIS, REWORD, HOLD);
    private static final Map<String, String> MEANING_TEXT = Map.of(
            ASIS, "save the turn's label as it is",
            REWORD, "save it with the words that hold only for this question taken out",
            HOLD, "hold (save nothing)");
    private static final List<String> FIELDS = List.of("column", "label", "columns", "question", "sql",
            "semanticReferences");

    private LabelReviewDecision() {
    }

    @Override
    public NodeType nodeType() {
        return NodeType.LABEL_REVIEW;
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
        String column = input.path("column").asText("").trim();
        if (column.isEmpty()) {
            throw new IllegalArgumentException("column 이 비었습니다");
        }
        return column;
    }

    @Override
    public ObjectNode normalize(ObjectNode input) {
        ObjectNode out = JsonMappers.DEFAULT.createObjectNode();
        for (String f : FIELDS) {
            out.put(f, input.path(f).asText(""));
        }
        itemName(out);
        if (out.path("columns").asText().isBlank()) {
            // 직접 넣은 예제는 column 목록을 따로 쓰지 않아도 된다 — 그 column 한 줄이 목록이다
            out.put("columns", columnLine(out.path("column").asText(), out.path("label").asText(), null));
        }
        return out;
    }

    @Override
    public Prompt render(StandardStep step, ObjectNode input) {
        PromptTemplate template = template(step, input);
        return new Prompt(template.getSystemPrompt(),
                template.getUserPrompt() + answerSlot(input.path("column").asText("")));
    }

    // head 의 prompt 와 Provider Decision 의 공유 입력이 같은 글에서 나온다 — 두 backend 를 같은 예제로 견줄 수 있게
    private static PromptTemplate template(StandardStep step, ObjectNode input) {
        LabelReviewPromptBuilder builder = new LabelReviewPromptBuilder();
        builder.setNodePromptContent(step.userPromptContent());
        builder.setSystemPromptContent(step.systemPromptContent());
        return builder.build(input.path("columns").asText(""), input.path("question").asText(""),
                input.path("sql").asText(""), input.path("semanticReferences").asText(""));
    }

    @Override
    public String promptHash(StandardStep step) {
        // 끝맺음 글도 지문에 든다 — 그 글을 고치면 head 가 배운 답 자리가 달라진다
        return Hashes.sha256Hex(nullToEmpty(step.systemPromptContent()) + "\n--\n"
                + nullToEmpty(step.userPromptContent()) + "\n--\n" + answerSlot("{column}"));
    }

    static String answerSlot(String column) {
        StringBuilder sb = new StringBuilder("\n\n## Answer\nFor the column `").append(column)
                .append("` only, answer with one letter and nothing else:");
        for (int k = 0; k < LABELS.size(); k++) {
            sb.append("\n").append(LABELS.get(k)).append(" = ").append(MEANING_TEXT.get(MEANINGS.get(k)));
        }
        return sb.toString();
    }

    static String columnLine(String column, String label, String displayType) {
        return "- column: " + column + ", label from this turn: " + label + ", type: "
                + (displayType == null || displayType.isBlank() ? "-" : displayType);
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }
}
