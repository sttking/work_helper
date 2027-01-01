package com.daquv.quvi.service.mcp;

import com.daquv.quvi.service.event.SemanticCacheEvents;
import com.daquv.quvi.dto.tool.ToolDefinition;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.BooleanSupplier;
import java.util.regex.Pattern;

/**
 * 발견된 MCP 도구의 in-memory 정본. {@code tools/list} 결과를 namespaced 이름으로 캐시한다.
 *
 * <p>MCP 도구 스펙은 원격 서버가 정본이므로 DB(quvi_tool)에 복사하지 않는다.
 * 이 registry 가 (a) {@code NodeConfigResolver} 의 ToolDefinition fallback 소스,
 * (b) {@code McpToolHandler} 의 canHandle/route 소스 역할을 겸한다.
 *
 * <p><b>서버 단위 슬라이스로 보관한다</b> — 서버마다 연결이 따로 살고 죽기 때문이다. 전역 스냅샷 하나로
 * 두면 한 서버의 발견 실패가 다른 서버의 도구까지 스냅샷에서 떨어뜨린다. 읽기 경로는 슬라이스를 합친
 * {@code flat} 맵 하나를 보고, 그 맵은 갱신 때마다 통째로 다시 만들어져 교체된다 — 읽는 쪽은 락이 필요 없다.
 *
 * <p>main scope node config 캐시({@code NodeConfigResolver.resolveCache})는 여기서 푼 {@link ToolDefinition}
 * 을 그대로 품고 있다. 그래서 정의 집합이 실제로 달라지면 {@link SemanticCacheEvents.AgentConfigChanged}
 * 를 publish 해 그 캐시를 비운다 — 안 그러면 discovery 전에 resolve 된 node 는 server 가 살아난 뒤에도
 * 그 tool 을 조용히 빼놓은 채로 남는다.
 *
 * <p>namespaced 이름 형식: {@code {serverAlias}__{rawToolName}} — native 도구 및 서버 간
 * 이름 충돌 방지.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class McpToolRegistry {

    public static final String NAMESPACE_SEPARATOR = "__";

    /** LLM provider 가 받는 tool 이름의 글자와 길이(OpenAI·Anthropic 공통의 좁은 쪽). 어기면 그 node 의 모든 호출이 400 이다. */
    public static final Pattern TOOL_NAME = Pattern.compile("^[A-Za-z0-9_-]{1,64}$");

    /** Alias 길이 상한 — {@code {alias}__{원격 이름}} 이 {@link #TOOL_NAME} 안에 원격 이름의 자리를 남기게. */
    public static final int MAX_ALIAS_LENGTH = 32;

    private static final int MAX_TOOL_NAME_LENGTH = 64;
    private static final Pattern NAME_CHARS = Pattern.compile("[A-Za-z0-9_-]+");

    /** 왜 싣지 못했나 — 운영자가 할 수 있는 일이 갈린다. Alias·길이는 Alias 를 고치면 풀리고, 원격 이름의 글자는 못 푼다. */
    public enum SkipReason { ALIAS_CHARACTERS, NAME_CHARACTERS, TOO_LONG }

    /**
     * 이름 규칙을 어겨 싣지 않은 원격 도구.
     *
     * @param aliasFits {@link SkipReason#TOO_LONG} 일 때 이 도구가 실리는 Alias 의 최대 길이 — 0 이면 원격 이름만으로 넘친다. 다른
     *                  사유면 0
     */
    public record Skipped(String tool, SkipReason reason, int aliasFits) {}

    /** 서버 하나의 마지막 발견 — 실은 도구 수와 싣지 않은 도구. */
    public record Discovered(int registered, List<Skipped> skipped) {}

    private final ApplicationEventPublisher eventPublisher;

    /** serverId → 그 서버의 도구. serverId 순회가 결정적이어야 충돌 승자가 흔들리지 않는다. */
    private final Map<Long, Map<String, McpToolEntry>> byServer = new TreeMap<>();

    private volatile Map<String, McpToolEntry> flat = Map.of();

    /** serverId → 마지막 발견에서 이름 규칙 때문에 싣지 않은 도구. 화면이 운영자에게 보여 준다 — 로그만으로는 아무도 모른다. */
    private final Map<Long, List<Skipped>> skippedByServer = new HashMap<>();

    /** 서버 하나의 도구를 통째로 교체. 다른 서버의 슬라이스는 건드리지 않는다. */
    public synchronized void replaceServer(Long serverId, Map<String, McpToolEntry> slice) {
        replaceServer(serverId, slice, List.of());
    }

    /** {@link #replaceServer(Long, Map)} 에 그 발견에서 싣지 않은 도구를 함께 남긴다. */
    public synchronized void replaceServer(Long serverId, Map<String, McpToolEntry> slice, List<Skipped> skipped) {
        // Map.copyOf 는 순회 순서를 JVM 마다 섞는다 — 도구 목록 순서가 재시작마다 달라지지 않게 복사본의 순서를 지킨다.
        byServer.put(serverId, Collections.unmodifiableMap(new LinkedHashMap<>(slice)));
        if (skipped.isEmpty()) {
            skippedByServer.remove(serverId);
        } else {
            skippedByServer.put(serverId, List.copyOf(skipped));
        }
        rebuild();
    }

    /**
     * {@code current} 가 이 lock 안에서 참일 때만 교체한다. 물은 뒤 교체 전에 {@link #retainServers} 가 끼어들면
     * 떨군 서버가 되살아나므로, 묻기와 교체가 한 lock 이어야 한다.
     *
     * @return 교체했는지
     */
    public synchronized boolean replaceServerIf(Long serverId, Map<String, McpToolEntry> slice, List<Skipped> skipped,
                                                BooleanSupplier current) {
        if (!current.getAsBoolean()) {
            return false;
        }
        replaceServer(serverId, slice, skipped);
        return true;
    }

    public synchronized void removeServer(Long serverId) {
        skippedByServer.remove(serverId);
        if (byServer.remove(serverId) != null) {
            rebuild();
        }
    }

    /** 목록에 없는 서버의 슬라이스를 버린다 — 비활성화/삭제된 서버의 도구가 남지 않게. */
    public synchronized void retainServers(Collection<Long> serverIds) {
        Set<Long> keep = new HashSet<>(serverIds);
        skippedByServer.keySet().retainAll(keep);
        if (byServer.keySet().retainAll(keep)) {
            rebuild();
        }
    }

    /** 그 서버의 마지막 발견에서 싣지 않은 도구. 발견한 적이 없거나 모두 실었으면 빈 목록. */
    public synchronized List<Skipped> skippedFor(Long serverId) {
        return skippedByServer.getOrDefault(serverId, List.of());
    }

    public synchronized Discovered discovered(Long serverId) {
        return new Discovered(countFor(serverId), skippedFor(serverId));
    }

    public boolean contains(String namespacedName) {
        return flat.containsKey(namespacedName);
    }

    public Optional<McpToolEntry> get(String namespacedName) {
        return Optional.ofNullable(flat.get(namespacedName));
    }

    public Map<String, McpToolEntry> all() {
        return flat;
    }

    /** 서버별 등록 도구 수 — 진단·화면 표시용. */
    public synchronized int countFor(Long serverId) {
        Map<String, McpToolEntry> slice = byServer.get(serverId);
        return slice == null ? 0 : slice.size();
    }

    public static String namespacedName(String alias, String rawName) {
        return alias + NAMESPACE_SEPARATOR + rawName;
    }

    /**
     * 이 이름({@code alias__원격이름}, 그 앞머리에 {@code *} 를 단 패턴도)이 {@code alias} 서버의 것인가 — alias 가 바뀔 때
     * 이름으로 그 서버 tool 을 가리키던 것을 옮길지 가른다.
     *
     * @param otherAliases 이 서버를 뺀 나머지 MCP Server·Webhook 의 alias
     */
    // 이름은 대소문자를 가리지 않고 alias 에 맞지만, 대소문자만 다른 alias(foo·Foo)나 '__' 를 품은 옛 alias(foo·foo__bar)의
    // 서버가 함께 있으면 그 이름은 더 꼭 맞는 쪽 서버의 것이다 — 앞머리만 보고 옮기면 그 서버 tool 이 정책을 잃는다.
    public static boolean ownedBy(String name, String alias, Collection<String> otherAliases) {
        if (!startsWithAlias(name, alias, true)) return false;
        boolean exact = startsWithAlias(name, alias, false);
        for (String other : otherAliases) {
            if (other == null || other.isBlank() || !startsWithAlias(name, other, true)) continue;
            if (other.length() > alias.length()) return false;
            if (other.length() == alias.length() && !exact && startsWithAlias(name, other, false)) return false;
        }
        return true;
    }

    private static boolean startsWithAlias(String name, String alias, boolean ignoreCase) {
        String prefix = namespacedName(alias, "");
        return name.regionMatches(ignoreCase, 0, prefix, 0, prefix.length());
    }

    /**
     * {@code {alias}__{rawName}} 이 {@link #TOOL_NAME} 을 어기면 그 사유, 지키면 empty. 이름을 바꿔 싣지 않는다 — 원격이 아는
     * 이름과 갈리면 호출이 엉뚱한 도구로 간다.
     */
    public static Optional<Skipped> checkName(String alias, String rawName) {
        // 원격 이름만으로 어기는지를 Alias 보다 먼저 본다 — Alias 를 사유로 주면 운영자는 Alias 를 고치고 다시 발견하지만,
        // 원격 이름이 어기는 도구는 그래도 빠진다.
        if (rawName == null || !NAME_CHARS.matcher(rawName).matches()) {
            return Optional.of(new Skipped(rawName, SkipReason.NAME_CHARACTERS, 0));
        }
        int fits = Math.max(0, MAX_TOOL_NAME_LENGTH - NAMESPACE_SEPARATOR.length() - rawName.length());
        if (fits == 0) {
            return Optional.of(new Skipped(rawName, SkipReason.TOO_LONG, 0));
        }
        if (alias == null || !NAME_CHARS.matcher(alias).matches()) {
            return Optional.of(new Skipped(rawName, SkipReason.ALIAS_CHARACTERS, 0));
        }
        if (!TOOL_NAME.matcher(namespacedName(alias, rawName)).matches()) {
            return Optional.of(new Skipped(rawName, SkipReason.TOO_LONG, fits));
        }
        return Optional.empty();
    }

    private void rebuild() {
        Map<String, McpToolEntry> merged = new LinkedHashMap<>();
        for (Map<String, McpToolEntry> slice : byServer.values()) {
            for (Map.Entry<String, McpToolEntry> e : slice.entrySet()) {
                if (merged.putIfAbsent(e.getKey(), e.getValue()) != null) {
                    log.warn("MCP 도구 이름 충돌 무시: {} (server alias 중복?)", e.getKey());
                }
            }
        }
        // 정의(이름·설명·schema)로 비교한다 — 이름 집합만 보면 같은 이름의 schema 변경을 놓치고, McpToolEntry 로
        // 비교하면 안에 든 JPA entity 의 equals 가 identity 로 흔들린다.
        boolean changed = !definitionsOf(merged).equals(definitionsOf(flat));
        this.flat = Collections.unmodifiableMap(merged);
        // 폴링 서버는 주기마다 여기를 지나간다 — 내용이 같은데 info 로 찍으면 로그가 사실상 heartbeat 가
        // 되어, 진짜 변화(도구가 0개로 떨어지는 순간)를 눈으로 못 찾는다. 캐시 evict 도 같은 이유로
        // 변화가 있을 때만 — 매 폴링마다 전 universe 의 node config 를 다시 풀게 하지 않는다.
        if (changed) {
            log.info("MCP tool registry 갱신: {}개 도구 등록 (서버 {}개)", flat.size(), byServer.size());
            eventPublisher.publishEvent(new SemanticCacheEvents.AgentConfigChanged("mcp registry"));
        } else {
            log.debug("MCP tool registry 재확인: {}개 도구 (변화 없음)", flat.size());
        }
    }

    private static Map<String, ToolDefinition> definitionsOf(Map<String, McpToolEntry> entries) {
        Map<String, ToolDefinition> defs = new HashMap<>();
        for (Map.Entry<String, McpToolEntry> e : entries.entrySet()) {
            defs.put(e.getKey(), e.getValue().definition());
        }
        return defs;
    }
}
