package com.daquv.quvi.service.schemalinking;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.daquv.quvi.agent.common.prompt.PromptTemplate;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.service.decision.DecisionQuestionType;
import com.daquv.quvi.service.decision.PackedLinkingSpec;
import com.daquv.quvi.service.agent.StandardStep;
import com.daquv.quvi.util.Hashes;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * SCHEMA_LINKING 를 Decision Node 로 — 후보 Semantic Table 전체를 한 prompt 에 나열하고, 끝에 테이블마다 한 줄씩 답 자리를 두어 그
 * 자리의 hidden state 를 Decision Head 로 예/아니오 채점한다. 모든 답 자리가 목록 전체를 본 뒤에 있으므로 판정은 다른 후보를 본 채
 * 내려지고, 고른 테이블은 필요하다고 한 후보들이다. 줄 배정과 글은 고정이다 — Decision Head 는 이 모양으로 배우고 이 모양으로 쓰인다.
 *
 * <p>Training Example 은 후보 하나의 행이다 — 판정 입력 칸은 {@code question}(질문)·{@code table}(후보 이름)·{@code description}
 * (설명, 한 줄로 접은 것)이고, 같은 {@code sourceWorkflowId} 의 행들이 한 prompt 의 후보 전체다. 학습과 운영이 같은
 * {@link #normalize} 와 {@link #render(StandardStep, String, List)} 를 거쳐 같은 글을 그린다.
 */
public final class SchemaLinkingDecision implements PackedLinkingSpec {

    /** 필요하다 — YES_NO 의 답은 {@code true} 와 {@code false} 로 적는다. */
    public static final String NEEDED = "true";
    public static final String NOT_NEEDED = "false";


    public static final SchemaLinkingDecision SPEC = new SchemaLinkingDecision();

    private static final List<String> LABELS = List.of("Y", "N");
    private static final List<String> MEANINGS = List.of(NEEDED, NOT_NEEDED);
    private static final List<String> FIELDS = List.of("question", "table", "description");
    private static final String DEFAULT_SYSTEM = "You decide which tables are needed to answer the user's question.";
    // 학습한 head 가 읽는 자리를 바꾸는 글 — 고치면 prompt 지문이 달라져 옛 head 가 쉰다
    private static final String SLOT_HEADER = "\n\n## Answer\nFor each table listed below, in the order given, write one"
            + " letter after its colon and nothing else:\n"
            + "Y = needed: the SQL that answers the question should read this table (answer Y when unsure)\n"
            + "N = not needed\n";

    /** 후보 하나 — 이름과 설명. */
    public record Candidate(String table, String description) {
    }

    private SchemaLinkingDecision() {
    }

    @Override
    public NodeType nodeType() {
        return NodeType.SCHEMA_LINKING;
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
    public boolean packed() {
        return true;
    }

    @Override
    public Kind kind() {
        return Kind.LINKING;
    }

    @Override
    public String itemName(ObjectNode input) {
        String table = input.path("table").asText("").trim();
        if (table.isEmpty()) {
            throw new IllegalArgumentException("table 이 비었습니다");
        }
        return table;
    }

    @Override
    public ObjectNode normalize(ObjectNode input) {
        ObjectNode out = JsonMappers.DEFAULT.createObjectNode();
        out.put("question", input.path("question").asText("").trim());
        out.put("table", input.path("table").asText("").trim());
        out.put("description", PackedLinkingSpec.flatten(input.path("description").asText("")));
        itemName(out);
        if (out.path("question").asText().isEmpty()) {
            throw new IllegalArgumentException("question 이 비었습니다");
        }
        return out;
    }

    /**
     * 후보 목록의 지문 — head 가 prompt 에서 보는 것(표 이름과 한 줄로 접은 설명)만 센다. 표의 순서가 바뀌어도 같다.
     */
    public static String semanticFingerprint(List<Candidate> candidates) {
        StringBuilder text = new StringBuilder();
        candidates.stream().sorted(Comparator.comparing(Candidate::table))
                .forEach(c -> text.append(c.table()).append('\u0000').append(PackedLinkingSpec.flatten(c.description())).append('\n'));
        return Hashes.sha256Hex(text.toString());
    }

    @Override
    public Prompt render(StandardStep step, ObjectNode input) {
        throw new UnsupportedOperationException("후보 하나로는 prompt 를 그릴 수 없습니다 — 후보 전체가 한 prompt 입니다");
    }

    /** 후보 전체를 나열한 prompt — 끝의 답 자리 줄이 후보마다 하나이고 순서가 같다. 모델 형식은 호출자가 입힌다. */
    public Prompt render(StandardStep step, String question, List<Candidate> candidates) {
        SchemaLinkingDecisionPromptBuilder builder = new SchemaLinkingDecisionPromptBuilder();
        builder.setNodePromptContent(step.userPromptContent());
        builder.setSystemPromptContent(step.systemPromptContent());
        PromptTemplate template = builder.build(question, list(candidates));
        return new Prompt(systemOf(template.getSystemPrompt()),
                nullToEmpty(template.getUserPrompt()) + answerSlots(candidates));
    }

    /**
     * 같은 후보를 생성으로 고르게 하는 prompt — 운영의 생성과 같은 node prompt 이고 답 자리 줄만 없다. custom context 는 비운다(판정
     * 경로와 같다). Training Run 이 생성과 head 를 같은 질문으로 견줄 때 쓴다.
     */
    public Prompt generationPrompt(StandardStep step, String question, List<Candidate> candidates) {
        SchemaLinkingDecisionPromptBuilder builder = new SchemaLinkingDecisionPromptBuilder();
        builder.setNodePromptContent(step.userPromptContent());
        builder.setSystemPromptContent(step.systemPromptContent());
        PromptTemplate template = builder.build(question, list(candidates));
        return new Prompt(systemOf(template.getSystemPrompt()), nullToEmpty(template.getUserPrompt()));
    }



    @Override
    public String slotHeader() {
        return SLOT_HEADER;
    }

    @Override
    public Prompt renderPacked(StandardStep step, String question, List<PackedLinkingSpec.Candidate> candidates) {
        return render(step, question, candidates.stream().map(c -> new Candidate(c.name(), c.description())).toList());
    }

    @Override
    public PackedLinkingSpec.Candidate candidateOf(ObjectNode input) {
        return new PackedLinkingSpec.Candidate(input.path("table").asText(), input.path("description").asText(""));
    }

    // 함정: 지문은 prompt 템플릿만 본다 — 후보 글을 그리는 규칙(설명을 접는 법 등)을 바꾸면 packed/N 을 올려야 옛 head 가 쉰다.
    // 그러지 않으면 옛 head 가 학습 때와 다른 글을 보며 맞다고 나온다
    @Override
    public String promptHash(StandardStep step) {
        return Hashes.sha256Hex(nullToEmpty(step.systemPromptContent()) + "\n--\n"
                + nullToEmpty(step.userPromptContent()) + "\n--\n" + SLOT_HEADER + "\n--\npacked/2");
    }

    // turn 에는 head 가 판정한 것만 남는다(운영 표본의 재료) — 사람이 고를 생성의 판정이 없고, 정답은 Eval Case 의 Gold SQL 이나 사람이 정한다
    @Override
    public boolean importsFromTrace() {
        return false;
    }

    @Override
    public boolean importsFromEvalCases() {
        return true;
    }

    /** 생성 prompt 의 목록 글(후보 이름 순서 그대로)에서 후보 — 설명은 한 줄로 접는다. */
    public static List<Candidate> candidatesOf(String tableListJson, List<String> names) {
        Map<String, String> descriptions = new LinkedHashMap<>();
        if (tableListJson != null && !tableListJson.isBlank()) {
            try {
                JsonNode root = JsonMappers.DEFAULT.readTree(tableListJson);
                collect(root.path("tables"), descriptions);
                for (JsonNode group : root.path("groups")) {
                    collect(group.path("tables"), descriptions);
                }
            } catch (Exception e) {
                // 설명 없이 판정하면 학습 때 본 글과 달라진다 — 호출한 쪽이 생성으로 고르도록 던진다
                throw new IllegalStateException("후보 목록 글을 읽지 못했습니다", e);
            }
        }
        List<Candidate> out = new ArrayList<>(names.size());
        for (String name : names) {
            out.add(new Candidate(name, PackedLinkingSpec.flatten(descriptions.get(name))));
        }
        return out;
    }

    private static void collect(JsonNode tables, Map<String, String> into) {
        for (JsonNode table : tables) {
            String name = table.path("table_name").asText(null);
            if (name != null) {
                into.putIfAbsent(name, table.path("description").asText(""));
            }
        }
    }

    /** {@code {table_list}} 자리에 실리는 글 — 생성이 보는 목록과 같은 모양({@code groups[].tables·joins})이다. JOIN 은 싣지 않는다. */
    static String list(List<Candidate> candidates) {
        ObjectNode group = JsonMappers.DEFAULT.createObjectNode();
        group.putNull("dialect");
        ArrayNode tables = group.putArray("tables");
        for (Candidate c : candidates) {
            ObjectNode table = tables.addObject();
            table.put("table_name", c.table());
            table.put("description", c.description());
        }
        group.putArray("joins");
        ObjectNode root = JsonMappers.DEFAULT.createObjectNode();
        root.putArray("groups").add(group);
        try {
            return JsonMappers.DEFAULT.writerWithDefaultPrettyPrinter().writeValueAsString(root);
        } catch (Exception e) {
            throw new IllegalStateException("후보 글을 그리지 못했습니다", e);
        }
    }

    static String answerSlots(List<Candidate> candidates) {
        StringBuilder sb = new StringBuilder(SLOT_HEADER);
        for (Candidate c : candidates) {
            sb.append("\n").append(c.table()).append(":");
        }
        return sb.toString();
    }

    // node 에 system prompt 가 따로 없으면(prompt 한 벌이 user 쪽에 있다) 모델이 받을 지시 자리가 비지 않게 한 줄을 둔다
    private static String systemOf(String system) {
        return system == null || system.isBlank() ? DEFAULT_SYSTEM : system;
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }
}
