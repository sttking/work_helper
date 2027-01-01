package com.daquv.quvi.service.guardrail;

import com.daquv.quvi.entity.SchedulerLock;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService;
import com.daquv.quvi.service.checkpoint.VersionItem;
import com.daquv.quvi.service.checkpoint.VersionItemKind;
import com.daquv.quvi.service.checkpoint.VersionState;
import com.daquv.quvi.service.mcp.McpToolRegistry;
import com.daquv.quvi.service.scheduler.NamedLock;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;

/**
 * MCP Guardrail 정책 — 규칙 묶음과 Monitor/Enforce 스위치. 두 층이다: 배포 규칙(scope {@code null}, System Admin 이 쓴다)은 모든
 * 호출에 걸리고, Universe 규칙(scope = universeId, 그 Universe 의 운영자가 쓴다)은 그 Universe 사람의 호출에 더해진다. 모드는 층마다
 * 따로다. Universe 는 배포 규칙을 풀 수 없다 — 배포 규칙이 곧 하한이다.
 *
 * <p>아무 규칙도 두지 않은 층은 종전과 같다 — 규칙이 없으면 검사 경로가 호출을 그대로 통과시킨다. 모드의 기본은 Monitor 다.
 * Tool Policy 처럼 text_store 한 칸(층마다)에 두고, 매 호출마다 읽지 않도록 잠깐 들고 있는다 —
 * 여러 instance 배포에서는 다른 instance 가 {@link #CACHE_MILLIS} 안에 따라온다.
 */
@Service
public class GuardrailPolicyService {

    static final String ENTITY_ID = "deployment";
    static final String FIELD = "body";
    private static final String UNIVERSE_PREFIX = "universe-";
    static final long CACHE_MILLIS = 30_000;
    public static final int MAX_RULES = 100;
    public static final int MAX_WINDOW_SECONDS = 3600;
    private static final Pattern ID = Pattern.compile("[a-z0-9][a-z0-9-]{0,39}");
    private static final int MAX_LIST = 50;
    private static final int MAX_NAME = 200;

    public enum Mode { MONITOR, ENFORCE }

    public record Document(Mode mode, Map<String, GuardrailRule> rules) {
        static final Document EMPTY = new Document(Mode.MONITOR, Map.of());
    }

    private final TextStoreService textStoreService;
    private final ObjectMapper objectMapper;
    private final CheckpointVersionService versions;
    private final NamedLock namedLock;

    private record Cached(Document doc, long at) {}

    private final Map<String, Cached> cache = new ConcurrentHashMap<>();
    private final Object cacheLock = new Object();
    // 층마다 비울 때마다 올린다 — load 를 시작한 뒤에 비워졌다면 그 load 의 결과는 옛 값일 수 있어 들이지 않는다. cacheLock 안에서만 바꾼다.
    private final Map<String, Long> generations = new HashMap<>();

    public GuardrailPolicyService(TextStoreService textStoreService, ObjectMapper objectMapper,
                                  CheckpointVersionService versions, NamedLock namedLock) {
        this.textStoreService = textStoreService;
        this.objectMapper = objectMapper;
        this.versions = versions;
        this.namedLock = namedLock;
    }

    /** 이 층의 text_store 칸. 배포 규칙은 종전 칸 그대로라 이미 있는 정책이 배포 규칙이 된다. */
    public static String entityIdOf(Long scope) {
        return scope == null ? ENTITY_ID : UNIVERSE_PREFIX + scope;
    }

    /** 호출 경로가 읽는 것 — 짧게 들고 있는 사본. */
    public Document current(Long scope) {
        String key = entityIdOf(scope);
        Cached c = cache.get(key);
        if (c == null || System.currentTimeMillis() - c.at() > CACHE_MILLIS) {
            long startedAt;
            synchronized (cacheLock) {
                startedAt = generations.getOrDefault(key, 0L);
            }
            Document doc = load(scope);
            synchronized (cacheLock) {
                if (generations.getOrDefault(key, 0L) == startedAt) {
                    cache.put(key, new Cached(doc, System.currentTimeMillis()));
                }
            }
            return doc;
        }
        return c.doc();
    }

    @Transactional(readOnly = true)
    public Document read(Long scope) {
        return load(scope);
    }

