package com.daquv.quvi.service.toolpolicy;

import com.daquv.quvi.agent.common.tool.ToolCallGate;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.entity.SchedulerLock;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.scheduler.NamedLock;
import com.daquv.quvi.service.user.UserRoleService;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService;
import com.daquv.quvi.service.checkpoint.VersionItem;
import com.daquv.quvi.service.checkpoint.VersionItemKind;
import com.daquv.quvi.service.checkpoint.VersionState;
import com.daquv.quvi.service.mcp.McpToolRegistry;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.UnaryOperator;

/**
 * Tool Policy — tool 마다 누가 부를 수 있는가. 대화가 부르는 모든 tool 호출에서 {@link ToolCallGate} 로 묻는다.
 *
 * <p>정책이 없는 tool 은 기본값을 따르고, 기본값은 "모두 허용" 이다 — 아무것도 정하지 않은 배포는 지금과 같다.
 * 정책은 "이름을 올린 사람" 이거나 "고른 역할 중 하나를 가진(비우면 누구나) 고른 Universe 사람(비우면 모든 Universe)"
 * 이면 통과다. 역할 사이에 위아래가 없으므로 "이 역할 이상" 은 없다 — 부를 수 있는 역할을 하나씩 고른다.
 * 행위자를 모르면 정책이 걸린 tool 은 막는다 — 모르는 사람을 통과시키면 정책이 공용 신원으로 샌다.
 *
 * <p>정책은 배포 전체에 한 벌이다 — tool 은 Universe 에 속하지 않는다(MCP Server 도 배포 전체의 것이다).
 * text_store 한 칸에 둔다. 매 호출마다 읽지 않도록 잠깐 들고 있고, 저장이 끝나면 내려놓아 다음 호출이 다시
 * 읽는다 — 여러 instance 배포에서는 다른 instance 가 {@link #CACHE_MILLIS} 안에 따라온다.
 */
@Service
public class ToolPolicyService implements ToolCallGate {

    static final String ENTITY_ID = "deployment";
    static final String FIELD = "body";
    static final long CACHE_MILLIS = 30_000;

    /** 표면 정책 이름 — {@code quvi-data:ExecuteSql}. MCP Server tool 의 {@code alias__tool} 과 섞이지 않게 구분자를 달리한다. */
    public static final String SURFACE_SEPARATOR = ":";

    private final TextStoreService textStoreService;
    private final UserRoleService userRoleService;
    private final SettingService settingService;
    private final ObjectMapper objectMapper;
    private final CheckpointVersionService versions;
    private final NamedLock namedLock;

    private final Object cacheLock = new Object();
    private volatile Document cached;
    private volatile long cachedAt;
    // 비울 때마다 올린다 — load 를 시작한 뒤에 비워졌다면 그 load 의 결과는 옛 값일 수 있어 들이지 않는다. cacheLock 안에서만 바꾼다.
    private long generation;

    // 테스트가 만료를 기다리지 않고 시계를 앞당기는 자리 — final 로 묶으면 그 테스트가 CACHE_MILLIS 만큼 잔다.
    LongSupplier clock = System::currentTimeMillis;

    public ToolPolicyService(TextStoreService textStoreService, UserRoleService userRoleService,
                             SettingService settingService, ObjectMapper objectMapper,
                             CheckpointVersionService versions, NamedLock namedLock) {
        this.textStoreService = textStoreService;
        this.userRoleService = userRoleService;
        this.settingService = settingService;
        this.objectMapper = objectMapper;
        this.versions = versions;
        this.namedLock = namedLock;
    }

