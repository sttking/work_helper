package com.daquv.quviagent.runtime.llm;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;

import com.daquv.quviagent.llm.common.DecodingProcessorSupport;
import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.ToolCall;
import com.daquv.quviagent.llm.vllm.VllmReasoning;
import com.daquv.quviagent.runtime.compaction.ContextCompactor;
import com.daquv.quviagent.runtime.loop.RequestXargs;
import com.daquv.quviagent.runtime.tool.AskUserQuestionTool;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;

import lombok.extern.slf4j.Slf4j;

/**
 * 한 턴의 LLM 호출에 싣는 Decoding Rule — 데이터 서버가 건넨 값 규칙(VALUE_PENALTY)·답변 본문 규칙(CHARSET_PENALTY)·답 template 의
 * 문법(TEMPLATE_GRAMMAR)을 {@code vllm_xargs} 이름 하나에 담은 JSON 문자열로. 모양은 모델 서버의 decoding processor 가 읽는 그대로라
 * 키를 바꾸면 그쪽이 조용히 아무것도 하지 않는다.
 *
 * <p>계약: 규칙은 턴에 한 번, 규칙을 실을 수 있는 모델일 때만 읽는다. 요청은 호출마다 새로 만든다 — 막지 않을 글자·컬럼·사람의 말이 턴이
 * 도는 동안 는다. 모델 서버가 processor 를 돌리는지는 건네받은 규칙이 있을 때만 묻는다(규칙 없는 배포가 기다리지 않게). 실을 것이
 * 없거나 읽기·만들기에 실패하면 null — 규칙 없이 호출이 나간다. 도구 이름은 서버가 건넨 것이고, 이 턴의 모델이 보는 이름으로 바꿔
 * 싣는다. 스레드 안전하다 — 서브에이전트들이 함께 부른다.
 */
@Slf4j
public final class DecodingRuleXargs implements RequestXargs {

    /** 요청 하나에 싣는 문맥 글자의 상한 — 넘으면 글자 없이 규칙만 싣는다. */
    static final int MAX_ALLOWED = 20_000;

    /** 요청 하나에 싣는 결과 컬럼 이름의 상한 — processor 는 넘는 요청을 거절한다. 넘으면 컬럼 없이 싣는다. */
    static final int MAX_COLUMNS = 20_000;

    /** 모델과 processor 가 되는데도 규칙을 싣지 않은 까닭 — 그 밖의 까닭은 {@link DecodingRules.Ineligibility} 의 이름이다. */
    private static final String TOOL_NOT_OFFERED = "TOOL_NOT_OFFERED";
    private static final String OLD_PROCESSOR_FOR_BOTH = "OLD_PROCESSOR_FOR_BOTH";
    private static final String NOT_READ = "NOT_READ";

    // 막을 수 있는 문자 체계 이름 — 서버가 건네는 이름이고 processor 가 읽는 이름이다. 모르는 이름은 버린다.
    private static final Set<String> CHARSETS = Set.of("HAN", "TRADITIONAL", "SIMPLIFIED", "SHINJITAI", "HIRAGANA",
            "KATAKANA", "CYRILLIC");

    /** 막을 수 있는 글자가 속한 문자 체계 — processor 가 집합과 견줘 거른다. */
    private static final Set<Character.UnicodeScript> SCRIPTS = Set.of(Character.UnicodeScript.HAN,
            Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA, Character.UnicodeScript.CYRILLIC);

    private final Supplier<JsonNode> read;
    private final UnaryOperator<String> offeredName;
    private final LlmConfig config;
    private final Supplier<DecodingProcessorSupport.Verdict> processor;
    private final LlmMessage opener;

    private JsonNode handedOut;
    private boolean asked;

    // 이 턴에서 사람이 한 말 — 압축이 대화에서 접어도 남도록 본 대로 쌓는다.
    private final Set<String> said = Collections.synchronizedSet(new LinkedHashSet<>());
    private final Set<String> sent = Collections.synchronizedSet(new LinkedHashSet<>());
    private final Map<String, String> notSent = Collections.synchronizedMap(new LinkedHashMap<>());

