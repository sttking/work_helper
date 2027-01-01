package com.daquv.quvi.service.guardrail;

import com.daquv.quvi.agent.common.tool.ToolCallGuard;
import com.daquv.quvi.util.PageBounds;
import com.daquv.quvi.util.Utf8Text;
import com.daquv.quvi.entity.GuardrailEvent;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.GuardrailEventRepository;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.guardrail.GuardrailDetectors.Finding;
import com.daquv.quvi.service.guardrail.GuardrailPolicyService.Document;
import com.daquv.quvi.service.guardrail.GuardrailPolicyService.Mode;
import com.daquv.quvi.service.mcp.server.McpSurface;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

/**
 * tool 인자와 결과를 검사하는 Guardrail 의 실행부 — MCP 표면에 온 바깥 agent 의 호출과 quvi 안의 agent 가 부르는 도구 호출이
 * 같은 정책을 지난다.
 *
 * <p>계약: Monitor 모드에서는 호출도 결과도 바꾸지 않는다 — 잡아서 이벤트만 남긴다. 이벤트에는 가려진 미리보기만 둔다.
 * 이 검사는 읽기 전용 SQL 검사·Access Rule·Tool Policy 를 대신하지 않는다: 그 결정적 관문들은 호출이 안으로 들어간 뒤에도
 * 그대로 서 있고, 여기는 그 앞의 첫 필터일 뿐이다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class GuardrailService {

    // 창 하나에 남기는 이벤트 수. 창은 (호출한 사람의 Universe, 잡은 규칙의 층) 이다 — 한 표를 같이 세면 한 Universe 의 시끄러운
    // 규칙이 다른 Universe 와 배포 규칙의 이벤트까지 밀어낸다.
    static final int RETENTION = 10_000;
    /** 사람 입력이 규칙과 이벤트에 보이는 tool 이름 — 규칙의 tools 에 이 이름을 두면 사람 입력만 고른다. */
    public static final String INPUT_TOOL = "UserInput";
    public static final String INPUT_FIELD = "text";
    /** Prefill Judge 가 남기는 Event·Audit Log 의 tool 이름 — 도구 호출이 아니라 모델 호출의 프롬프트다. */
    public static final String JUDGE_TOOL = "ModelPrompt";
    /** 탐지가 아니라 "패턴이 시간 안에 끝나지 못해 검사하지 못했다"는 이벤트의 동작 값 — 탐지 수에 세지 않는다. */
    static final String SKIPPED = "SKIPPED";
    private static final long SKIPPED_EVENT_INTERVAL_MILLIS = 60_000;
    private static final int PRUNE_EVERY = 200;
    private static final int SWEEP_CALLS_EVERY = 1000;
    private static final int PREVIEW_RADIUS = 40;
    private static final int COUNT_DAYS = 7;
    public static final int MAX_TEST_TEXT = 100_000;
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};

    private final GuardrailPolicyService policy;
    private final GuardrailScope scope;
    private final GuardrailEventRepository events;
    private final AuditLogService auditLogService;
    private final ObjectMapper objectMapper;

    private final Map<String, AtomicInteger> recorded = new ConcurrentHashMap<>();
    // 호출 빈도 규칙의 창 — instance 안의 메모리다. 여러 instance 배포에서는 instance 마다 센다. 키는 층·규칙·행위자다.
    final Map<String, Deque<Long>> calls = new ConcurrentHashMap<>();
    private final AtomicInteger rateChecks = new AtomicInteger();
    // 시간 초과로 검사하지 못한 규칙을 이벤트로 알리는 간격 — 안 끝나는 패턴 하나가 호출마다 쏟아 이벤트 표를 밀어내지 않게.
    private final Map<String, Long> skippedAt = new ConcurrentHashMap<>();
    // Prefill Judge 가 개인정보를 거절하는 (표면, Universe, 사람) 과 그 시각 — 그 agent 의 모델 호출이 판별을 실을 때마다 고쳐 쓴다.
    // 사람 입력은 모델 호출보다 먼저 검사하므로 지난 호출로 미리 안다. 모르면(재기동 뒤 첫 호출, 오래된 기록, 모르는 사람) 개인정보 글
    // 탐지기가 돈다. 사람을 빼고 Universe 로만 묶으면 안 된다 — 한 node 의 모델은 사람마다 다르다(사람이 고른 모델, Branch 의 node
    // 설정). 그러면 판별되는 모델을 쓰는 사람의 기록이 판별되지 않는 모델을 쓰는 같은 Universe 사람의 글 검사를 끈다.
    private final Map<String, Long> piiJudgedAt = new ConcurrentHashMap<>();
    static final long PII_JUDGED_MILLIS = 10 * 60_000;

    // ── 호출 경로 ───────────────────────────────────────────────────────────

    /**
     * tools/call 하나를 감싼다 — 인자를 검사한 뒤 {@code call} 을 부르고, 돌아온 결과를 검사한다. 배포 규칙을 먼저, 호출한 사람의
     * Universe 규칙을 다음에 대고, 층마다 자기 모드로 돈다.
     *
     * @param actor 인증된 행위자. 모르면 null — 배포 규칙만 걸린다
     * @param call  (가려졌을 수 있는) 인자로 실제 tool 을 부르는 일
     */
    public JsonNode guard(McpSurface surface, String actor, String tool, Map<String, Object> args,
                          Function<Map<String, Object>, JsonNode> call) {
        return guard(surface, actor, actor, tool, args, call);
    }

    /**
     * @param actor      인증된 행위자 — Universe 층과 호출 빈도 창을 정한다. 모르면 null
     * @param auditActor 이벤트와 거절의 Audit Log 줄에 남는 행위자. 사람 없이 그 사람의 token 으로 온 호출이면 실제로 부른 쪽이다
     */
    public JsonNode guard(McpSurface surface, String actor, String auditActor, String tool, Map<String, Object> args,
                          Function<Map<String, Object>, JsonNode> call) {
        return guard(surface.getServerName(), actor, auditActor, tool, args, call);
    }

    /**
     * quvi 안의 agent 가 부르는 도구 호출 하나를 감싸는 관문 — 이벤트와 규칙의 {@code <surface>:<tool>} 에는 {@code surface} 로 보인다.
     * 표면에서 이미 Guardrail 을 지난 호출(데이터 표면의 도구)에는 걸지 않는다: 한 호출이 이벤트 두 벌과 Mask 두 번을 받는다.
     */
    public ToolCallGuard forAgent(String surface) {
        return new AgentToolGuard(this, surface, objectMapper);
    }

    /**
     * 사람이 보낸 입력 하나를 모델에 가기 전에 검사한다 — Inbound 규칙에 tool {@value #INPUT_TOOL}, field {@value #INPUT_FIELD} 로
     * 보인다. 돌려준 글(Enforce 의 Mask 가 가렸을 수 있다)을 원문 대신 넘겨야 한다.
     *
     * @param actor 입력을 보낸 사람 — 그 사람의 Universe 규칙이 함께 걸린다. 모르면 null
     * @throws BusinessException Enforce 의 Block 에 걸렸을 때 — 걸린 글 없이 규칙 id 와 검출기만 말한다
     */
    public String inspectInput(String surface, String actor, String text) {
        return inspectInput(surface, actor, text, true);
    }

    /**
     * {@link #inspectInput} 이되 그 글을 표면의 agent 가 아니라 Prefill Judge 를 싣지 않은 모델 호출이 읽는다(따로 묻기) — 그 agent 의
     * Prefill Judge 가 개인정보를 거절해도 개인정보 글 규칙을 건다.
     *
     * @throws BusinessException Enforce 의 Block 에 걸렸을 때
     */
    public String inspectUnjudgedInput(String surface, String actor, String text) {
        return inspectInput(surface, actor, text, false);
    }

    private String inspectInput(String surface, String actor, String text, boolean readByAgent) {
        if (text == null || text.isEmpty()) return text;
        AtomicReference<String> passed = new AtomicReference<>();
        JsonNode refused = guard(surface, actor, actor, INPUT_TOOL, Map.of(INPUT_FIELD, text), sent -> {
            Object value = sent.get(INPUT_FIELD);
            passed.set(value == null ? "" : value.toString());
            return null;
        }, readByAgent);
        if (passed.get() == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    refused.path("content").path(0).path("text").asText());
        }
        return passed.get();
    }

    /** Prefill Judge 규칙 하나 — 그 규칙의 층과, 그 층이 Enforce 이고 동작이 Block 이라 걸리면 거절하는가. */
    public record JudgeRule(Long scope, String ruleId, GuardrailRule rule, boolean refuses) {}

    /**
     * 이 사람의 모델 호출에 걸리는 켜진 Prefill Judge 규칙 — 배포 층과 그 사람의 Universe 층. 없으면 빈 목록이다(모델 서버에 묻지 않는다).
     *
     * @param actor 모델 호출을 낸 사람 — 그 사람의 Universe 규칙이 함께 걸린다. 모르면 null
     */
    public List<JudgeRule> judgeRules(String actor) {
        List<JudgeRule> out = new ArrayList<>();
        addJudgeRules(out, null, policy.current(null));
        Long universeId = scope.universeOfActor(actor);
        if (universeId != null) addJudgeRules(out, universeId, policy.current(universeId));
        return out;
    }

    private static void addJudgeRules(List<JudgeRule> out, Long scope, Document doc) {
        boolean enforce = doc.mode() == Mode.ENFORCE;
        doc.rules().forEach((id, rule) -> {
            if (rule.enabled() && rule.detector() == GuardrailRule.Detector.PREFILL_JUDGE) {
                out.add(new JudgeRule(scope, id, rule, enforce && rule.action() == GuardrailRule.Action.BLOCK));
            }
        });
    }

    /**
     * 모델 서버가 프롬프트를 거절했다 — 그 종류를 판별한 규칙마다 Event 를 남기고, 막은 규칙으로 Audit Log 한 줄을 남긴 뒤 사람이 읽을
     * 거절 문장을 돌려준다. 걸린 글은 담지 않는다(모델 서버도 돌려주지 않는다).
     *
     * @param kinds 모델 서버가 거절한 종류(PII·INJECTION)
     */
    public String judgeRefused(String surface, String actor, String auditActor, List<JudgeRule> rules,
                               List<String> kinds) {
        Long universeId = scope.universeOfActor(actor);
        Context ctx = new Context(surface, orAnonymous(actor), orAnonymous(auditActor), JUDGE_TOOL, universeId);
        String blockedBy = null;
        for (JudgeRule r : rules) {
            List<String> named = r.rule().kinds() == null || r.rule().kinds().isEmpty()
                    ? GuardrailRule.JUDGE_KINDS : r.rule().kinds();
            List<String> hit = kinds.stream().filter(named::contains).toList();
            if (hit.isEmpty()) continue;
            Layer layer = new Layer(r.scope(), r.refuses() || isEnforce(r.scope()), List.of(), List.of());
            record(layer, r.ruleId(), r.rule(), ctx, "prefill judge: " + String.join(",", hit));
            if (r.refuses() && blockedBy == null) blockedBy = r.ruleId();
        }
        String rule = blockedBy == null ? "?" : blockedBy;
        auditLogService.recordAs(ctx.auditActor(), "tool." + JUDGE_TOOL, null, false,
                "Guardrail " + rule + ": " + GuardrailRule.Detector.PREFILL_JUDGE + " " + String.join(",", kinds), null);
        return "Guardrail 규칙에 걸려 모델이 이 요청을 처리하지 않았습니다: " + rule + " ("
                + GuardrailRule.Detector.PREFILL_JUDGE + ": " + String.join(", ", kinds) + "). 입력을 고쳐 다시 보내세요.";
    }

    /**
     * agent 의 모델 호출 하나가 Prefill Judge 를 실었는지 남긴다 — 개인정보를 거절하는 판별(Enforce 층의 Block)이었으면 그 표면에서
     * 같은 사람이 내는 호출에는 Inbound 개인정보 글 규칙 가운데 MASK 가 아닌 것을 걸지 않는다. 행위자를 모르면 남기지 않는다.
     */
    public void recordJudged(String surface, String actor, boolean pii) {
        if (surface == null || actor == null || actor.isBlank()) return;
        String key = judgedKey(surface, scope.universeOfActor(actor), actor);
        if (pii) piiJudgedAt.put(key, System.currentTimeMillis());
        else piiJudgedAt.remove(key);
    }

    private boolean piiJudged(String surface, Long universeId, String actor) {
        if (surface == null || actor == null || actor.isBlank()) return false;
        Long at = piiJudgedAt.get(judgedKey(surface, universeId, actor));
        return at != null && System.currentTimeMillis() - at <= PII_JUDGED_MILLIS;
    }

    private static String judgedKey(String surface, Long universeId, String actor) {
        return surface.toLowerCase(Locale.ROOT) + "|" + (universeId == null ? "" : universeId) + "|" + actor;
    }

    private boolean isEnforce(Long layerScope) {
        return policy.current(layerScope).mode() == Mode.ENFORCE;
    }

    JsonNode guard(String surface, String actor, String auditActor, String tool, Map<String, Object> args,
                   Function<Map<String, Object>, JsonNode> call) {
        return guard(surface, actor, auditActor, tool, args, call, true);
    }

    /** @param readByAgent 그 글을 표면의 agent 의 모델이 읽는가 — 아니면 그 agent 의 Prefill Judge 는 그 글을 재지 않는다 */
    private JsonNode guard(String surface, String actor, String auditActor, String tool, Map<String, Object> args,
                           Function<Map<String, Object>, JsonNode> call, boolean readByAgent) {
        Document deployment = policy.current(null);
        Long universeId = scope.universeOfActor(actor);
        Document own = universeId == null ? Document.EMPTY : policy.current(universeId);
        if (deployment.rules().isEmpty() && own.rules().isEmpty()) return call.apply(args);
        // 개인정보 글 탐지기는 Prefill Judge 가 개인정보를 거절하지 못하는 호출에만 선다 — 거절하는 모델이 읽을 글을 글로 다시 재지 않는다.
        boolean skipPii = readByAgent && piiJudged(surface, universeId, actor);
        List<Layer> layers = new ArrayList<>();
        layers.add(Layer.of(null, deployment, surface, tool, skipPii));
        if (universeId != null) layers.add(Layer.of(universeId, own, surface, tool, skipPii));
        layers.removeIf(Layer::isEmpty);
        if (layers.isEmpty()) return call.apply(args);

        Context ctx = new Context(surface, orAnonymous(actor), orAnonymous(auditActor), tool, universeId);
        Map<String, Object> sent = args == null ? Map.of() : args;
        if (layers.stream().anyMatch(l -> !l.inbound().isEmpty())) {
            ObjectNode tree = objectMapper.valueToTree(sent);
            boolean changed = false;
            for (Layer layer : layers) {
                Pass pass = run(layer, layer.inbound(), tree, Map.of(), ctx);
                if (pass.blockedBy != null) {
                    // 사람 입력의 거절은 그 사람이 읽는다 — agent 가 읽는 문장과 말을 가른다.
                    String message = INPUT_TOOL.equals(tool)
                            ? "Guardrail 규칙에 걸려 이 입력을 받지 않았습니다: " + caught(pass) + ". 입력을 고쳐 다시 보내세요."
                            : "Guardrail 규칙에 걸려 이 호출을 거절했습니다: " + caught(pass) + ". 입력을 고쳐 다시 호출하세요.";
                    return refusal(message, ctx, pass.blockedBy, pass.blockedDetector);
                }
                changed |= pass.changed;
            }
            if (changed) sent = objectMapper.convertValue(tree, MAP_TYPE);
        }
        JsonNode result = call.apply(sent);
        if (result == null || layers.stream().allMatch(l -> l.outbound().isEmpty())) return result;
        JsonNode tree = result.deepCopy();
        List<JsonText> jsonTexts = expandJsonTexts(tree);
        Map<JsonNode, String> wholes = new IdentityHashMap<>();
        jsonTexts.forEach(t -> wholes.put(t.parsed(), t.raw()));
        boolean changed = false;
        for (Layer layer : layers) {
            Pass pass = run(layer, layer.outbound(), tree, wholes, ctx);
            if (pass.blockedBy != null) {
                // tool 은 이미 돌아 제 줄을 남겼다 — 막힌 tool 줄을 더 쓰면 한 호출이 한 일과 막힌 일로 둘 다 읽힌다. 결과를 거둔 일은
                // Guardrail 이벤트가 남긴다. 부른 쪽이 실패로 읽고 다시 부르면 쓰기가 되풀이되니 이미 실행됐다고 알린다.
                return errorResult("Guardrail 규칙에 걸려 결과만 돌려주지 않습니다: " + caught(pass)
                        + ". 호출은 이미 실행됐습니다 — 같은 호출을 다시 하면 그 일이 한 번 더 일어납니다.");
            }
            changed |= pass.changed;
        }
        if (!changed) return result;
        for (JsonText t : jsonTexts) {
            // 고쳐지지 않은 칸은 원문 그대로 — 다시 쓰면 숫자 표기·공백이 달라진다.
            t.item().put("text", t.parsed().equals(t.pristine()) ? t.raw() : serialize(t.parsed()));
        }
        return tree;
    }

    /** 결과의 {@code content[*].text} 에 직렬화돼 담긴 JSON — 검사하는 동안만 펼쳐 둔다. */
    private record JsonText(ObjectNode item, String raw, JsonNode parsed, JsonNode pristine) {}

    // MCP tool 결과는 ToolResponse JSON 을 문자열 하나로 싣는다. 그대로 검사하면 Mask 가 JSON 을 깨고(따옴표 없는 숫자 자리에
    // 표지가 앉는다) 규칙의 fields 는 type·text 밖에 볼 수 없다 — 펼쳐서 실제 키와 문자열 값에 댄다.
    private List<JsonText> expandJsonTexts(JsonNode tree) {
        List<JsonText> out = new ArrayList<>();
        if (!(tree.path("content") instanceof ArrayNode content)) return out;
        for (JsonNode node : content) {
            if (!(node instanceof ObjectNode item) || !item.path("text").isTextual()) continue;
            String raw = item.get("text").asText();
            String head = raw.stripLeading();
            if (!head.startsWith("{") && !head.startsWith("[")) continue;
            JsonNode parsed;
            try {
                // 소수는 BigDecimal 그대로 읽어야 다시 쓸 때 표기(1.10)가 바뀌지 않는다. 뒤에 글이 붙으면 JSON 이 아니다.
                parsed = objectMapper.reader()
                        .with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS, DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                        .with(JsonNodeFactory.withExactBigDecimals(true))
                        .readTree(raw);
            } catch (JsonProcessingException e) {
                continue;
            }
            if (parsed == null || !parsed.isContainerNode()) continue;
            item.set("text", parsed);
            out.add(new JsonText(item, raw, parsed, parsed.deepCopy()));
        }
        return out;
    }

    private String serialize(JsonNode node) {
        try {
            return objectMapper.writeValueAsString(node);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Guardrail 이 가린 결과를 다시 쓰지 못했다", e);
        }
    }

    private static String orAnonymous(String actor) {
        return actor == null || actor.isBlank() ? "anonymous" : actor;
    }

    /** @param universeId 호출한 사람의 Universe. 없으면 null */
    private record Context(String surface, String actor, String auditActor, String tool, Long universeId) {}

    /** 정책의 한 층 — {@code scope} 가 null 이면 배포 규칙. */
    private record Layer(Long scope, boolean enforce, List<Map.Entry<String, GuardrailRule>> inbound,
                         List<Map.Entry<String, GuardrailRule>> outbound) {
        static Layer of(Long scope, Document doc, String surface, String tool, boolean skipPii) {
            return new Layer(scope, doc.mode() == Mode.ENFORCE,
                    applicable(doc, GuardrailRule.Direction.INBOUND, surface, tool, skipPii),
                    applicable(doc, GuardrailRule.Direction.OUTBOUND, surface, tool, skipPii));
        }

        boolean isEmpty() {
            return inbound.isEmpty() && outbound.isEmpty();
        }

        String key(String ruleId) {
            return (scope == null ? "d" : scope) + "|" + ruleId;
        }
    }

    private static final class Pass {
        boolean changed;
        String blockedBy;
        GuardrailRule.Detector blockedDetector;
    }

    /** @param wholes 펼쳐 둔 JSON 결과와 그 원문 — fields 없는 크기 규칙은 값 하나가 아니라 원문 전체의 길이를 잰다 */
    private Pass run(Layer layer, List<Map.Entry<String, GuardrailRule>> rules, JsonNode root, Map<JsonNode, String> wholes,
                     Context ctx) {
        Pass pass = new Pass();
        for (Map.Entry<String, GuardrailRule> entry : rules) {
            String id = entry.getKey();
            GuardrailRule rule = entry.getValue();
            if (rule.detector() == GuardrailRule.Detector.RATE) {
                int count = countCall(layer.key(id), ctx.actor(), rule.windowSeconds(), rule.limit());
                if (count > rule.limit()) {
                    record(layer, id, rule, ctx, count + " calls / " + rule.windowSeconds() + "s (limit " + rule.limit() + ")");
                    block(pass, layer, id, rule);
                }
                continue;
            }
            boolean recordedOnce = false;
            List<String> unfinished = new ArrayList<>();
            boolean size = rule.detector() == GuardrailRule.Detector.SIZE;
            // fields 를 단 크기 규칙은 그 키의 값을 잰다 — 원문 전체를 잴 때만 펼친 JSON 을 한 칸으로 본다.
            boolean whole = size && (rule.fields() == null || rule.fields().isEmpty());
            boolean cuts = cuts(rule);
            // 펼친 결과의 숫자 cell 도 본다 — 문자열 하나였을 때 잡히던 카드번호를 놓치지 않게. inbound 숫자 인자는 예전처럼 보지 않는다.
            boolean numbers = !size && rule.direction() == GuardrailRule.Direction.OUTBOUND;
            for (Slot slot : slotsOf(root, rule.fields(), whole ? wholes : Map.of(), numbers)) {
                String text = slot.text();
                List<Finding> findings = GuardrailDetectors.scan(rule, text, unfinished::add);
                if (findings.isEmpty()) continue;
                if (!recordedOnce) {
                    record(layer, id, rule, ctx, GuardrailDetectors.preview(text, findings, PREVIEW_RADIUS));
                    recordedOnce = true;
                }
                if (!layer.enforce()) continue;
                if (rule.action() == GuardrailRule.Action.BLOCK) {
                    block(pass, layer, id, rule);
                } else if (rule.action() == GuardrailRule.Action.MASK && cuts) {
                    slot.set(GuardrailDetectors.mask(text, findings));
                    pass.changed = true;
                }
            }
            if (!unfinished.isEmpty()) recordSkipped(layer, id, rule, ctx, unfinished);
        }
        return pass;
    }

    // 결과는 클라이언트가 파싱한다 — 결과 쪽 크기 규칙의 Mask(예전 버전에서 되살린 것)는 어느 칸도 자르지 않고 이벤트만 남긴다.
    private static boolean cuts(GuardrailRule rule) {
        return !(rule.detector() == GuardrailRule.Detector.SIZE && rule.direction() == GuardrailRule.Direction.OUTBOUND);
    }

    private static void block(Pass pass, Layer layer, String id, GuardrailRule rule) {
        if (layer.enforce() && rule.action() == GuardrailRule.Action.BLOCK && pass.blockedBy == null) {
            pass.blockedBy = id;
            pass.blockedDetector = rule.detector();
        }
    }

    // 호출한 쪽에는 규칙 id 와 검출기만 — 걸린 글은 담지 않는다.
    private static String caught(Pass pass) {
        return pass.blockedBy + " (" + pass.blockedDetector + ")";
    }

    private JsonNode refusal(String message, Context ctx, String ruleId, GuardrailRule.Detector detector) {
        // 입력을 읽고 막은 호출은 도구가 돌지 않아 도구 쪽 기록이 없다 — 막힌 쪽이 Audit Log 에 남아야 한다.
        auditLogService.recordAs(ctx.auditActor(), "tool." + ctx.tool(), null, false,
                "Guardrail " + ruleId + ": " + detector, null);
        return errorResult(message);
    }

    private JsonNode errorResult(String message) {
        ObjectNode result = objectMapper.createObjectNode();
        result.putArray("content").addObject().put("type", "text").put("text", message);
        result.put("isError", true);
        return result;
    }

    // 창에는 한도+1 개만 둔다 — "한도를 넘었나" 만 알면 되고, 막힌 호출까지 다 쌓으면 두들기는 행위자 하나가 창 길이 × 호출률만큼 든다.
    private int countCall(String ruleKey, String actor, int windowSeconds, int limit) {
        long now = System.currentTimeMillis();
        long from = now - windowSeconds * 1000L;
        Deque<Long> window = calls.computeIfAbsent(ruleKey + "|" + actor, k -> new ArrayDeque<>());
        int count;
        synchronized (window) {
            while (!window.isEmpty() && window.peekFirst() < from) window.pollFirst();
            window.addLast(now);
            while (window.size() > limit + 1) window.pollFirst();
            count = window.size();
        }
        if (rateChecks.incrementAndGet() % SWEEP_CALLS_EVERY == 0) sweepStale(now);
        return count;
    }

    // 호출을 멈춘 행위자와 지워진 규칙의 키는 아무도 다시 건드리지 않아 맵에 영영 남는다 — 가장 긴 창보다 오래 조용한 키를 걷는다.
    void sweepStale(long now) {
        long cutoff = now - GuardrailPolicyService.MAX_WINDOW_SECONDS * 1000L;
        calls.forEach((key, window) -> {
            synchronized (window) {
                if (window.isEmpty() || window.peekLast() < cutoff) calls.remove(key, window);
            }
        });
        skippedAt.values().removeIf(at -> now - at >= SKIPPED_EVENT_INTERVAL_MILLIS);
    }

    private static List<Map.Entry<String, GuardrailRule>> applicable(Document doc, GuardrailRule.Direction direction,
                                                                      String surface, String tool, boolean skipPii) {
        List<Map.Entry<String, GuardrailRule>> out = new ArrayList<>();
        for (Map.Entry<String, GuardrailRule> e : doc.rules().entrySet()) {
            GuardrailRule r = e.getValue();
            // Prefill Judge 는 가리지 못하고 결과가 모델에 닿기 전에는 읽지 못한다 — MASK 와 Outbound 규칙은 늘 돈다.
            if (skipPii && r.detector() == GuardrailRule.Detector.PII && direction == GuardrailRule.Direction.INBOUND
                    && r.action() != GuardrailRule.Action.MASK) continue;
            if (r.enabled() && r.direction() == direction && matchesTool(r, surface, tool)) out.add(e);
        }
        return out;
    }

    static boolean matchesTool(GuardrailRule rule, String surface, String tool) {
        if (rule.tools() == null || rule.tools().isEmpty()) return true;
        String bare = tool == null ? "" : tool.toLowerCase(Locale.ROOT);
        String qualified = surface == null ? bare : surface.toLowerCase(Locale.ROOT) + ":" + bare;
        for (String pattern : rule.tools()) {
            String p = pattern.toLowerCase(Locale.ROOT);
            if (p.equals("*")) return true;
            if (p.endsWith("*")) {
                String prefix = p.substring(0, p.length() - 1);
                if (bare.startsWith(prefix) || qualified.startsWith(prefix)) return true;
            } else if (p.equals(bare) || p.equals(qualified)) {
                return true;
            }
        }
        return false;
    }

    // ── 문자열 칸 ───────────────────────────────────────────────────────────

    /**
     * JSON 안의 문자열(또는 숫자) 값 하나 — 고치려면 부모에 다시 써야 한다. {@code whole} 이 있으면 펼쳐 둔 JSON 결과 전체를 원문으로 보는
     * 칸이라 {@link #set} 하면 안 된다.
     */
    private record Slot(JsonNode parent, String field, int index, String whole) {
        String text() {
            if (whole != null) return whole;
            return (parent instanceof ObjectNode o ? o.get(field) : parent.get(index)).asText();
        }

        void set(String value) {
            if (parent instanceof ObjectNode o) o.put(field, value);
            else ((ArrayNode) parent).set(index, TextNode.valueOf(value));
        }
    }

    /**
     * @param wholes  하나의 칸으로 볼 펼친 JSON 과 그 원문 — 여기 든 node 안으로는 들어가지 않는다
     * @param numbers 숫자 값도 칸으로 보는가 — 가리면 그 자리는 문자열이 된다
     */
    private static List<Slot> slotsOf(JsonNode root, List<String> fields, Map<JsonNode, String> wholes, boolean numbers) {
        List<Slot> out = new ArrayList<>();
        collect(root, null, fields, wholes, numbers, out);
        return out;
    }

    private static void collect(JsonNode node, String key, List<String> fields, Map<JsonNode, String> wholes,
                                boolean numbers, List<Slot> out) {
        if (node instanceof ObjectNode obj) {
            obj.fieldNames().forEachRemaining(name -> {
                JsonNode child = obj.get(name);
                if (child.isTextual() || numbers && child.isNumber() || wholes.containsKey(child)) {
                    if (fieldAllowed(name, fields)) out.add(new Slot(obj, name, -1, wholes.get(child)));
                } else {
                    collect(child, name, fields, wholes, numbers, out);
                }
            });
        } else if (node instanceof ArrayNode arr) {
            for (int i = 0; i < arr.size(); i++) {
                JsonNode child = arr.get(i);
                if (child.isTextual() || numbers && child.isNumber() || wholes.containsKey(child)) {
                    if (fieldAllowed(key, fields)) out.add(new Slot(arr, null, i, wholes.get(child)));
                } else {
                    collect(child, key, fields, wholes, numbers, out);
                }
            }
        }
    }

    private static boolean fieldAllowed(String key, List<String> fields) {
        return fields == null || fields.isEmpty() || (key != null && fields.stream().anyMatch(key::equalsIgnoreCase));
    }

    // ── 이벤트 ──────────────────────────────────────────────────────────────

    private void recordSkipped(Layer layer, String ruleId, GuardrailRule rule, Context ctx, List<String> unfinished) {
        long now = System.currentTimeMillis();
        Long last = skippedAt.get(layer.key(ruleId));
        if (last != null && now - last < SKIPPED_EVENT_INTERVAL_MILLIS) return;
        skippedAt.put(layer.key(ruleId), now);
        // 이벤트는 분당 하나뿐이다 — 끝나지 못한 패턴이 있으면 상한 초과보다 먼저 그 패턴을 적는다. 뒤쪽을 안 읽은 것보다 읽은
        // 앞쪽에서도 아무것도 못 잡은 것이 더 크다.
        String pattern = unfinished.stream().filter(u -> !GuardrailDetectors.SCAN_CAP.equals(u)).findFirst().orElse(null);
        boolean capped = unfinished.contains(GuardrailDetectors.SCAN_CAP);
        String cap = "검사 상한 초과 — 앞 " + GuardrailDetectors.MAX_SCAN_CHARS + "자만 검사";
        log.warn("Guardrail 가 글 전체를 검사하지 못했다({}): rule={} universe={} tool={}",
                pattern == null ? "상한 초과" : capped ? "패턴 시간 초과, 상한 초과" : "패턴 시간 초과",
                ruleId, layer.scope(), ctx.tool());
        record(layer, ruleId, rule, ctx, SKIPPED, pattern == null
                ? cap
                : "패턴 시간 초과 — " + cut(pattern, 150) + (capped ? " / " + cap : ""));
    }

    private void record(Layer layer, String ruleId, GuardrailRule rule, Context ctx, String preview) {
        record(layer, ruleId, rule, ctx, rule.action().name(), preview);
    }

    private void record(Layer layer, String ruleId, GuardrailRule rule, Context ctx, String action, String preview) {
        try {
            events.save(GuardrailEvent.builder()
                    .occurredAt(LocalDateTime.now())
                    .ruleId(ruleId)
                    .direction(rule.direction().name())
                    .detector(rule.detector().name())
                    .action(action)
                    // 자르지 못하는 Mask 와 검사 못 한 규칙은 Enforce 에서도 일어나지 않았다 — 적용됨으로 읽히면 결과가 막히거나
                    // 잘렸다고 믿는다.
                    .enforced(layer.enforce() && !SKIPPED.equals(action)
                            && (rule.action() != GuardrailRule.Action.MASK || cuts(rule)))
                    .surface(ctx.surface())
                    .tool(cut(ctx.tool(), 200))
                    .actor(cut(ctx.auditActor(), 100))
                    .preview(cut(preview, 400))
                    .universeId(ctx.universeId())
                    .ruleUniverseId(layer.scope())
                    .build());
            // 창마다 따로 센다 — 한 수로 세면 드문 창은 PRUNE_EVERY 번째 차례를 만나지 못해 끝없이 쌓인다.
            String window = ctx.universeId() + ":" + layer.scope();
            if (recorded.computeIfAbsent(window, k -> new AtomicInteger()).incrementAndGet() % PRUNE_EVERY == 0) {
                prune(ctx.universeId(), layer.scope(), RETENTION);
            }
        } catch (RuntimeException e) {
            // 기록이 실패해도 호출은 막지 않는다 — 다만 보이게 한다.
            log.error("Guardrail 이벤트를 남기지 못했다: rule={} tool={}", ruleId, ctx.tool(), e);
        }
    }

    void prune(Long universeId, Long ruleUniverseId, int keep) {
        List<Long> oldestKept = events.idsInWindowNewestFirst(universeId, ruleUniverseId, PageRequest.of(keep - 1, 1));
        if (!oldestKept.isEmpty()) events.deleteInWindowBelow(universeId, ruleUniverseId, oldestKept.get(0));
    }

    // max 는 컬럼 폭(바이트)이다 — 한글이 흔한 preview 를 글자 수로 자르면 Oracle 에서 폭을 넘고, record 의 catch 가 삼켜
    // Guardrail 이 잡은 기록이 통째로 사라진다.
    private static String cut(String s, int max) {
        return Utf8Text.truncateToBytes(s, max);
    }

    /**
     * @param ruleUniverseId   잡은 규칙이 Universe 규칙이면 그 Universe, 배포 규칙이면 null
     * @param ruleUniverseName 그 Universe 의 이름. 배포 규칙이거나 Universe 가 해체되어 없으면 null
     */
    public record EventView(Long id, LocalDateTime occurredAt, String ruleId, Long ruleUniverseId, String ruleUniverseName,
                            String direction, String detector, String action, boolean enforced, String surface, String tool,
                            String actor, String preview, boolean falsePositive) {}

    public record EventPage(List<EventView> rows, long totalElements, int totalPages) {}

    /**
     * 보는 사람의 범위 안 이벤트. System Admin 은 전부, 그 밖에는 자기 Universe 사람의 호출만.
     *
     * @param layer 규칙으로 거를 때 그 규칙의 층({@link GuardrailScope#DEPLOYMENT}·{@link GuardrailScope#UNIVERSE}). ruleId 가 비면 무시한다
     */
    @Transactional(readOnly = true)
    public EventPage events(GuardrailScope.Viewer viewer, String layer, String ruleId, int page, int size) {
        PageRequest paging = PageBounds.of(Math.max(0, page), Math.min(Math.max(1, size), 200));
        boolean all = viewer.deploymentWide();
        Long u = viewer.universeId();
        if (!all && u == null) return new EventPage(List.of(), 0, 0);
        Page<GuardrailEvent> found;
        if (ruleId == null || ruleId.isBlank()) {
            found = all ? events.findAllByOrderByGuardrailEventIdDesc(paging)
                    : events.findByUniverseIdOrderByGuardrailEventIdDesc(u, paging);
        } else if (GuardrailScope.UNIVERSE.equals(layer)) {
            if (u == null) return new EventPage(List.of(), 0, 0);
            found = all ? events.findByRuleIdAndRuleUniverseIdOrderByGuardrailEventIdDesc(ruleId, u, paging)
                    : events.findByUniverseIdAndRuleIdAndRuleUniverseIdOrderByGuardrailEventIdDesc(u, ruleId, u, paging);
        } else {
            found = all ? events.findByRuleIdAndRuleUniverseIdIsNullOrderByGuardrailEventIdDesc(ruleId, paging)
                    : events.findByUniverseIdAndRuleIdAndRuleUniverseIdIsNullOrderByGuardrailEventIdDesc(u, ruleId, paging);
        }
        Map<Long, String> names = scope.universeNames(
                found.getContent().stream().map(GuardrailEvent::getRuleUniverseId).toList());
        return new EventPage(found.getContent().stream().map(e -> view(e, names)).toList(),
                found.getTotalElements(), found.getTotalPages());
    }

    /** 보는 사람의 범위 밖 Event 는 없는 것과 같다 — 다른 Universe 의 Event 가 있는지도 알리지 않는다. */
    @Transactional(readOnly = true)
    public EventView event(GuardrailScope.Viewer viewer, Long id) {
        GuardrailEvent event = visible(viewer, id);
        return view(event, scope.universeNames(Collections.singletonList(event.getRuleUniverseId())));
    }

    @Transactional
    public EventView markFalsePositive(GuardrailScope.Viewer viewer, Long id, boolean falsePositive) {
        GuardrailEvent event = visible(viewer, id);
        event.setFalsePositive(falsePositive);
        GuardrailEvent saved = events.save(event);
        return view(saved, scope.universeNames(Collections.singletonList(saved.getRuleUniverseId())));
    }

    private GuardrailEvent visible(GuardrailScope.Viewer viewer, Long id) {
        return events.findById(id)
                .filter(e -> viewer.sees(e.getUniverseId()))
                .orElseThrow(() -> new BusinessException(ExceptionMessage.INVALID_INPUT, "이벤트가 없습니다: " + id));
    }

    private static EventView view(GuardrailEvent e, Map<Long, String> universeNames) {
        return new EventView(e.getGuardrailEventId(), e.getOccurredAt(), e.getRuleId(), e.getRuleUniverseId(),
                e.getRuleUniverseId() == null ? null : universeNames.get(e.getRuleUniverseId()), e.getDirection(),
                e.getDetector(), e.getAction(), e.isEnforced(), e.getSurface(), e.getTool(), e.getActor(),
                e.getPreview(), e.isFalsePositive());
    }

    // ── 정책 화면 ───────────────────────────────────────────────────────────

    public record RuleRow(String id, GuardrailRule rule, long detections, long falsePositives) {}

    /** 규칙은 아니지만 늘 켜져 있는 관문 — 화면이 보여 주기만 한다. */
    public record AlwaysOn(String id) {}

    /** 정책 한 층. @param universeId 배포 층이면 null */
    public record LayerView(Long universeId, String universeName, Mode mode, List<RuleRow> rules, boolean editable) {}

    /** @param universe 보는 사람이 선 Universe 의 층. 선 Universe 가 없으면 null */
    public record Overview(LayerView deployment, LayerView universe, List<AlwaysOn> alwaysOn, int countDays) {}

    /** 탐지 수는 보는 사람이 볼 수 있는 이벤트로만 센다 — 다른 조직의 호출 수도 그 조직의 것이다. */
    @Transactional(readOnly = true)
    public Overview overview(GuardrailScope.Viewer viewer) {
        LocalDateTime since = LocalDateTime.now().minusDays(COUNT_DAYS);
        List<Object[]> rows = viewer.deploymentWide() ? events.countsSince(since)
                : viewer.universeId() == null ? List.of() : events.countsSinceIn(since, viewer.universeId());
        Map<String, long[]> counts = new HashMap<>();
        for (Object[] row : rows) {
            counts.put(countKey((Long) row[1], (String) row[0]), new long[]{((Number) row[2]).longValue(),
                    row[3] == null ? 0 : ((Number) row[3]).longValue()});
        }
        LayerView deployment = layerView(null, null, policy.read(null), counts, viewer.deploymentWide());
        LayerView universe = viewer.universeId() == null ? null
                : layerView(viewer.universeId(), scope.universeNames(List.of(viewer.universeId())).get(viewer.universeId()),
                        policy.read(viewer.universeId()), counts, true);
        return new Overview(deployment, universe, List.of(new AlwaysOn("read-only-sql")), COUNT_DAYS);
    }

    private static LayerView layerView(Long scope, String universeName, Document doc, Map<String, long[]> counts,
                                       boolean editable) {
        List<RuleRow> rows = new ArrayList<>();
        new TreeMap<>(doc.rules()).forEach((id, rule) -> {
            long[] c = counts.getOrDefault(countKey(scope, id), new long[]{0, 0});
            rows.add(new RuleRow(id, rule, c[0], c[1]));
        });
        return new LayerView(scope, universeName, doc.mode(), rows, editable);
    }

    private static String countKey(Long scope, String ruleId) {
        return (scope == null ? "d" : scope) + "|" + ruleId;
    }

    // ── 시험 ────────────────────────────────────────────────────────────────

    public record TestRequest(GuardrailRule.Direction direction, String tool, String field, String text) {}

    /**
     * @param start   시험 문장(사람이 친 그대로)에서의 자리 — 앞 규칙의 Mask 가 바꾼 글이 아니다. 표식 안에서 찾았으면 그 표식이
     *                가린 자리 전체다
     * @param matched 규칙이 실제로 본 글에서 찾은 내용 — Enforce 층 앞 규칙의 표식이 섞여 있을 수 있다
     */
    public record Hit(int start, int end, String kind, String matched) {}

    /**
     * @param universeId 규칙의 층 — 배포 규칙이면 null. @param enforced 그 층의 모드가 Enforce 인가
     * @param measured   입력 크기 규칙이 잰 글자 수 — 앞 Enforce 층의 Mask 를 거친 글이라 시험 문장의 길이와 다를 수 있다.
     *                   다른 탐지기이거나 건너뛴 규칙이면 null
     * @param limit      규칙의 설정값(limit·windowSeconds·kinds)을 그대로 싣는다 — 화면이 걸리지 않은 까닭을 잰 값과 나란히 보인다
     */
    public record RuleResult(String ruleId, Long universeId, boolean enforced, GuardrailRule.Detector detector,
                             GuardrailRule.Action action, boolean skipped, String note, List<Hit> hits,
                             Integer measured, Integer limit, Integer windowSeconds, List<String> kinds) {}

    /**
     * @param verdict   걸린 규칙들의 가장 센 판정(PASS·FLAG·MASK·BLOCK) — Monitor 층의 규칙도 세므로 effective 보다 약하지 않다
     * @param effective 지금 모드에서 실제로 일어나는 일 — Enforce 인 층의 규칙만 센다
     * @param passed    실제로 넘어갈 내용. 막히면 null
     */
    public record TestResult(String verdict, String effective, String passed, List<RuleResult> rules) {}

    /**
     * 문장 하나를 보는 사람에게 걸리는 규칙(배포 규칙과 그 사람의 Universe 규칙)에 대어 본다 — 그 Universe 사람의 호출이 받을 검사와
     * 같다. 이벤트도, 호출 빈도 창도 건드리지 않는다.
     */
    public TestResult test(GuardrailScope.Viewer viewer, TestRequest request) {
        if (request == null || request.direction() == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "방향이 없습니다");
        }
        String text = request.text() == null ? "" : request.text();
        if (text.length() > MAX_TEST_TEXT) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "시험 문장은 " + MAX_TEST_TEXT + "자까지입니다");
        }
        Map<Long, Document> layers = new LinkedHashMap<>();
        layers.put(null, policy.read(null));
        if (viewer.universeId() != null) layers.put(viewer.universeId(), policy.read(viewer.universeId()));
        boolean toolGiven = request.tool() != null && !request.tool().isBlank();
        EvalTarget target = toolGiven ? evalTargetOf(request.tool()) : null;
        List<RuleResult> results = new ArrayList<>();
        String enforcedText = text;
        TypedOffsets offsets = TypedOffsets.of(text);
        GuardrailRule.Action worst = null;
        GuardrailRule.Action worstEnforced = null;
        boolean blocked = false;
        for (Map.Entry<Long, Document> layer : layers.entrySet()) {
            Long layerScope = layer.getKey();
            boolean enforce = layer.getValue().mode() == Mode.ENFORCE;
            for (Map.Entry<String, GuardrailRule> e : new TreeMap<>(layer.getValue().rules()).entrySet()) {
                GuardrailRule rule = e.getValue();
                if (!rule.enabled() || rule.direction() != request.direction()) continue;
                if (toolGiven && !matchesTool(rule, target.surface(), target.tool())) {
                    results.add(ruleResult(e.getKey(), layerScope, enforce, rule, true, "tool", List.of(), null));
                    continue;
                }
                if (request.field() != null && !request.field().isBlank() && !fieldAllowed(request.field(), rule.fields())) {
                    results.add(ruleResult(e.getKey(), layerScope, enforce, rule, true, "field", List.of(), null));
                    continue;
                }
                if (rule.detector() == GuardrailRule.Detector.RATE) {
                    results.add(ruleResult(e.getKey(), layerScope, enforce, rule, true, "rate", List.of(), null));
                    continue;
                }
                // 판정은 모델 서버가 모델의 hidden state 로 한다 — 글만으로는 돌릴 수 없으니 "없음"(통과)으로 보이면 거짓이다.
                if (rule.detector() == GuardrailRule.Detector.PREFILL_JUDGE) {
                    results.add(ruleResult(e.getKey(), layerScope, enforce, rule, true, "judge", List.of(), null));
                    continue;
                }
                // 실제 호출에서 Monitor 층의 Mask 는 글을 바꾸지 않는다 — 어느 층의 규칙이든 Enforce 층의 Mask 만 거친 글에서 찾아야
                // 화면의 걸림이 실제 이벤트와 같고 판정이 실제로 일어나는 일보다 약해지지 않는다.
                String scanned = enforcedText;
                TypedOffsets scannedOffsets = offsets;
                List<String> unfinished = new ArrayList<>();
                List<Finding> findings = GuardrailDetectors.scan(rule, scanned, unfinished::add);
                List<Hit> hits = findings.stream()
                        .map(f -> scannedOffsets.hit(f, scanned)).toList();
                Integer measured = rule.detector() == GuardrailRule.Detector.SIZE ? scanned.length() : null;
                // 실제 호출에서 자르지 못하는 Mask 는 이벤트만 남긴다 — Flag 와 같은 일이니 판정도 Flag 로 센다.
                boolean noCut = rule.action() == GuardrailRule.Action.MASK && !cuts(rule);
                GuardrailRule.Action action = noCut ? GuardrailRule.Action.FLAG : rule.action();
                results.add(ruleResult(e.getKey(), layerScope, enforce, rule, false,
                        !unfinished.isEmpty() ? "budget" : noCut ? "no-cut" : null, hits, measured));
                if (findings.isEmpty()) continue;
                if (worst == null || action.ordinal() < worst.ordinal()) worst = action;
                if (!enforce) continue;
                if (worstEnforced == null || action.ordinal() < worstEnforced.ordinal()) worstEnforced = action;
                if (action == GuardrailRule.Action.BLOCK) blocked = true;
                else if (action == GuardrailRule.Action.MASK) {
                    enforcedText = GuardrailDetectors.mask(enforcedText, findings);
                    offsets = offsets.afterMask(findings);
                }
            }
        }
        String verdict = worst == null ? "PASS" : worst.name();
        String effective = worstEnforced == null ? "PASS" : worstEnforced.name();
        return new TestResult(verdict, effective, blocked ? null : enforcedText, results);
    }

    private static RuleResult ruleResult(String ruleId, Long scope, boolean enforce, GuardrailRule rule, boolean skipped,
                                         String note, List<Hit> hits, Integer measured) {
        return new RuleResult(ruleId, scope, enforce, rule.detector(), rule.action(), skipped, note, hits,
                measured, rule.limit(), rule.windowSeconds(), rule.kinds());
    }

    // 앞 규칙의 Mask 가 글 길이를 바꾸므로 뒤 규칙이 찾은 자리는 그대로는 시험 문장의 자리가 아니다 — 가린 글의 글자마다 시험 문장의
    // 어느 구간에서 왔는지 들고 다니다 되돌린다. 표식 글자는 그것이 가린 구간 전체를 가리킨다.
    private record TypedOffsets(int[] from, int[] to, int typedLength) {
        static TypedOffsets of(String typed) {
            int[] from = new int[typed.length()];
            int[] to = new int[typed.length()];
            for (int i = 0; i < from.length; i++) {
                from[i] = i;
                to[i] = i + 1;
            }
            return new TypedOffsets(from, to, typed.length());
        }

        // findings 는 scan 이 합쳐 돌려준 것이라 겹치지 않고 앞에서부터 놓여 있다.
        TypedOffsets afterMask(List<Finding> findings) {
            int length = from.length;
            for (Finding f : findings) length += GuardrailDetectors.marker(f).length() - (f.end() - f.start());
            int[] nextFrom = new int[length];
            int[] nextTo = new int[length];
            int read = 0;
            int write = 0;
            for (Finding f : findings) {
                int kept = f.start() - read;
                System.arraycopy(from, read, nextFrom, write, kept);
                System.arraycopy(to, read, nextTo, write, kept);
                write += kept;
                int coveredFrom = f.end() > f.start() ? from[f.start()] : point(f.start());
                int coveredTo = f.end() > f.start() ? to[f.end() - 1] : coveredFrom;
                for (int i = 0; i < GuardrailDetectors.marker(f).length(); i++, write++) {
                    nextFrom[write] = coveredFrom;
                    nextTo[write] = coveredTo;
                }
                read = f.end();
            }
            System.arraycopy(from, read, nextFrom, write, from.length - read);
            System.arraycopy(to, read, nextTo, write, to.length - read);
            return new TypedOffsets(nextFrom, nextTo, typedLength);
        }

        Hit hit(Finding f, String scanned) {
            String matched = scanned.substring(f.start(), f.end());
            if (f.end() <= f.start()) return new Hit(point(f.start()), point(f.start()), f.kind(), matched);
            return new Hit(from[f.start()], to[f.end() - 1], f.kind(), matched);
        }

        // 빈 매칭(운영자 정규식이 빈 문자열에 맞을 때)은 글자가 없어 바로 뒤 글자가 온 자리(끝이면 문장 끝)로 둔다.
        private int point(int at) {
            return at < from.length ? from[at] : typedLength;
        }
    }

    private record EvalTarget(String surface, String tool) {}

    // 실제 호출은 표면(MCP 서버 이름이나 tool 을 부르는 agent 의 node 이름)에서 오므로 규칙의 tool 이 맨 이름과 `<표면>:<tool>` 양쪽에
    // 대어진다. 시험 문장엔 표면이 없으니 적힌 이름의 표면 접두사로 고르고, 접두사가 없거나 표면이 아니면 바깥 agent 와 Orchestrator 가
    // 함께 지나는 데이터 표면에서 부른 것으로 본다.
    private static EvalTarget evalTargetOf(String typed) {
        String trimmed = typed.trim();
        int sep = trimmed.indexOf(ToolPolicyService.SURFACE_SEPARATOR);
        if (sep > 0) {
            String surface = surfaceNamed(trimmed.substring(0, sep).trim());
            if (surface != null) {
                return new EvalTarget(surface, trimmed.substring(sep + ToolPolicyService.SURFACE_SEPARATOR.length()).trim());
            }
        }
        return new EvalTarget(McpSurface.DATA.getServerName(), trimmed);
    }

    private static String surfaceNamed(String name) {
        for (McpSurface s : McpSurface.PATHS) {
            if (s.getServerName().equalsIgnoreCase(name)) return s.getServerName();
        }
        for (NodeType node : NodeType.values()) {
            if (node.isToolCalling() && node.getNodeName().equalsIgnoreCase(name)) return node.getNodeName();
        }
        return null;
    }
}