    @Transactional
    public Document setMode(Long scope, Mode mode) {
        if (mode == null) throw invalid("모드가 없습니다");
        lock();
        Document doc = load(scope);
        return write(scope, new Document(mode, doc.rules()));
    }

    @Transactional
    public Document put(Long scope, String id, GuardrailRule rule) {
        lock();
        Document doc = load(scope);
        if (!doc.rules().containsKey(id) && doc.rules().size() >= MAX_RULES) {
            throw invalid("규칙은 " + MAX_RULES + "개까지 둘 수 있습니다");
        }
        Map<String, GuardrailRule> rules = new TreeMap<>(doc.rules());
        rules.put(checkId(id), normalize(rule));
        return write(scope, new Document(doc.mode(), rules));
    }

    @Transactional
    public Document remove(Long scope, String id) {
        lock();
        Document doc = load(scope);
        Map<String, GuardrailRule> rules = new TreeMap<>(doc.rules());
        rules.remove(id);
        return write(scope, new Document(doc.mode(), rules));
    }

    /**
     * MCP Server 의 alias 가 바뀌면 모든 층의 규칙이 그 서버 tool 을 고른 이름({@code alias__원격이름}·{@code alias__*}, 표면을
     * 단 것 포함)을 새 alias 로 옮긴다 — 안 옮기면 그 규칙이 그 서버의 호출을 더는 보지 않는다. alias 를 바꾸는 쪽과 같은
     * transaction 에서 부른다.
     *
     * @param otherAliases 이 서버를 뺀 나머지 MCP Server·Webhook 의 alias — 그 서버를 고른 이름은 옮기지 않는다
     */
    @Transactional
    public void renameMcpServerTools(String oldAlias, String newAlias, Collection<String> otherAliases) {
        if (oldAlias == null || oldAlias.isBlank() || newAlias == null || newAlias.isBlank()
                || oldAlias.equals(newAlias)) {
            return;
        }
        int prefixLength = McpToolRegistry.namespacedName(oldAlias, "").length();
        UnaryOperator<String> rename = pattern -> {
            // tool 이름에는 ':' 가 들 수 없다 — 첫 ':' 앞이 표면이다.
            int separator = pattern.indexOf(':');
            String surface = separator < 0 ? "" : pattern.substring(0, separator + 1);
            String tool = pattern.substring(surface.length());
            return McpToolRegistry.ownedBy(tool, oldAlias, otherAliases)
                    ? surface + McpToolRegistry.namespacedName(newAlias, tool.substring(prefixLength)) : pattern;
        };
        lock();
        List<Long> scopes = new ArrayList<>();
        scopes.add(null);
        for (String entityId : textStoreService.listEntityIdsByPrefix(TextStoreEntityType.GUARDRAIL, UNIVERSE_PREFIX)) {
            scopes.add(Long.valueOf(entityId.substring(UNIVERSE_PREFIX.length())));
        }
        for (Long scope : scopes) {
            Document doc = load(scope);
            Map<String, GuardrailRule> rules = new TreeMap<>(doc.rules());
            boolean changed = false;
            for (Map.Entry<String, GuardrailRule> e : doc.rules().entrySet()) {
                GuardrailRule r = e.getValue();
                if (r.tools() == null || r.tools().isEmpty()) continue;
                List<String> tools = r.tools().stream().map(rename).distinct().toList();
                if (tools.equals(r.tools())) continue;
                rules.put(e.getKey(), new GuardrailRule(r.direction(), r.detector(), r.action(), r.enabled(), tools,
                        r.fields(), r.limit(), r.windowSeconds(), r.patterns(), r.label(), r.kinds()));
                changed = true;
            }
            if (changed) write(scope, new Document(doc.mode(), rules));
        }
    }

    /**
     * 처음 쓰는 사람을 위한 시작 묶음 — 이미 있는 규칙은 건드리지 않고, 전부 Flag 라 호출을 바꾸지 않는다.
     * 막을지 가릴지는 이벤트를 보고 운영자가 올린다.
     */
    @Transactional
    public Document addStarterRules(Long scope) {
        lock();
        Document doc = load(scope);
        Map<String, GuardrailRule> missing = missingStarterRules(doc.rules());
        if (exceedsMaxRules(doc.rules(), missing)) {
            throw invalid("규칙은 " + MAX_RULES + "개까지 둘 수 있습니다");
        }
        Map<String, GuardrailRule> rules = new TreeMap<>(doc.rules());
        rules.putAll(missing);
        return write(scope, new Document(doc.mode(), rules));
    }

