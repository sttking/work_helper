package com.daquv.quviagent.mcp;

import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.regex.Pattern;

import lombok.extern.slf4j.Slf4j;

/**
 * quring 등록부의 MCP Server 목록 — 대화는 이 서버 모두에 붙고({@link #inConversation}), 앱처럼 대화 밖에서 부르는 쪽은 quring 이
 * 스스로 닿는 서버에만 붙는다({@link #all}). 앱은 서버가 스스로 밝힌 이름으로 그중 하나를 부른다. 어느
 * 서버도 특별하지 않다: 등록부 밖에서 서버 주소를 읽는 길을 새로 두지 않는다.
 *
 * <p>계약: 목록은 부를 때마다 등록부에서 읽는다 — 뺀 등록은 다음 부름부터 없다. 순서는 이름순이다 — 같은 이름을 밝히는 서버가 둘이면
 * 앞의 것이다. 서버가 밝힌 이름의 기억만 이 객체가 들고, {@link #only} 로 거른 것은 그 기억을 함께 쓴다.
 */
@Slf4j
public final class AttachedServers {

    // 둘 이상의 서버가 같은 이름의 도구를 내면 이 이름이 모델이 보는 도구 이름의 머리가 된다(McpServerSet) — 공급자들이 받는 도구
    // 이름(영문·숫자·_·-, 64자)에 들고, 머리와 도구 이름 사이의 "__" 가 이름 안에 생기지 않게 '_' 는 받지 않는다.
    public static final Pattern NAME = Pattern.compile("[a-z0-9](?:[a-z0-9-]{0,30}[a-z0-9])?");
    // 서버가 밝힌 이름은 서버를 고쳐 올리면 바뀔 수 있다 — 이만큼 지나면 다음 부름에서 다시 읽는다.
    private static final long IDENTITY_TTL_MS = 10 * 60_000L;

    private record Identity(String name, long readAtMs) {
    }

    public static final AttachedServers NONE = new AttachedServers(List::of);

    private final Supplier<List<McpServer>> servers;
    private final Clock clock;
    private final BiFunction<McpServer, Supplier<String>, McpClient> clients;
    private final Map<McpServer, Identity> identities;

    /** @param servers 등록부의 지금 목록 — 부를 때마다 읽는다 */
    public AttachedServers(Supplier<List<McpServer>> servers) {
        this(servers, Clock.systemUTC(), (s, token) -> HttpMcpClient.stateless(null, s.listed(), token, null));
    }

    AttachedServers(Supplier<List<McpServer>> servers, Clock clock,
                    BiFunction<McpServer, Supplier<String>, McpClient> clients) {
        this(servers, clock, clients, new ConcurrentHashMap<>());
    }

    private AttachedServers(Supplier<List<McpServer>> servers, Clock clock,
                            BiFunction<McpServer, Supplier<String>, McpClient> clients,
                            Map<McpServer, Identity> identities) {
        this.servers = servers;
        this.clock = clock;
        this.clients = clients;
        this.identities = identities;
    }

    /** PC 를 거쳐야 닿는 서버는 뺀다 — 거칠 PC 는 대화가 정한다. */
    public List<McpServer> all() {
        return servers.get().stream().filter(s -> !s.viaPc()).toList();
    }

    /** 이 가운데 {@code meets} 가 받는 이름의 서버만 — 목록은 이것도 부를 때마다 읽는다. */
    public AttachedServers only(Predicate<String> meets) {
        return new AttachedServers(() -> servers.get().stream().filter(s -> meets.test(s.name())).toList(), clock, clients,
                identities);
    }

    /** 부르는 사람 자신의 것으로 부르는 서버만 — 목록은 이것도 부를 때마다 읽는다. */
    public AttachedServers calledAsPerson() {
        return new AttachedServers(() -> servers.get().stream().filter(s -> s.authMode().callsAsPerson()).toList(), clock,
                clients);
    }

    public boolean isEmpty() {
        return all().isEmpty();
    }

    public List<McpServer> inConversation() {
        return servers.get();
    }

    /** 그 이름으로 등록된 서버 — 이름은 대소문자를 가리지 않는다. */
    public Optional<McpServer> registeredAs(String name) {
        return name == null ? Optional.empty()
                : all().stream().filter(s -> s.name().equalsIgnoreCase(name.strip())).findFirst();
    }

    /**
     * 대화에 붙는 서버 모두를 한 사람으로 부르는 클라이언트 — 서버 하나면 그 서버의 것, 여럿이면 {@link McpServerSet}.
     *
     * @param token 서버 → 그 서버에만 닿는 토큰. 요청마다 읽는다
     * @param route 그 대화의 길. null 이면 PC 를 거쳐야 닿는 서버는 뺀다
     */
    public McpClient client(Function<McpServer, Supplier<String>> token, PcRoute route) {
        List<McpServerSet.Member> members = (route == null ? all() : inConversation()).stream()
                .map(s -> s.viaPc()
                        ? McpServerSet.Member.viaPc(s.name(), s.url().getHost(),
                                HttpMcpClient.stateless(null, s.listed(), token.apply(s), route))
                        : new McpServerSet.Member(s.name(), s.url().getHost(), clients.apply(s, token.apply(s))))
                .toList();
        return McpServerSet.of(members, new McpServerSet.LastLists());
    }

    /**
     * 스스로 {@code serverInfo.name} 이 {@code name} 이라고 밝히는 첫 서버. 밝힌 이름을 아직 모르는 서버에는 {@code token} 이 준
     * 토큰으로 물어 기억한다 — 서버가 답하지 못하면 그 서버는 건너뛴다.
     *
     * @param token 서버 → 그 서버에만 닿는 그 사람의 토큰. 물어야 할 때만 읽는다
     * @throws McpConsentRequired 이름이 맞는 서버를 찾지 못했는데, 이름을 아직 모르는 어느 서버에 그 사람의 동의가 없어 물어볼 수 없었다
     * @throws McpKeyRequired     위와 같은데, 없는 것이 그 사람의 키다. 둘 다 있으면 앞선 서버의 것을 던진다
     */
    public Optional<McpServer> namedByItself(String name, Function<McpServer, Supplier<String>> token) {
        if (name == null || name.isBlank()) {
            return Optional.empty();
        }
        McpClientException pending = null;
        for (McpServer server : all()) {
            try {
                if (name.equals(identityOf(server, token))) {
                    return Optional.of(server);
                }
            } catch (McpConsentRequired | McpKeyRequired e) {
                pending = pending == null ? e : pending;
            }
        }
        if (pending != null) {
            throw pending;
        }
        return Optional.empty();
    }

    // 읽지 못하면 지난 이름을 쓴다 — 잠깐 못 닿은 서버의 앱이 그 사이 "없는 서버" 로 답하지 않게.
    private String identityOf(McpServer server, Function<McpServer, Supplier<String>> token) {
        Identity known = identities.get(server);
        long now = clock.millis();
        if (known != null && now - known.readAtMs() < IDENTITY_TTL_MS) {
            return known.name();
        }
        McpClient client = clients.apply(server, token.apply(server));
        try {
            String name = client.serverName();
            identities.put(server, new Identity(name, now));
            return name;
        } catch (McpConsentRequired | McpKeyRequired e) {
            throw e;
        } catch (McpClientException e) {
            log.warn("MCP Server {} did not say its name: {}", server.name(), e.getMessage());
            return known == null ? null : known.name();
        } finally {
            client.close();
        }
    }
}
