package com.daquv.quviagent.runtime.llm;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.llm.common.DecodingProcessorSupport;
import com.daquv.quviagent.llm.common.DecodingProcessorSupport.Verdict;
import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.ToolCall;
import com.daquv.quviagent.runtime.compaction.ContextCompactor;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Purpose: invariant — 데이터 서버가 건넨 Decoding Rule 세 종류는 processor 가 그 종류를 읽는 모델 서버의 호출에만, 이 턴의 모델이
 * 보는 도구 이름으로 실린다. 답변 본문 규칙은 추론 여부를 아는 호출에만 실리고 문맥 글자(사람과 도구가 쓴 글자만)를 든다. template
 * 규칙은 도구 결과가 보인 컬럼과 함께 실리고, 컬럼을 다 알지 못하면 컬럼 없이 실린다. 값 규칙은 이 턴의 사람 말을 모두 들고 실린다 —
 * 압축이 대화에서 접은 말도. 서브에이전트의 호출에는 값 규칙만 실린다. 규칙을 실을 수 없는 모델이면 규칙을 읽지도 않고, 건네받은
 * 규칙이 없으면 모델 서버에 묻지도 않는다.
 *
 * Rule: DR-I3, DR-I6, DR-I7, DR-I11, DR-I12
 */
class DecodingRuleXargsTest {

    private static final Supplier<Verdict> RUNS = () -> Verdict.RUNS;

