package com.daquv.quvi.service.expressionlinking;

import java.util.Comparator;
import java.util.List;

import com.daquv.quvi.agent.common.prompt.PromptTemplate;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.service.decision.DecisionQuestionType;
import com.daquv.quvi.service.decision.PackedLinkingSpec;
import com.daquv.quvi.service.agent.StandardStep;
import com.daquv.quvi.service.sl.DescriptionCitations;
import com.daquv.quvi.service.sl.expr.ExprComments;
import com.daquv.quvi.util.Hashes;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * EXPRESSION_LINKING 를 Decision Node 로 — 고른 Semantic Table 범위의 Expression 전체를 한 prompt 에 나열하고, 끝에 Expression 마다 한
 * 줄씩 답 자리를 두어 그 자리의 hidden state 를 Decision Head 로 예/아니오 채점한다. 생성 경로는 없다: 판정하지 못하면 lexical 검색이
 * 고른다. 줄 배정과 글은 고정이다 — Decision Head 는 이 모양으로 배우고 이 모양으로 쓰인다.
 *
 * <p>Training Example 은 후보 하나의 행이다 — 판정 입력 칸은 {@code question}·{@code expression}(이름)·{@code description}(설명을
 * 한 줄로 접은 것)이고, 같은 {@code sourceWorkflowId} 의 행들이 한 prompt 의 후보 전체다.
 */
public final class ExpressionLinkingDecision implements PackedLinkingSpec {

    public static final String NEEDED = "true";
    public static final String NOT_NEEDED = "false";


    public static final ExpressionLinkingDecision SPEC = new ExpressionLinkingDecision();

    private static final List<String> LABELS = List.of("Y", "N");
    private static final List<String> MEANINGS = List.of(NEEDED, NOT_NEEDED);
    private static final List<String> FIELDS = List.of("question", "expression", "description");
    private static final String DEFAULT_SYSTEM = "You decide which Expressions the SQL answering the user's question"
            + " should use.";
    // 학습한 head 가 읽는 자리를 바꾸는 글 — 고치면 prompt 지문이 달라져 옛 head 가 쉰다
    private static final String SLOT_HEADER = "\n\n## Answer\nFor each Expression listed below, in the order given,"
            + " write one letter after its colon and nothing else:\n"
            + "Y = needed: the SQL that answers the question should use this Expression (answer Y when unsure)\n"
            + "N = not needed\n";

    private ExpressionLinkingDecision() {
    }

    @Override
    public NodeType nodeType() {
        return NodeType.EXPRESSION_LINKING;
    }

    @Override
    public DecisionQuestionType questionType() {
        return DecisionQuestionType.YES_NO;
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
    public String slotHeader() {
        return SLOT_HEADER;
    }

    @Override
    public String itemName(ObjectNode input) {
        String name = input.path("expression").asText("").trim();
        if (name.isEmpty()) {
            throw new IllegalArgumentException("expression 이 비었습니다");
        }
        return name;
    }

    @Override
    public ObjectNode normalize(ObjectNode input) {
        ObjectNode out = JsonMappers.DEFAULT.createObjectNode();
        out.put("question", input.path("question").asText("").trim());
        out.put("expression", input.path("expression").asText("").trim());
        out.put("description", PackedLinkingSpec.flatten(input.path("description").asText("")));
        // Eval Case 에서 온 필요함의 근거(Gold 가 본문을 그대로 썼는지, 같은 계산이라고 판단됐는지) — prompt 에는 그리지 않는다
        String goldUse = input.path("goldUse").asText("").trim();
        if (!goldUse.isEmpty()) {
            out.put("goldUse", goldUse);
        }
        itemName(out);
        if (out.path("question").asText().isEmpty()) {
            throw new IllegalArgumentException("question 이 비었습니다");
        }
        return out;
    }

    @Override
    public Candidate candidateOf(ObjectNode input) {
        return new Candidate(input.path("expression").asText(), input.path("description").asText(""));
    }

    /**
     * Expression 하나가 목록에 실리는 글 — {@code /* *}{@code /} 설명(Expression 의 검색 글과 같은 자리), 설명이 없으면 주석을 뗀 SQL.
     * 한 줄로 접고 자르지 않는다. 학습과 운영이 둘 다 이것을 거쳐야 같은 글을 그린다.
     */
    public static String describe(String expr) {
        // 인용 괄호는 여기서 벗긴다 — 운영은 괄호를 벗긴 agent 용 Semantic Layer 를, Eval Case 가져오기는 저작된 Expression 을
        // 읽어서, 한쪽에서만 벗기면 head 가 학습한 글과 운영에서 보는 글이 갈린다
        String comment = DescriptionCitations.strip(ExprComments.text(expr));
        String text = comment != null && !comment.isBlank() ? comment : ExprComments.strip(expr);
        return PackedLinkingSpec.flatten(text);
    }

    /** 후보 목록의 지문 — head 가 prompt 에서 보는 것(이름과 설명)만 센다. 순서가 바뀌어도 같다. */
    public static String semanticFingerprint(List<Candidate> candidates) {
        StringBuilder text = new StringBuilder();
        candidates.stream().sorted(Comparator.comparing(Candidate::name))
                .forEach(c -> text.append(c.name()).append('\u0000').append(c.description()).append('\n'));
        return Hashes.sha256Hex(text.toString());
    }

    @Override
    public Prompt renderPacked(StandardStep step, String question, List<Candidate> candidates) {
        ExpressionLinkingPromptBuilder builder = new ExpressionLinkingPromptBuilder();
        builder.setNodePromptContent(step.userPromptContent());
        builder.setSystemPromptContent(step.systemPromptContent());
        PromptTemplate template = builder.build(question, list(candidates));
        String system = template.getSystemPrompt();
        return new Prompt(system == null || system.isBlank() ? DEFAULT_SYSTEM : system,
                (template.getUserPrompt() == null ? "" : template.getUserPrompt()) + packedAnswerSlots(candidates));
    }

    // 함정: 지문은 prompt 템플릿만 본다 — 후보 글을 그리는 규칙(설명을 접는 법 등)을 바꾸면 packed/N 을 올려야 옛 head 가 쉰다.
    // 그러지 않으면 옛 head 가 학습 때와 다른 글을 보며 맞다고 나온다
    @Override
    public String promptHash(StandardStep step) {
        return Hashes.sha256Hex(nullToEmpty(step.systemPromptContent()) + "\n--\n"
                + nullToEmpty(step.userPromptContent()) + "\n--\n" + SLOT_HEADER + "\n--\npacked/2");
    }

    // turn 에는 head 가 판정한 것만 남는다(운영 표본의 재료) — 사람이 고를 다른 판정이 없고, 정답은 Eval Case 의 Gold SQL 이나 사람이 정한다
    @Override
    public boolean importsFromTrace() {
        return false;
    }

    @Override
    public boolean importsFromEvalCases() {
        return true;
    }

    /** {@code {expression_list}} 자리에 실리는 글. */
    static String list(List<Candidate> candidates) {
        ObjectNode root = JsonMappers.DEFAULT.createObjectNode();
        ArrayNode expressions = root.putArray("expressions");
        for (Candidate c : candidates) {
            expressions.addObject().put("name", c.name()).put("description", c.description());
        }
        try {
            return JsonMappers.DEFAULT.writerWithDefaultPrettyPrinter().writeValueAsString(root);
        } catch (Exception e) {
            throw new IllegalStateException("후보 글을 그리지 못했습니다", e);
        }
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }
}