    /**
     * @param roles       이 중 하나를 가진 사람({@link QuviRole} 이름). 비우면 역할이 없는 사람까지 누구나
     * @param universeIds 비우면 모든 Universe
     * @param users       역할·Universe 와 무관하게 통과하는 사용자 ID
     * @param denyMessage 막을 때 agent 에 가는 문구. 비우면 제품 문구
     * @param hidden      참이면 이 표면이 그 tool 을 내지 않는다 — 위 조건과 무관하게 누구도 못 부르고 {@code tools/list} 에서도 빠진다.
     *                    조건은 지우지 않고 남겨, 다시 내면 걸려 있던 정책이 그대로 돌아온다. 표면 정책 이름에서만 뜻이 있다
     * @param keepOnShow  숨기기 전에도 있던 표면 정책인가 — 거짓이면 숨기느라 생긴 정책이라, 다시 낼 때 조건이 없으면 걷는다.
     *                    조건 없는 정책은 "누구나" 라서 걷으면 tool 이름의 정책이나 기본값으로 바뀐다. 숨긴 동안에만 뜻이 있다
     */
    public record Policy(List<String> roles, List<Long> universeIds, List<String> users, String denyMessage,
                         boolean hidden, boolean keepOnShow) {
        public Policy(List<String> roles, List<Long> universeIds, List<String> users, String denyMessage) {
            this(roles, universeIds, users, denyMessage, false);
        }

        public Policy(List<String> roles, List<Long> universeIds, List<String> users, String denyMessage,
                      boolean hidden) {
            this(roles, universeIds, users, denyMessage, hidden, false);
        }
    }

    public record Document(boolean defaultAllow, Map<String, Policy> tools) {
        static final Document EMPTY = new Document(true, Map.of());

        /** 대소문자를 가리지 않는다 — 핸들러가 가리지 않으므로 정책이 가리면 표기 하나로 풀린다. */
        public Policy policyOf(String tool) {
            if (tool == null) return null;
            Policy exact = tools.get(tool);
            if (exact != null) return exact;
            return tools.entrySet().stream().filter(e -> e.getKey().equalsIgnoreCase(tool))
                    .map(Map.Entry::getValue).findFirst().orElse(null);
        }
    }

    @Override
    public Decision check(String actingUserId, String tool) {
        Document doc = current();
        Policy p = doc.policyOf(tool);
        if (p == null) {
            return doc.defaultAllow() ? Decision.ALLOW
                    : Decision.deny("이 tool 은 Tool Policy 가 없어 부를 수 없습니다: " + tool,
                    "Tool Policy: 정책 없는 tool 은 거절");
        }
        if (p.hidden()) {
            return Decision.deny(blank(p.denyMessage()) ? "이 tool 은 이 표면에서 내지 않습니다: " + tool : p.denyMessage(),
                    "Tool Policy: 표면에서 숨김");
        }
        return judge(p, actingUserId, tool);
    }

    // 숨김을 뺀 "누가" 의 판정.
    private Decision judge(Policy p, String actingUserId, String tool) {
        String message = blank(p.denyMessage()) ? "이 tool 을 부를 권한이 없습니다: " + tool : p.denyMessage();
        if (actingUserId == null) {
            return Decision.deny(message, "Tool Policy: 행위자를 알 수 없음");
        }
        if (p.users() != null && p.users().contains(actingUserId)) {
            return Decision.ALLOW;
        }
        if (p.roles() != null && !p.roles().isEmpty()) {
            // 사람 표가 아니라 id 로 읽는다 — quring token 이 세운 사람은 저장된 행이 없고 역할은 그 token 의 클레임에 있다.
            Set<QuviRole> held = userRoleService.rolesOfUserId(actingUserId);
            if (held.stream().noneMatch(role -> p.roles().contains(role.name()))) {
                return Decision.deny(message, "Tool Policy: 역할 " + String.join("·", p.roles()) + " 중 하나 필요");
            }
        }
        if (p.universeIds() != null && !p.universeIds().isEmpty()
                && !p.universeIds().contains(settingService.universeIdOf(actingUserId))) {
            return Decision.deny(message, "Tool Policy: Universe 밖");
        }
        return Decision.ALLOW;
    }