    private static JsonNode handed(String json) {
        try {
            return JsonMappers.DEFAULT.readTree(json);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static final JsonNode CHARSET = handed(
            "{\"charsetPenalty\":{\"sets\":[\"HAN\",\"CYRILLIC\"],\"strength\":10}}");
    private static final JsonNode TEMPLATE = handed(
            "{\"templateGrammar\":{\"strength\":4,\"tool\":\"FillAnswer\",\"argument\":\"text\"}}");

    private static final JsonNode VALUES = handed("{\"valuePenalty\":{\"tool\":\"RunSql\",\"argument\":\"sql\",\"columns\":["
            + "{\"name\":\"branch_cd\",\"type\":\"string\",\"dialect\":\"tsql\",\"strength\":10,\"values\":[\"B01\",\"B02\"]},"
            + "{\"name\":\"grade\",\"type\":\"number\",\"dialect\":\"ansi\",\"strength\":3,\"values\":[\"1\"]}]}}");
    private static final JsonNode ALL = JsonMappers.DEFAULT.createObjectNode()
            .setAll(Map.of("valuePenalty", VALUES.get("valuePenalty"), "charsetPenalty", CHARSET.get("charsetPenalty"),
                    "templateGrammar", TEMPLATE.get("templateGrammar")));
    private static final LlmMessage RESULT = LlmMessage.toolResult("c1",
            "{\"workflowId\":\"w\",\"sqls\":[{\"index\":0,\"columns\":[{\"name\":\"amount\"},\"month\"]}]}");

    private static DecodingRuleXargs xargs(JsonNode rules, LlmConfig config, Supplier<Verdict> processor) {
        return new DecodingRuleXargs(() -> rules, name -> "db__" + name, config, processor, null);
    }

    private static LlmConfig config(String model, String effort) {
        return LlmConfig.builder().modelType("vllm").modelName(model).effortLevel(effort).thinkingBudget(-1).build();
    }

    private static JsonNode sent(Map<String, Object> xargs) throws Exception {
        assertThat(xargs).containsOnlyKeys(DecodingProcessorSupport.XARGS_KEY);
        return JsonMappers.DEFAULT.readTree((String) xargs.get(DecodingProcessorSupport.XARGS_KEY));
    }

    @Test
    void theContextCharactersAreTheBlockableOnesTheUserAndTheToolsWrote() {
        LlmMessage assistant = LlmMessage.builder().role("assistant").content("앞선 답 漢 ж").build();
        LlmMessage tool = LlmMessage.builder().role("tool").content("{\"name\":\"株式會社 ○○\",\"a\":\"ア\"}").build();

        String allow = DecodingRuleXargs.contextCharacters(List.of(LlmMessage.user("株式會社 매출 알려줘 ΩΩ"), assistant, tool));

        assertThat(allow.codePoints().mapToObj(cp -> new String(Character.toChars(cp))).toList())
                .as("Han, kana and Cyrillic, once each; not Hangul, Greek or ASCII; not the model's own earlier answer")
                .containsExactlyInAnyOrder("株", "式", "會", "社", "ア");
        assertThat(DecodingRuleXargs.contextCharacters(null)).isEmpty();
    }

    @Test
    void theCompactionSummariesAreTheModelsOwnWordsNotContext() {
        LlmMessage turnSummary = LlmMessage.user(ContextCompactor.SUMMARY_HEAD + "앞서 價 를 답했다");
        LlmMessage midTurnHead = LlmMessage.user(ContextCompactor.MID_TURN_SUMMARY_HEADER + "格 을 조회했다"
                + ContextCompactor.USER_MESSAGES_MARKER + "會 도 봐줘" + ContextCompactor.USER_MESSAGE_SEPARATOR + "ア 추가");

        String allow = DecodingRuleXargs.contextCharacters(List.of(turnSummary, midTurnHead, LlmMessage.user("株式")));

        assertThat(allow.codePoints().mapToObj(cp -> new String(Character.toChars(cp))).toList())
                .as("the user's words, also those kept in a mid-turn summary; not a summary the model wrote")
                .containsExactlyInAnyOrder("株", "式", "會", "ア");
    }

    @Test
    void theCharsetRuleCarriesItsSetsStrengthAndTheContextCharacters() throws Exception {
        LlmConfig config = config("Qwen/Qwen3.8-27B-answer-text", "none");
        DecodingProcessorSupport.recordReply(config, "quvllm/1 plugin=0.6.0 hidden=yes capture=no");
        try {
            JsonNode payload = sent(xargs(CHARSET, config, RUNS)
                    .forCall("wf-1", List.of(LlmMessage.user("株式會社"))));

            JsonNode rule = payload.get("rules").get(0);
            assertThat(rule.get("kind").asText()).isEqualTo("CHARSET_PENALTY");
            assertThat(rule.get("site").asText()).isEqualTo("ANSWER_TEXT");
            assertThat(rule.get("sets")).extracting(JsonNode::asText).containsExactly("HAN", "CYRILLIC");
            assertThat(rule.get("epsilon").asDouble()).as("strength 10 masks").isEqualTo(0.0);
            assertThat(rule.get("allow").asText()).isEqualTo("株式會社");
            assertThat(payload.get("reasoning").asBoolean()).as("effort none: the output starts in the answer").isFalse();
            assertThat(payload.get("format").asText()).isEqualTo("qwen3_xml");
            assertThat(payload.get("trace_id").asText()).hasSize(32).doesNotContain("wf-1");
        } finally {
            DecodingProcessorSupport.forget(config);
        }
    }

    @Test
    void theCharsetRuleIsHeldBackWhenTheProcessorCannotReadItOrTheReasoningIsNotKnown() {
        LlmConfig old = config("Qwen/Qwen3.8-27B-old", "none");
        LlmConfig unknown = config("Qwen/Qwen3.8-27B-unknown", null);
        try {
            DecodingProcessorSupport.recordReply(old, "quvllm/1 plugin=0.5.0 hidden=yes capture=no");
            assertThat(DecodingRules.answerTextIneligibility(old, RUNS))
                    .isEqualTo(DecodingRules.Ineligibility.OLD_PROCESSOR_FOR_KIND);
            assertThat(xargs(CHARSET, old, RUNS).forCall("wf", List.of())).isNull();

            DecodingProcessorSupport.recordReply(unknown, "quvllm/1 plugin=0.6.0 hidden=yes capture=no");
            assertThat(DecodingRules.answerTextIneligibility(unknown, RUNS))
                    .as("sent with the wrong start the rule would block the reasoning or never open")
                    .isEqualTo(DecodingRules.Ineligibility.UNKNOWN_REASONING);
            assertThat(xargs(CHARSET, unknown, RUNS).forCall("wf", List.of())).isNull();
        } finally {
            DecodingProcessorSupport.forget(old);
            DecodingProcessorSupport.forget(unknown);
        }
    }

    @Test
    void theTemplateRuleNamesTheArgumentTheServerGaveAndTheColumnsTheContextShowed() throws Exception {
        LlmConfig config = config("Qwen/Qwen3.8-27B-template", null);
        try {
            DecodingProcessorSupport.recordReply(config, "quvllm/1 plugin=0.7.0 hidden=yes capture=no");
            JsonNode rule = sent(xargs(TEMPLATE, config, RUNS).forCall("wf", List.of(LlmMessage.user("q"), RESULT)))
                    .get("rules").get(0);

            assertThat(rule.get("kind").asText()).isEqualTo("TEMPLATE_GRAMMAR");
            assertThat(rule.get("site").asText()).isEqualTo("TEMPLATE");
            assertThat(rule.get("tool").asText()).as("the name the model calls it by").isEqualTo("db__FillAnswer");
            assertThat(rule.get("argument").asText()).isEqualTo("text");
            assertThat(rule.get("columns")).extracting(JsonNode::asText).containsExactly("amount", "month");
            assertThat(rule.get("epsilon").asDouble()).isEqualTo(1e-4);
            assertThat(sent(xargs(TEMPLATE, config, RUNS).forCall("wf", List.of())).get("rules").get(0).has("columns"))
                    .as("no columns shown: the field is left out, not empty").isFalse();

            DecodingProcessorSupport.recordReply(config, "quvllm/1 plugin=0.6.0 hidden=yes capture=no");
            assertThat(xargs(TEMPLATE, config, RUNS).forCall("wf", List.of())).as("an older processor").isNull();
        } finally {
            DecodingProcessorSupport.forget(config);
        }
    }

    @Test
    void columnsKnownOnlyInPartAreNotNamed() {
        LlmMessage cut = LlmMessage.toolResult("c2", "{\"sqls\":[{\"columns\":[\"region\",\"sal");
        LlmMessage summary = LlmMessage.user(ContextCompactor.SUMMARY_HEAD + "region 별 매출을 조회했다");

        assertThat(DecodingRuleXargs.contextColumns(List.of(RESULT))).containsExactly("amount", "month");
        assertThat(DecodingRuleXargs.contextColumns(List.of(RESULT, cut))).isEmpty();
        assertThat(DecodingRuleXargs.contextColumns(List.of(summary, RESULT))).isEmpty();
    }

    // processor 가 읽는 payload 의 모양이다 — 키가 바뀌면 그쪽은 오류 없이 아무것도 하지 않는다.
    @Test
    void theValueRuleCarriesEveryNameWithItsValuesForTheSqlArgument() throws Exception {
        LlmConfig config = config("Qwen/Qwen3.8-27B-values", null);
        try {
            DecodingProcessorSupport.recordReply(config, "quvllm/1 plugin=0.4.0 hidden=yes capture=no");
            JsonNode payload = sent(xargs(VALUES, config, RUNS).forCall("wf-1", List.of(LlmMessage.user("강남지점 잔액"))));

            assertThat(payload.get("v").asInt()).isEqualTo(1);
            assertThat(payload.get("tool").asText()).isEqualTo("db__RunSql");
            assertThat(payload.get("argument").asText()).isEqualTo("sql");
            assertThat(payload.get("columns").toString()).isEqualTo("{\"branch_cd\":{\"type\":\"string\",\"dialect\":\"tsql\","
                    + "\"values\":[\"B01\",\"B02\"],\"epsilon\":0.0},\"grade\":{\"type\":\"number\",\"dialect\":\"ansi\","
                    + "\"values\":[\"1\"],\"epsilon\":0.001}}");
            assertThat(payload.get("question").asText()).isEqualTo("강남지점 잔액");
            assertThat(payload.has("rules")).isFalse();
        } finally {
            DecodingProcessorSupport.forget(config);
        }
    }

    @Test
    void theWordsOfThisTurnAreExemptAndStayExemptAfterTheConversationIsFolded() throws Exception {
        LlmConfig config = config("Qwen/Qwen3.8-27B-said", null);
        DecodingProcessorSupport.recordReply(config, "quvllm/1 plugin=0.8.0 hidden=yes capture=no");
        try {
            LlmMessage opener = LlmMessage.user("강남지점 잔액");
            LlmMessage asks = LlmMessage.builder().role("assistant").content("어느 등급? 우수")
                    .toolCalls(List.of(ToolCall.builder().id("a1").name("AskUserQuestion").arguments(Map.of()).build(),
                            ToolCall.builder().id("a2").name("lookup").arguments(Map.of()).build())).build();
            DecodingRuleXargs decoding = new DecodingRuleXargs(() -> VALUES, name -> name, config, RUNS, opener);

            JsonNode first = sent(decoding.forCall("wf", List.of(LlmMessage.user("지난 턴의 말"), opener, asks,
                    LlmMessage.toolResult("a1", "selected: 특별"), LlmMessage.toolResult("a2", "도구가 낸 글"),
                    LlmMessage.user("서초지점도"))));
            assertThat(first.get("question").asText().split("\n"))
                    .as("the question, the answer to a clarifying question and the words added; nothing the model or a tool wrote")
                    .containsExactly("강남지점 잔액", "selected: 특별", "서초지점도");

            JsonNode folded = sent(decoding.forCall("wf", List.of(LlmMessage.user(ContextCompactor.MID_TURN_SUMMARY_HEADER
                    + "조회했다"))));
            assertThat(folded.get("question").asText()).contains("강남지점 잔액", "selected: 특별", "서초지점도")
                    .doesNotContain("조회했다");

            JsonNode child = sent(decoding.forSubagent().forCall("wf", List.of(LlmMessage.user("모델이 맡긴 글"))));
            assertThat(child.get("question").asText()).contains("강남지점 잔액").doesNotContain("모델이 맡긴 글");
        } finally {
            DecodingProcessorSupport.forget(config);
        }
    }

    @Test
    void allThreeRideTogetherOnlyOnAProcessorThatReadsTwoArguments() throws Exception {
        LlmConfig config = config("Qwen/Qwen3.8-27B-all", "none");
        try {
            DecodingProcessorSupport.recordReply(config, "quvllm/1 plugin=0.8.0 hidden=yes capture=no");
            DecodingRuleXargs decoding = xargs(ALL, config, RUNS);
            JsonNode payload = sent(decoding.forCall("wf", List.of(LlmMessage.user("q"))));
            assertThat(payload.get("columns")).hasSize(2);
            assertThat(payload.get("rules")).extracting(r -> r.get("kind").asText())
                    .containsExactly("CHARSET_PENALTY", "TEMPLATE_GRAMMAR");
            assertThat(decoding.outcome()).isEqualTo(Map.of("sent",
                    List.of("VALUE_PENALTY", "CHARSET_PENALTY", "TEMPLATE_GRAMMAR"), "notSent", Map.of()));

            JsonNode child = sent(decoding.forSubagent().forCall("wf", List.of()));
            assertThat(child.get("columns")).hasSize(2);
            assertThat(child.has("rules")).as("a subagent's text is not the answer the person reads").isFalse();

            DecodingProcessorSupport.recordReply(config, "quvllm/1 plugin=0.7.0 hidden=yes capture=no");
            DecodingRuleXargs older = xargs(ALL, config, RUNS);
            JsonNode kept = sent(older.forCall("wf", List.of()));
            assertThat(kept.get("columns")).hasSize(2);
            assertThat(kept.get("rules")).extracting(r -> r.get("kind").asText()).containsExactly("CHARSET_PENALTY");
            assertThat(older.outcome().get("notSent"))
                    .isEqualTo(Map.of("TEMPLATE_GRAMMAR", "OLD_PROCESSOR_FOR_BOTH"));
        } finally {
            DecodingProcessorSupport.forget(config);
        }
    }

    @Test
    void aRuleForAToolThisTurnDoesNotOfferIsLeftOut() {
        LlmConfig config = config("Qwen/Qwen3.8-27B-tool-off", null);
        DecodingProcessorSupport.recordReply(config, "quvllm/1 plugin=0.8.0 hidden=yes capture=no");
        try {
            DecodingRuleXargs decoding = new DecodingRuleXargs(() -> VALUES, name -> null, config, RUNS, null);
            assertThat(decoding.forCall("wf", List.of())).isNull();
            assertThat(decoding.outcome().get("notSent")).isEqualTo(Map.of("VALUE_PENALTY", "TOOL_NOT_OFFERED"));
        } finally {
            DecodingProcessorSupport.forget(config);
        }
    }

    @Test
    void rulesAreReadOnceATurnOnlyForAModelThatCanCarryThemAndAFailedReadDoesNotStopTheCall() {
        AtomicInteger reads = new AtomicInteger();
        Supplier<JsonNode> failing = () -> {
            reads.incrementAndGet();
            throw new IllegalStateException("down");
        };
        LlmConfig hosted = LlmConfig.builder().modelType("claude").modelName("claude-opus").build();
        assertThat(new DecodingRuleXargs(failing, name -> name, hosted, RUNS, null).forCall("wf", List.of())).isNull();
        assertThat(reads).hasValue(0);

        DecodingRuleXargs decoding = new DecodingRuleXargs(failing, name -> name, config("Qwen/Qwen3.8-27B-down", null),
                RUNS, null);
        assertThat(decoding.forCall("wf", List.of())).isNull();
        assertThat(decoding.forCall("wf", List.of())).isNull();
        assertThat(reads).hasValue(1);
    }

    @Test
    void withNothingHandedOutNothingRidesAndTheModelServerIsNotAsked() {
        Supplier<Verdict> mustNotAsk = () -> {
            throw new AssertionError("the model server is asked only when rules were handed out");
        };
        LlmConfig config = config("Qwen/Qwen3.8-27B-none", "none");

        assertThat(xargs(null, config, mustNotAsk).forCall("wf", List.of())).isNull();
        assertThat(xargs(handed("{}"), config, mustNotAsk).forCall("wf", List.of())).isNull();
        assertThat(xargs(handed("{\"charsetPenalty\":{\"sets\":[\"KLINGON\"],\"strength\":3}}"),
                config, mustNotAsk).forCall("wf", List.of())).as("a set this agent does not know is dropped").isNull();
    }

    @Test
    void aModelServerWithoutTheProcessorOrANonVllmProviderGetsNothing() {
        LlmConfig vllm = config("Qwen/Qwen3.8-27B-absent", "none");
        assertThat(xargs(CHARSET, vllm, () -> Verdict.ABSENT).forCall("wf", List.of())).isNull();
        LlmConfig hosted = LlmConfig.builder().modelType("claude").modelName("claude-opus").build();
        assertThat(xargs(CHARSET, hosted, RUNS).forCall("wf", List.of())).isNull();
    }

    @Test
    void aKindIsReadOnlyFromTheProcessorVersionThatFirstCarriedIt() {
        assertThat(DecodingRules.processorReads(DecodingRules.Kind.CHARSET_PENALTY, "0.6.0")).isTrue();
        assertThat(DecodingRules.processorReads(DecodingRules.Kind.CHARSET_PENALTY, "0.5.9")).isFalse();
        assertThat(DecodingRules.processorReads(DecodingRules.Kind.TEMPLATE_GRAMMAR, "0.6.9")).isFalse();
        assertThat(DecodingRules.processorReads(DecodingRules.Kind.TEMPLATE_GRAMMAR, null)).isFalse();
    }
}