    public static Map<String, GuardrailRule> missingStarterRules(Map<String, GuardrailRule> existing) {
        Map<String, GuardrailRule> missing = new LinkedHashMap<>(starterRules());
        missing.keySet().removeAll(existing.keySet());
        return missing;
    }

    // 더할 것이 없으면 넘치지 않는다 — 이미 상한을 넘은 층이라도 시작 규칙이 다 있으면 아무것도 바꾸지 않을 뿐이다.
    public static boolean exceedsMaxRules(Map<String, GuardrailRule> existing, Map<String, GuardrailRule> added) {
        return !added.isEmpty() && existing.size() + added.size() > MAX_RULES;
    }

    /** Resources Version 되돌리기가 부른다 — 기록한 모습에서 규칙을 되살린다. */
    @Transactional
    public Document restoreRule(Long scope, String id, Map<String, Object> state) {
        GuardrailRule rule = ruleOf(state);
        // 결과 쪽 크기 규칙의 Mask 는 저장을 막기 전에 기록된 항목에만 있다 — 되돌리기를 거절하지 않고, 자르지 않고 알리기만
        // 하던 그 동작대로 Flag 로 되살린다.
        if (rule.direction() == GuardrailRule.Direction.OUTBOUND && rule.detector() == GuardrailRule.Detector.SIZE
                && rule.action() == GuardrailRule.Action.MASK) {
            rule = new GuardrailRule(rule.direction(), rule.detector(), GuardrailRule.Action.FLAG, rule.enabled(),
                    rule.tools(), rule.fields(), rule.limit(), rule.windowSeconds(), rule.patterns(), rule.label(),
                    rule.kinds());
        }
        return put(scope, id, rule);
    }

    // Resources Version 항목 키. 배포 규칙은 종전 키 그대로라 이미 쌓인 이력이 이어진다. 규칙 id 에는 ':' 가 없다.
    static String ruleKey(Long scope, String id) {
        return scope == null ? "guardrail:" + id : "guardrail:" + scope + ":" + id;
    }

    static String modeKey(Long scope) {
        return scope == null ? "guardrail-mode" : "guardrail-mode:" + scope;
    }

    /** 항목 키가 가리키는 층 — {@code null} 이면 배포 규칙. */
    public static Long scopeOfKey(String key) {
        if (key.startsWith("guardrail-mode")) {
            return key.equals("guardrail-mode") ? null : Long.valueOf(key.substring("guardrail-mode:".length()));
        }
        String rest = key.substring("guardrail:".length());
        int colon = rest.indexOf(':');
        return colon < 0 ? null : Long.valueOf(rest.substring(0, colon));
    }

    /** 규칙 항목 키의 규칙 id. */
    public static String ruleIdOfKey(String key) {
        String rest = key.substring("guardrail:".length());
        int colon = rest.indexOf(':');
        return colon < 0 ? rest : rest.substring(colon + 1);
    }

    public static Map<String, GuardrailRule> starterRules() {
        Map<String, GuardrailRule> rules = new LinkedHashMap<>();
        // 인젝션은 문구 목록이 아니라 모델 서버가 읽은 프롬프트로만 잰다 — 문구 목록은 같은 뜻을 달리 쓰면 지나간다. 개인정보 글 탐지기는
        // Prefill Judge 가 개인정보를 판별하지 못하는 호출에만 돈다(GuardrailService#guard).
        rules.put("inbound-prefill-judge", rule(GuardrailRule.Direction.INBOUND, GuardrailRule.Detector.PREFILL_JUDGE,
                GuardrailRule.Detector.PREFILL_JUDGE.defaultLimit()));
        rules.put("inbound-pii", rule(GuardrailRule.Direction.INBOUND, GuardrailRule.Detector.PII, null));
        rules.put("inbound-size", rule(GuardrailRule.Direction.INBOUND, GuardrailRule.Detector.SIZE,
                GuardrailRule.Detector.SIZE.defaultLimit()));
        rules.put("inbound-hidden", rule(GuardrailRule.Direction.INBOUND, GuardrailRule.Detector.HIDDEN_CONTENT, null));
        rules.put("outbound-hidden", rule(GuardrailRule.Direction.OUTBOUND, GuardrailRule.Detector.HIDDEN_CONTENT, null));
        return rules;
    }