    /**
     * MCP 표면 하나의 관문 — 그 표면에서 부른 tool 은 {@code <표면>:<tool>} 정책이 있으면 그것으로, 없으면 tool 이름의 정책으로
     * 잰다. 그래서 표면 정책이 없는 배포는 종전과 같고, 표면 정책을 두면 같은 tool 을 밖의 agent 가 직접 부르는 것과 quvi 안의
     * agent 가 부르는 것을 따로 정할 수 있다 — 직접 SQL 은 막고 Data Endpoint 는 여는 식으로.
     */
    public ToolCallGate forSurface(String surfaceName) {
        return (actingUserId, tool) -> {
            String qualified = surfaceName + SURFACE_SEPARATOR + tool;
            return current().policyOf(qualified) != null ? check(actingUserId, qualified) : check(actingUserId, tool);
        };
    }

    /**
     * {@link #forSurface} 에서 숨김만 뺀 관문 — 그 표면을 거치지 않고 같은 능력을 쓰는 길(보고서 화면의 쓰기)이 누가 부를 수 있는지를
     * 잰다. 숨김은 그 표면이 무엇을 내는가이지 누구에게인가가 아니라서, 숨긴 동안은 다시 내면 걸릴 정책으로 잰다.
     */
    public ToolCallGate forSurfaceCallers(String surfaceName) {
        return (actingUserId, tool) -> {
            String qualified = surfaceName + SURFACE_SEPARATOR + tool;
            Policy p = current().policyOf(qualified);
            if (p == null) {
                return check(actingUserId, tool);
            }
            if (!p.hidden()) {
                return check(actingUserId, qualified);
            }
            // 숨기느라 생긴 조건 없는 정책은 다시 낼 때 걷힌다 — 그때 걸리는 것은 tool 이름의 정책이다.
            boolean conditions = !isEmpty(p.roles()) || !isEmpty(p.universeIds()) || !isEmpty(p.users())
                    || !blank(p.denyMessage());
            return conditions || p.keepOnShow() ? judge(p, actingUserId, qualified) : check(actingUserId, tool);
        };
    }

    private static boolean isEmpty(List<?> values) {
        return values == null || values.isEmpty();
    }

    @Transactional(readOnly = true)
    public Document read() {
        return load();
    }

    @Transactional
    public Document setDefaultAllow(boolean defaultAllow) {
        lock();
        Document doc = load();
        return write(new Document(defaultAllow, doc.tools()));
    }

    @Transactional
    public Document put(String tool, Policy policy) {
        if (blank(tool)) throw invalid("tool 이름이 없습니다");
        List<String> roles = policy.roles() == null ? List.of() : policy.roles().stream()
                .map(name -> QuviRole.parse(name).orElseThrow(() -> invalid("모르는 역할입니다: " + name)).name())
                .distinct().toList();
        Policy normalized = new Policy(roles,
                policy.universeIds() == null ? List.of() : List.copyOf(policy.universeIds()),
                policy.users() == null ? List.of()
                        : policy.users().stream().map(String::trim).filter(u -> !u.isEmpty()).distinct().toList(),
                blank(policy.denyMessage()) ? null : policy.denyMessage().trim(), policy.hidden(),
                policy.hidden() && policy.keepOnShow());
        lock();
        Document doc = load();
        doc.tools().keySet().stream().filter(k -> k.equalsIgnoreCase(tool) && !k.equals(tool)).findFirst()
                .ifPresent(k -> {
                    throw invalid("대소문자만 다른 tool 의 정책이 이미 있습니다: " + k);
                });
        Map<String, Policy> tools = new TreeMap<>(doc.tools());
        tools.put(tool, normalized);
        return write(new Document(doc.defaultAllow(), tools));
    }