    /**
     * @param read        건네받은 규칙의 블로킹 읽기 — 턴에 한 번 부른다. 던지면 규칙 없이 간다
     * @param offeredName 서버가 붙인 도구 이름 → 이 턴의 모델이 보는 이름. 이 턴에 없는 도구면 null
     * @param processor   모델 서버가 processor 를 돌리는지의 블로킹 읽기 — 건네받은 규칙이 있을 때만 부른다
     * @param opener      턴을 연 사람의 메시지 — 대화에서 이 뒤의 사람 말이 이 턴의 것이다. 없으면 null(대화 전부)
     */
    public DecodingRuleXargs(Supplier<JsonNode> read, UnaryOperator<String> offeredName, LlmConfig config,
                             Supplier<DecodingProcessorSupport.Verdict> processor, LlmMessage opener) {
        this.read = read;
        this.offeredName = offeredName;
        this.config = config;
        this.processor = processor;
        this.opener = opener;
        if (opener != null) {
            said.addAll(ContextCompactor.userMessagesOf(ContextCompactor.userText(opener)));
        }
    }

    @Override
    public Map<String, Object> forCall(String workflowId, List<LlmMessage> conversation) {
        listen(conversation, true);
        return build(workflowId, conversation, Set.of(DecodingRules.Kind.values()));
    }

    /**
     * 서브에이전트의 호출 — SQL 을 쓰므로 값 규칙이 걸린다. 그 답은 사람이 아니라 부모가 읽고 답 template 도 쓰지 않아 나머지 둘은 싣지
     * 않는다. 맡긴 일은 모델이 쓴 글이라 사람의 말로 치지 않는다 — 부모 턴의 말과, 자식이 물어 받은 답만이다.
     */
    public RequestXargs forSubagent() {
        return (workflowId, conversation) -> {
            listen(conversation, false);
            return build(workflowId, conversation, Set.of(DecodingRules.Kind.VALUE_PENALTY));
        };
    }

    /** 이 턴에 실린 종류와 싣지 않은 까닭 — 조립 기록에 남는다. 값은 없다. 호출이 하나도 없었거나 규칙이 없으면 둘 다 비어 있다. */
    public Map<String, Object> outcome() {
        Map<String, Object> outcome = new LinkedHashMap<>();
        synchronized (sent) {
            outcome.put("sent", List.copyOf(sent));
        }
        synchronized (notSent) {
            Map<String, String> why = new LinkedHashMap<>(notSent);
            why.keySet().removeIf(sent::contains);
            outcome.put("notSent", why);
        }
        return outcome;
    }

    private Map<String, Object> build(String workflowId, List<LlmMessage> conversation, Set<DecodingRules.Kind> wanted) {
        try {
            if (DecodingRules.ineligibilityBeforeProbe(config) != null) {
                return null;
            }
            Set<DecodingRules.Kind> kinds = kindsHandedOut();
            kinds.retainAll(wanted);
            if (kinds.isEmpty()) {
                return null;
            }
            DecodingRules.Ineligibility base = DecodingRules.ineligibility(config, processor);
            if (base != null) {
                kinds.forEach(kind -> leaveOut(kind, base.name()));
                return null;
            }
            String plugin = DecodingProcessorSupport.pluginVersion(config);
            Map<String, Object> values = kinds.contains(DecodingRules.Kind.VALUE_PENALTY) ? valueRule() : null;
            List<Map<String, Object>> rules = new ArrayList<>();
            List<String> names = new ArrayList<>();
            if (values != null) {
                names.add(DecodingRules.Kind.VALUE_PENALTY.name());
            }
            if (kinds.contains(DecodingRules.Kind.CHARSET_PENALTY)) {
                add(rules, names, charsetRule(conversation));
            }
            if (kinds.contains(DecodingRules.Kind.TEMPLATE_GRAMMAR)) {
                if (values != null && !DecodingRules.readsTwoArguments(plugin)) {
                    // 오래된 processor 는 template 규칙의 도구로 갈아타 값 규칙을 조용히 버린다. 틀린 값은 틀린 답이 되고 틀린
                    // template 은 다시 쓰면 되므로 값 규칙을 남긴다.
                    leaveOut(DecodingRules.Kind.TEMPLATE_GRAMMAR, OLD_PROCESSOR_FOR_BOTH);
                } else {
                    add(rules, names, templateRule(conversation, plugin));
                }
            }
            if (names.isEmpty()) {
                return null;
            }
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("v", 1);
            payload.put("format", DecodingRules.formatFor(config));
            // 추론 여부를 모르면 답변 본문 규칙은 이미 빠졌다. 나머지는 tool call 안에서만 걸리고, 그 시작이 추론의 끝을 겸한다.
            payload.put("reasoning", VllmReasoning.startsInReasoning(config).orElse(true));
            payload.put("trace_id", DecodingRules.traceId(workflowId));
            if (values != null) {
                payload.putAll(values);
                payload.put("question", question());
            }
            if (!rules.isEmpty()) {
                payload.put("rules", rules);
            }
            String body = JsonMappers.DEFAULT.writeValueAsString(payload);
            sent.addAll(names);
            log.info("[decoding-rule] vllm_xargs 실음: rules={}, trace_id={}", names, payload.get("trace_id"));
            return Map.of(DecodingProcessorSupport.XARGS_KEY, body);
        } catch (Exception e) {
            log.warn("[decoding-rule] 싣지 않음: payload 를 만들지 못함 ({})", e.getClass().getSimpleName());
            return null;
        }
    }