    private static GuardrailRule rule(GuardrailRule.Direction direction, GuardrailRule.Detector detector, Integer limit) {
        return new GuardrailRule(direction, detector, GuardrailRule.Action.FLAG, true, List.of(), List.of(), limit, null,
                List.of(), null, List.of());
    }

    /** 쓰지 않는 칸은 비우고, 쓰는 칸은 범위를 지킨다 — 저장된 문서가 어떤 탐지기에도 같은 모양이 되게. */
    public static GuardrailRule normalize(GuardrailRule in) {
        if (in == null || in.direction() == null || in.detector() == null || in.action() == null) {
            throw invalid("방향·탐지기·동작을 모두 골라야 합니다");
        }
        Integer limit = null;
        Integer window = null;
        List<String> patterns = List.of();
        String label = null;
        List<String> kinds = List.of();
        switch (in.detector()) {
            case SIZE -> {
                // 결과는 JSON 이라 상한에서 자르면 깨진다 — 결과 쪽 크기 규칙은 막거나 알리기만 한다.
                if (in.direction() == GuardrailRule.Direction.OUTBOUND && in.action() == GuardrailRule.Action.MASK) {
                    throw invalid("결과(outbound)의 크기는 자를 수 없어 Mask 를 쓸 수 없습니다 — Block 이나 Flag 를 고르세요");
                }
                limit = range(in.limit(), 1, 1_000_000, "입력 크기 상한");
            }
            case RATE -> {
                if (in.direction() != GuardrailRule.Direction.INBOUND) throw invalid("호출 빈도는 inbound 에만 걸 수 있습니다");
                if (in.action() == GuardrailRule.Action.MASK) throw invalid("호출 빈도는 가릴 내용이 없어 Mask 를 쓸 수 없습니다");
                limit = range(in.limit(), 1, 100_000, "호출 수 상한");
                window = range(in.windowSeconds() == null ? 60 : in.windowSeconds(), 1, MAX_WINDOW_SECONDS, "창 길이(초)");
            }
            case SQL_STATEMENT -> {
                if (in.direction() != GuardrailRule.Direction.INBOUND) throw invalid("SQL 문장 탐지는 inbound 에만 걸 수 있습니다");
                if (in.action() == GuardrailRule.Action.MASK) {
                    throw invalid("입력 전체가 걸려 가릴 수 있는 일부가 없어 Mask 를 쓸 수 없습니다 — Block 이나 Flag 를 고르세요");
                }
                if (!namesOnlyPersonInput(clean(in.tools(), MAX_NAME))) {
                    throw invalid("tool 은 " + GuardrailService.INPUT_TOOL + " 또는 AskData 만 지정할 수 있습니다 — 비우면 agent 가 쓴 SQL(ExecuteSql 의 인자)도 막힙니다");
                }
            }
            case DENY_PATTERN -> {
                patterns = clean(in.patterns(), MAX_NAME);
                if (patterns.isEmpty()) throw invalid("차단할 패턴이 없습니다");
                for (String regex : patterns) {
                    try {
                        GuardrailDetectors.checkPattern(regex);
                    } catch (IllegalArgumentException e) {
                        throw invalid(e.getMessage());
                    }
                }
                try {
                    label = GuardrailDetectors.checkLabel(in.label());
                } catch (IllegalArgumentException e) {
                    throw invalid(e.getMessage());
                }
            }
            case PII -> {
                kinds = clean(in.kinds(), 20).stream().map(s -> s.toUpperCase(Locale.ROOT)).distinct().toList();
                for (String kind : kinds) {
                    if (!GuardrailRule.PII_KINDS.contains(kind)) throw invalid("모르는 개인정보 종류입니다: " + kind);
                }
            }
            case PREFILL_JUDGE -> {
                // 모델이 읽을 프롬프트 전체를 잰다 — 호출의 인자도 결과도 아니고, 가릴 자리도 모른다.
                if (in.direction() != GuardrailRule.Direction.INBOUND) {
                    throw invalid("Prefill Judge 는 모델이 읽는 프롬프트를 재므로 inbound 에만 걸 수 있습니다");
                }
                if (in.action() == GuardrailRule.Action.MASK) {
                    throw invalid("Prefill Judge 는 걸린 자리를 모르므로 Mask 를 쓸 수 없습니다 — Block 이나 Flag 를 고르세요");
                }
                if (!clean(in.tools(), MAX_NAME).isEmpty() || !clean(in.fields(), MAX_NAME).isEmpty()) {
                    throw invalid("Prefill Judge 는 tool·field 가 아니라 모델 호출의 프롬프트 전체를 잽니다 — tool·field 를 비우세요");
                }
                limit = range(in.limit() == null ? GuardrailRule.Detector.PREFILL_JUDGE.defaultLimit() : in.limit(),
                        1, 99, "임계값(%)");
                kinds = clean(in.kinds(), 20).stream().map(s -> s.toUpperCase(Locale.ROOT)).distinct().toList();
                for (String kind : kinds) {
                    if (!GuardrailRule.JUDGE_KINDS.contains(kind)) {
                        throw invalid("Prefill Judge 의 종류는 " + GuardrailRule.JUDGE_KINDS + " 입니다: " + kind);
                    }
                }
            }
            default -> { }
        }
        return new GuardrailRule(in.direction(), in.detector(), in.action(), in.enabled(),
                clean(in.tools(), MAX_NAME), clean(in.fields(), MAX_NAME), limit, window, patterns, label, kinds);
    }