    /**
     * MCP Server 의 alias 가 바뀌면 그 서버 tool 의 정책 키({@code alias__원격이름}, 표면 정책 {@code 표면:alias__원격이름}
     * 포함)를 새 alias 로 옮긴다 — 안 옮기면 옛 이름에 고아로 남고 새 이름의 tool 은 정책 없이 불린다. alias 를 바꾸는 쪽과
     * 같은 transaction 에서 부른다.
     *
     * @param otherAliases 이 서버를 뺀 나머지 MCP Server·Webhook 의 alias — 그 서버의 키는 옮기지 않는다
     */
    @Transactional
    public void renameMcpServerTools(String oldAlias, String newAlias, Collection<String> otherAliases) {
        if (blank(oldAlias) || blank(newAlias) || oldAlias.equals(newAlias)) return;
        int prefixLength = McpToolRegistry.namespacedName(oldAlias, "").length();
        renameKeys(key -> {
            // tool 이름에는 ':' 가 들 수 없다(McpToolRegistry.TOOL_NAME) — 첫 ':' 앞이 표면이다.
            int separator = key.indexOf(SURFACE_SEPARATOR);
            String surface = separator < 0 ? "" : key.substring(0, separator + 1);
            String tool = key.substring(surface.length());
            return McpToolRegistry.ownedBy(tool, oldAlias, otherAliases)
                    ? surface + McpToolRegistry.namespacedName(newAlias, tool.substring(prefixLength)) : null;
        });
    }

    /**
     * tool·표면 이름이 바뀌면 저장된 정책 키를 규칙대로 옮긴다 — 안 옮기면 옛 이름에 고아로 남고 새 이름은 정책 없이 불린다.
     * 옮겨 온 정책은 새 이름에 이미 있던 것(대소문자만 다른 것 포함)을 대신한다.
     *
     * @param rename 키 하나의 새 이름. 옮길 것이 아니면 같은 값이나 null
     * @return 옮긴 키 수
     */
    @Transactional
    public int renameKeys(UnaryOperator<String> rename) {
        lock();
        Document doc = load();
        Map<String, Policy> tools = new TreeMap<>(doc.tools());
        int moved = 0;
        for (Map.Entry<String, Policy> e : doc.tools().entrySet()) {
            String to = rename.apply(e.getKey());
            if (to == null || to.equals(e.getKey())) continue;
            tools.remove(e.getKey());
            tools.keySet().removeIf(k -> k.equalsIgnoreCase(to));
            tools.put(to, e.getValue());
            moved++;
        }
        if (moved > 0) write(new Document(doc.defaultAllow(), tools));
        return moved;
    }

    /**
     * 도구 하나가 여럿으로 갈리면 저장된 정책을 새 이름 모두에 싣는다 — 하나에만 옮기면 나머지는 정책 없이 불린다. 실은 정책은 새
     * 이름에 이미 있던 것(대소문자만 다른 것 포함)을 대신한다.
     *
     * @param split 키 하나가 갈려 들어갈 새 이름들. 옮길 것이 아니면 빈 목록
     * @return 옮긴 옛 키 수
     */
    @Transactional
    public int splitKeys(Function<String, List<String>> split) {
        lock();
        Document doc = load();
        Map<String, Policy> tools = new TreeMap<>(doc.tools());
        int moved = 0;
        for (Map.Entry<String, Policy> e : doc.tools().entrySet()) {
            List<String> into = split.apply(e.getKey());
            if (into == null || into.isEmpty()) continue;
            tools.remove(e.getKey());
            for (String to : into) {
                tools.keySet().removeIf(k -> k.equalsIgnoreCase(to));
                tools.put(to, e.getValue());
            }
            moved++;
        }
        if (moved > 0) write(new Document(doc.defaultAllow(), tools));
        return moved;
    }

    @Transactional
    public Document remove(String tool) {
        lock();
        Document doc = load();
        Map<String, Policy> tools = new TreeMap<>(doc.tools());
        tools.keySet().removeIf(k -> k.equalsIgnoreCase(tool));
        return write(new Document(doc.defaultAllow(), tools));
    }

    // 문서가 한 칸이라 읽고-바꾸고-쓰는 쪽끼리 막지 않으면 나중에 쓴 쪽이 먼저 쓴 쪽의 변경을 지운다(인스턴스 사이도 같다).
    // 호출자 트랜잭션의 첫 조회로 불러야 읽기가 잠금 뒤의 최신본이다.
    private void lock() {
        namedLock.fence(SchedulerLock.LOCK_TOOL_POLICY);
    }