    private static void add(List<Map<String, Object>> rules, List<String> names, Map<String, Object> rule) {
        if (rule != null) {
            rules.add(rule);
            names.add((String) rule.get("kind"));
        }
    }

    private void leaveOut(DecodingRules.Kind kind, String reason) {
        if (!reason.equals(notSent.put(kind.name(), reason))) {
            log.info("[decoding-rule] 싣지 않음: {} (rule={})", reason, kind);
        }
    }

    // ===== 규칙마다 =====

    // SQL 을 돌리는 도구의 인자에서, 이름마다 그 column 의 값 밖으로 나가는 리터럴을 누른다.
    private Map<String, Object> valueRule() {
        JsonNode rule = handedOut().path("valuePenalty");
        String tool = offered(rule, DecodingRules.Kind.VALUE_PENALTY);
        if (tool == null) {
            return null;
        }
        Map<String, Object> columns = new LinkedHashMap<>();
        for (JsonNode column : rule.path("columns")) {
            Integer strength = strengthOf(column);
            String name = column.path("name").asText("");
            if (strength == null || name.isBlank() || column.path("values").isEmpty()) {
                continue;
            }
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("type", column.path("type").asText("string"));
            entry.put("dialect", column.path("dialect").asText("ansi"));
            entry.put("values", column.path("values"));
            entry.put("epsilon", DecodingRules.epsilon(strength));
            columns.put(name, entry);
        }
        if (columns.isEmpty()) {
            return null;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("tool", tool);
        out.put("argument", rule.path("argument").asText());
        out.put("columns", columns);
        return out;
    }

    // 답변 본문 규칙 — processor 가 그 종류를 읽고 추론 여부를 알 때만. 틀리게 실으면 추론 글에 걸리거나 본문이 열리지 않는다.
    private Map<String, Object> charsetRule(List<LlmMessage> conversation) {
        DecodingRules.Ineligibility unprobed = DecodingRules.answerTextIneligibility(config, processor);
        if (unprobed != null) {
            leaveOut(DecodingRules.Kind.CHARSET_PENALTY, unprobed.name());
            return null;
        }
        String allow = contextCharacters(conversation);
        if (allow.codePointCount(0, allow.length()) > MAX_ALLOWED) {
            log.info("[decoding-rule] 문맥 글자가 상한({})을 넘어 글자 없이 실음", MAX_ALLOWED);
            allow = "";
        }
        Map<String, Object> rule = new LinkedHashMap<>();
        rule.put("kind", DecodingRules.Kind.CHARSET_PENALTY.name());
        rule.put("site", "ANSWER_TEXT");
        rule.put("sets", charsetSets());
        rule.put("epsilon", DecodingRules.epsilon(strengthOf(handedOut().path("charsetPenalty"))));
        rule.put("allow", allow);
        return rule;
    }

    private Map<String, Object> templateRule(List<LlmMessage> conversation, String plugin) {
        if (!DecodingRules.processorReads(DecodingRules.Kind.TEMPLATE_GRAMMAR, plugin)) {
            leaveOut(DecodingRules.Kind.TEMPLATE_GRAMMAR, DecodingRules.Ineligibility.OLD_PROCESSOR_FOR_KIND.name());
            return null;
        }
        JsonNode handed = handedOut().path("templateGrammar");
        String tool = offered(handed, DecodingRules.Kind.TEMPLATE_GRAMMAR);
        if (tool == null) {
            return null;
        }
        Set<String> columns = contextColumns(conversation);
        if (columns.size() > MAX_COLUMNS) {
            log.info("[decoding-rule] 문맥 컬럼이 상한({})을 넘어 컬럼 없이 실음", MAX_COLUMNS);
            columns = Set.of();
        }
        Map<String, Object> rule = new LinkedHashMap<>();
        rule.put("kind", DecodingRules.Kind.TEMPLATE_GRAMMAR.name());
        rule.put("site", "TEMPLATE");
        rule.put("tool", tool);
        rule.put("argument", handed.path("argument").asText());
        // 빈 목록은 "아는 컬럼이 없다" 가 아니라 "어느 컬럼도 안 된다" 로 읽힌다 — 모르면 칸을 뺀다.
        if (!columns.isEmpty()) {
            rule.put("columns", List.copyOf(columns));
        }
        rule.put("epsilon", DecodingRules.epsilon(strengthOf(handed)));
        return rule;
    }

    // ===== 건네받은 값 =====

    private synchronized JsonNode handedOut() {
        if (!asked) {
            asked = true;
            try {
                handedOut = read.get();
            } catch (RuntimeException e) {
                log.warn("[decoding-rule] 건네받은 규칙을 읽지 못해 규칙 없이 간다: {}", e.getClass().getSimpleName());
                notSent.put("*", NOT_READ);
            }
            if (handedOut == null) {
                handedOut = JsonMappers.DEFAULT.createObjectNode();
            }
        }
        return handedOut;
    }

    private Set<DecodingRules.Kind> kindsHandedOut() {
        JsonNode rules = handedOut();
        Set<DecodingRules.Kind> kinds = new LinkedHashSet<>();
        if (!rules.path("valuePenalty").path("columns").isEmpty() && names(rules.path("valuePenalty"))) {
            kinds.add(DecodingRules.Kind.VALUE_PENALTY);
        }
        if (!charsetSets().isEmpty() && strengthOf(rules.path("charsetPenalty")) != null) {
            kinds.add(DecodingRules.Kind.CHARSET_PENALTY);
        }
        if (strengthOf(rules.path("templateGrammar")) != null && names(rules.path("templateGrammar"))) {
            kinds.add(DecodingRules.Kind.TEMPLATE_GRAMMAR);
        }
        return kinds;
    }

    // 어느 도구의 어느 인자인지는 규칙을 건넨 서버가 말한다 — 이 agent 는 서버의 도구 이름을 모른다.
    private static boolean names(JsonNode rule) {
        return !rule.path("tool").asText("").isBlank() && !rule.path("argument").asText("").isBlank();
    }

    private String offered(JsonNode rule, DecodingRules.Kind kind) {
        String tool = offeredName.apply(rule.path("tool").asText());
        if (tool == null) {
            leaveOut(kind, TOOL_NOT_OFFERED);
        }
        return tool;
    }

    private List<String> charsetSets() {
        List<String> sets = new ArrayList<>();
        for (JsonNode set : handedOut().path("charsetPenalty").path("sets")) {
            if (set.isTextual() && CHARSETS.contains(set.asText()) && !sets.contains(set.asText())) {
                sets.add(set.asText());
            }
        }
        return sets;
    }

    private static Integer strengthOf(JsonNode rule) {
        JsonNode strength = rule.path("strength");
        return strength.isInt() && strength.asInt() >= 0 ? strength.asInt() : null;
    }

    // ===== 문맥 =====

    private String question() {
        synchronized (said) {
            return String.join("\n", said);
        }
    }

    // 이 턴의 사람 말 — 턴을 연 말 뒤의 user 메시지(보탠 말)와 AskUserQuestion 이 받아 온 답. 턴을 연 말이 압축으로 접혔으면 요약
    // head 가 원문으로 간직한 사람 말까지 본다.
    private void listen(List<LlmMessage> conversation, boolean userMessages) {
        List<LlmMessage> messages = conversation == null ? List.of()
                : conversation.stream().filter(Objects::nonNull).toList();
        int from = 0;
        for (int i = 0; opener != null && i < messages.size(); i++) {
            if (messages.get(i) == opener) {
                from = i;
                break;
            }
        }
        Set<String> questions = new HashSet<>();
        for (LlmMessage message : messages.subList(from, messages.size())) {
            if ("user".equals(message.getRole()) && userMessages) {
                said.addAll(ContextCompactor.userMessagesOf(ContextCompactor.userText(message)));
            } else if ("assistant".equals(message.getRole()) && message.getToolCalls() != null) {
                message.getToolCalls().stream().filter(call -> AskUserQuestionTool.NAME.equals(call.getName()))
                        .map(ToolCall::getId).forEach(questions::add);
            } else if ("tool".equals(message.getRole()) && questions.contains(message.getToolCallId())
                    && message.getContent() != null) {
                said.add(message.getContent());
            }
        }
    }

    /**
     * 도구 결과가 보인 컬럼 이름 — 결과 JSON 어디에 있든 {@code columns} 배열의 문자열이나 {@code name}. 일부만 알면 비운다: 압축
     * 요약으로 접혔거나 잘려서 읽을 수 없는 결과가 있으면, 남은 것만 실은 목록이 모델이 본 컬럼을 막는다.
     */
    static Set<String> contextColumns(List<LlmMessage> messages) {
        Set<String> found = new LinkedHashSet<>();
        for (LlmMessage message : messages == null ? List.<LlmMessage>of() : messages) {
            String content = message == null ? null : message.getContent();
            if (content == null) {
                continue;
            }
            if ("user".equals(message.getRole()) && (content.startsWith(ContextCompactor.SUMMARY_HEAD)
                    || content.startsWith(ContextCompactor.MID_TURN_SUMMARY_HEADER))) {
                return Set.of();
            }
            if ("tool".equals(message.getRole()) && content.contains("\"columns\"")) {
                try {
                    collectColumns(JsonMappers.DEFAULT.readTree(content), found);
                } catch (JsonProcessingException e) {
                    return Set.of();
                }
            }
        }
        return found;
    }

    private static void collectColumns(JsonNode node, Set<String> found) {
        if (node.isObject()) {
            for (JsonNode column : node.path("columns")) {
                String name = column.isTextual() ? column.asText() : column.path("name").asText("");
                if (!name.isBlank()) {
                    found.add(name);
                }
            }
        }
        node.forEach(child -> collectColumns(child, found));
    }

    /**
     * 모델이 이 호출에서 받은 글 가운데 사용자와 도구가 쓴 것에 든, 막을 수 있는 문자 체계의 글자 — 중복 없이. 모델 자신이 쓴 글은 빼서
     * 한 번 새어 나온 글자가 다음 호출의 예외가 되지 않게 한다: 앞선 답뿐 아니라 user 메시지로 실려 오는 압축 요약도 모델이 쓴 것이라
     * 그 안의 사람 말 원문만 본다. 이어받은 계획은 대화가 아니라 호출마다 붙는 것이라 여기 없다.
     */
    static String contextCharacters(List<LlmMessage> messages) {
        if (messages == null) {
            return "";
        }
        Set<Integer> found = new LinkedHashSet<>();
        for (LlmMessage message : messages) {
            if (message == null || "assistant".equals(message.getRole()) || message.getContent() == null) {
                continue;
            }
            List<String> written = "user".equals(message.getRole())
                    ? ContextCompactor.userMessagesOf(message.getContent())
                    : List.of(message.getContent());
            written.forEach(text -> text.codePoints()
                    .filter(cp -> cp > 0x7F && SCRIPTS.contains(Character.UnicodeScript.of(cp)))
                    .forEach(found::add));
        }
        return found.stream().map(cp -> new String(Character.toChars(cp))).collect(Collectors.joining());
    }
}