    // prefix* 는 받지 않는다 — 넓게 걸려 agent 의 SQL 인자까지 닿는다. 이름은 대소문자를 가리지 않고 surface:tool 도 받는다.
    private static boolean namesOnlyPersonInput(List<String> tools) {
        if (tools.isEmpty()) return false;
        for (String tool : tools) {
            String bare = tool.substring(tool.indexOf(':') + 1);
            if (!bare.equalsIgnoreCase(GuardrailService.INPUT_TOOL) && !bare.equalsIgnoreCase("AskData")) return false;
        }
        return true;
    }

    private static Integer range(Integer value, int min, int max, String what) {
        if (value == null || value < min || value > max) throw invalid(what + " 은 " + min + "~" + max + " 이어야 합니다");
        return value;
    }

    private static List<String> clean(List<String> in, int maxLength) {
        if (in == null) return List.of();
        List<String> out = in.stream().filter(s -> s != null).map(String::trim).filter(s -> !s.isEmpty())
                .distinct().toList();
        if (out.size() > MAX_LIST) throw invalid("한 칸에 " + MAX_LIST + "개까지 둘 수 있습니다");
        if (out.stream().anyMatch(s -> s.length() > maxLength)) throw invalid("항목은 " + maxLength + "자까지입니다");
        return out;
    }

    public static String checkId(String id) {
        if (id == null || !ID.matcher(id).matches()) {
            throw invalid("규칙 id 는 소문자·숫자·하이픈 40자 이내여야 합니다");
        }
        return id;
    }

    // 층마다 문서가 따로여도 락은 하나다 — 정책 쓰기는 드물고, 층마다 행을 두면 Universe 가 늘 때마다 행을 심어야 한다.
    // 읽고-바꾸고-쓰는 쪽끼리의 울타리 — 트랜잭션의 첫 조회로 불러야 그 뒤 읽기가 최신본이다.
    private void lock() {
        namedLock.fence(SchedulerLock.LOCK_GUARDRAIL_POLICY);
    }

    private Document load(Long scope) {
        String json = textStoreService.read(TextStoreEntityType.GUARDRAIL, entityIdOf(scope), FIELD);
        if (json == null || json.isBlank()) return Document.EMPTY;
        try {
            JsonNode tree = objectMapper.readTree(json);
            // 없앤 탐지기의 규칙은 버린다 — 다음 쓰기가 문서에서도 지운다.
            if (tree.path("rules") instanceof ObjectNode rules) {
                rules.remove(rules.properties().stream()
                        .filter(e -> GuardrailRule.RETIRED_DETECTORS.contains(e.getValue().path("detector").asText()))
                        .map(Map.Entry::getKey).toList());
            }
            Document doc = objectMapper.treeToValue(tree, Document.class);
            return new Document(doc.mode() == null ? Mode.MONITOR : doc.mode(),
                    doc.rules() == null ? Map.of() : doc.rules());
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Guardrail 정책을 읽지 못했습니다", e);
        }
    }