    private Document current() {
        Document doc = cached;
        if (doc == null || clock.getAsLong() - cachedAt > CACHE_MILLIS) {
            long startedAt;
            synchronized (cacheLock) {
                startedAt = generation;
            }
            doc = load();
            synchronized (cacheLock) {
                if (generation == startedAt) {
                    cached = doc;
                    cachedAt = clock.getAsLong();
                }
            }
        }
        return doc;
    }

    private void evict() {
        synchronized (cacheLock) {
            generation++;
            cached = null;
        }
    }

    private Document load() {
        String json = textStoreService.read(TextStoreEntityType.TOOL_POLICY, ENTITY_ID, FIELD);
        if (json == null || json.isBlank()) return Document.EMPTY;
        try {
            Document doc = objectMapper.readValue(json, Document.class);
            return new Document(doc.defaultAllow(), doc.tools() == null ? Map.of() : doc.tools());
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Tool Policy 를 읽지 못했습니다", e);
        }
    }

    private Document write(Document doc) {
        Document previous = load();
        try {
            textStoreService.write(TextStoreEntityType.TOOL_POLICY, ENTITY_ID, FIELD,
                    objectMapper.writeValueAsString(new Document(doc.defaultAllow(), new LinkedHashMap<>(doc.tools()))));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
        evictWhenDone();
        recordChanges(previous, doc);
        return doc;
    }

    // 쓴 문서를 캐시에 바로 넣으면 커밋이 실패해도 이 instance 가 없는 정책을 CACHE_MILLIS 동안 집행하고, 커밋 전에 다른 스레드의
    // check 가 확정되지 않은 정책을 본다. 비우기만 하고, 그 사이 다른 스레드가 커밋 전의 옛 값을 다시 들였을 수 있으니 트랜잭션이
    // 끝난 뒤(커밋이든 롤백이든)에 한 번 더 비운다. 비우기 전에 시작한 load 는 generation 이 달라져 결과를 들이지 못한다.
    private void evictWhenDone() {
        evict();
        if (!TransactionSynchronizationManager.isSynchronizationActive()) return;
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                evict();
            }
        });
    }

    // 정책 문서는 한 칸이지만 항목은 tool 하나와 기본값이다 — 되돌리기가 tool 하나씩이어야 무관한 tool 이 함께 돌아가지 않는다.
    private void recordChanges(Document before, Document after) {
        if (before.defaultAllow() != after.defaultAllow()) {
            versions.record(VersionItem.of(VersionItemKind.TOOL_POLICY_DEFAULT, "tool-default", "Tool Policy · 기본값"),
                    VersionState.of("defaultAllow", before.defaultAllow()),
                    VersionState.of("defaultAllow", after.defaultAllow()));
        }
        Set<String> names = new TreeSet<>(before.tools().keySet());
        names.addAll(after.tools().keySet());
        for (String name : names) {
            versions.record(VersionItem.of(VersionItemKind.TOOL_POLICY, "tool:" + name, name),
                    stateOf(before.tools().get(name)), stateOf(after.tools().get(name)));
        }
    }

    private static Map<String, Object> stateOf(Policy p) {
        if (p == null) return null;
        Map<String, Object> state = VersionState.of("roles", p.roles(), "universeIds", p.universeIds(),
                "users", p.users(), "denyMessage", p.denyMessage(), "hidden", p.hidden());
        // 늘 적으면 이 칸이 생기기 전의 기록이 모두 지금 모습과 달라 보여, 같은 모습으로 되돌리는 것이 막히지 않는다.
        if (p.keepOnShow()) state.put("keepOnShow", true);
        return state;
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    private static BusinessException invalid(String detail) {
        return new BusinessException(ExceptionMessage.INVALID_INPUT, detail);
    }
}