    private Document write(Long scope, Document doc) {
        Document previous = load(scope);
        try {
            textStoreService.write(TextStoreEntityType.GUARDRAIL, entityIdOf(scope), FIELD,
                    objectMapper.writeValueAsString(new Document(doc.mode(), new LinkedHashMap<>(doc.rules()))));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
        evictWhenDone(entityIdOf(scope));
        recordChanges(scope, previous, doc);
        return doc;
    }

    // 쓴 문서를 캐시에 바로 넣으면 커밋이 실패해도 이 instance 가 없는 정책을 CACHE_MILLIS 동안 집행한다. 비우기만 하고, 그 사이
    // 다른 스레드가 커밋 전의 옛 값을 다시 들였을 수 있으니 트랜잭션이 끝난 뒤(커밋이든 롤백이든)에 한 번 더 비운다. 비우기 전에
    // 시작한 load 는 generation 이 달라져 결과를 들이지 못한다.
    private void evictWhenDone(String key) {
        evict(key);
        if (!TransactionSynchronizationManager.isSynchronizationActive()) return;
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                evict(key);
            }
        });
    }

    private void evict(String key) {
        synchronized (cacheLock) {
            generations.merge(key, 1L, Long::sum);
            cache.remove(key);
        }
    }

    // 정책 문서는 한 칸이지만 항목은 규칙 하나와 모드다 — 되돌리기가 규칙 하나씩이어야 무관한 규칙이 함께 돌아가지 않는다.
    // Universe 층 항목은 그 Universe 를 달고 남긴다 — 해체가 층을 지울 때 closeUniverse 가 지운 것으로 남기려면 필요하다.
    private void recordChanges(Long scope, Document before, Document after) {
        String layer = scope == null ? "Guardrail · " : "Guardrail · Universe #" + scope + " · ";
        if (before.mode() != after.mode()) {
            versions.record(VersionItem.of(VersionItemKind.GUARDRAIL_MODE, modeKey(scope), layer + "모드", scope),
                    VersionState.of("mode", before.mode().name()), VersionState.of("mode", after.mode().name()));
        }
        Set<String> ids = new TreeSet<>(before.rules().keySet());
        ids.addAll(after.rules().keySet());
        for (String id : ids) {
            versions.record(VersionItem.of(VersionItemKind.GUARDRAIL_RULE, ruleKey(scope, id), layer + id, scope),
                    stateOf(before.rules().get(id)), stateOf(after.rules().get(id)));
        }
    }

    private static Map<String, Object> stateOf(GuardrailRule r) {
        return r == null ? null : VersionState.of("direction", r.direction().name(), "detector", r.detector().name(),
                "action", r.action().name(), "enabled", r.enabled(), "tools", r.tools(), "fields", r.fields(),
                "limit", r.limit(), "windowSeconds", r.windowSeconds(), "patterns", r.patterns(), "label", r.label(),
                "kinds", r.kinds());
    }

    @SuppressWarnings("unchecked")
    private static GuardrailRule ruleOf(Map<String, Object> s) {
        if (GuardrailRule.RETIRED_DETECTORS.contains(String.valueOf(s.get("detector")))) {
            throw invalid("이 규칙의 탐지기(" + s.get("detector") + ")는 없어졌습니다 — 프롬프트 인젝션은 Prefill Judge 로 판별합니다");
        }
        return new GuardrailRule(
                GuardrailRule.Direction.valueOf(String.valueOf(s.get("direction"))),
                GuardrailRule.Detector.valueOf(String.valueOf(s.get("detector"))),
                GuardrailRule.Action.valueOf(String.valueOf(s.get("action"))),
                !Boolean.FALSE.equals(s.get("enabled")),
                (List<String>) s.get("tools"), (List<String>) s.get("fields"),
                s.get("limit") instanceof Number n ? n.intValue() : null,
                s.get("windowSeconds") instanceof Number n ? n.intValue() : null,
                (List<String>) s.get("patterns"), s.get("label") instanceof String l ? l : null, (List<String>) s.get("kinds"));
    }

    private static BusinessException invalid(String detail) {
        return new BusinessException(ExceptionMessage.INVALID_INPUT, detail);
    }
}
