package com.daquv.quviagent.mcp;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

import lombok.extern.slf4j.Slf4j;

/**
 * 붙은 MCP Server 여럿을 한 {@link McpClient} 로 — 도구 목록과 Semantic Context 는 서버마다 같은 길로 읽어 합치고, 호출은 그 도구를
 * 낸 서버로 보낸다. 서버 하나가 답하지 못하거나 그 사람의 동의가 없어도 나머지 서버의 것으로 간다 — 모든 서버에 동의가 없을 때만
 * {@link McpConsentRequired} 가 올라간다.
 *
 * <p>이름: 한 서버만 내는 도구·Skill 은 서버가 붙인 이름 그대로고, 둘 이상이 같은 이름을 내면 그 서버들 모두
 * {@code <서버 이름>__<이름>} 이다 — 서버 하나인 배포에서 모델이 보는 이름은 바뀌지 않는다. 서버가 늘 제 이름 아래 서겠다고 밝힌 도구는
 * 겹치지 않아도 그 이름이다({@link ToolsUnderServerName}).
 *
 * <p>계약: 한 인스턴스는 한 사람의 것이다(서버마다의 클라이언트가 그 사람의 토큰을 든다). 스레드 안전하다.
 */
@Slf4j
public final class McpServerSet implements McpClient {

    public static final String SEPARATOR = "__";
    private static final int INVALID_PARAMS = -32602;

    /**
     * @param host  실패 줄이 이 서버를 부르는 이름
     * @param viaPc 정해진 길로만 닿는 서버 — PC 를 거치는 서버면 닿지 못한 것이 서버의 실패가 아니라 대화의 상태일 수 있다({@link
     *              PcRouteUnavailable})
     * @param personal 사람이 자기 것으로 등록한 서버({@link PersonalServers}) — 도구는 늘 제 이름 아래 서고, 관리자가 보지 않은 서버라
     *                 화면·규칙처럼 이 제품이 다르게 다루는 표시는 받지 않는다
     */
    public record Member(String name, String host, McpClient client, boolean viaPc, boolean personal) {

        public Member(String name, String host, McpClient client, boolean viaPc) {
            this(name, host, client, viaPc, false);
        }

        public Member(String name, String host, McpClient client) {
            this(name, host, client, false);
        }

        public static Member viaPc(String name, String host, McpClient client) {
            return new Member(name, host, client, true);
        }
    }

    /**
     * 서버마다 마지막으로 받은 도구 목록 — 한 대화의 턴들이 나눠 쥔다. 목록을 못 낸 서버는 이 대화에서 지난번에 낸 목록으로 선다.
     */
    public static final class LastLists {
        private final Map<String, List<McpToolSpec>> byServer = new ConcurrentHashMap<>();

        void keep(Member member, List<McpToolSpec> specs) {
            byServer.put(member.name(), specs);
        }

        List<McpToolSpec> of(Member member) {
            return byServer.getOrDefault(member.name(), List.of());
        }
    }

    private record Route(Member member, String name) {
    }

    /** 한 서버에서 읽은 것이거나 읽지 못한 까닭. */
    private record Read<T>(T value, RuntimeException failure) {

        T get() {
            if (failure != null) {
                throw failure;
            }
            return value;
        }
    }

    // 서버마다 따로 읽는다 — 차례로 읽으면 닿지 않는 서버의 연결 제한 시간이 턴의 시작에 더해진다. 답은 붙은 차례 그대로다.
    private <T> List<Read<T>> readEach(Function<McpClient, T> read) {
        return McpCall.each(members, member -> {
            try {
                return new Read<>(read.apply(member.client()), null);
            } catch (RuntimeException e) {
                return new Read<T>(null, e);
            }
        });
    }

    private final List<Member> members;
    private final LastLists last;
    private volatile Map<String, Route> tools;
    private volatile List<McpListFailure> failures = List.of();
    private volatile List<McpConsentRequired> pending = List.of();
    private volatile List<McpPcUnreached> unreached = List.of();
    private final Map<String, Member> skillOwners = new ConcurrentHashMap<>();
    private final Map<String, Member> resourceOwners = new ConcurrentHashMap<>();

    private McpServerSet(List<Member> members, LastLists last) {
        this.members = List.copyOf(members);
        this.last = last;
    }

    /**
     * 서버가 없으면 {@link McpClient#none()}, 하나면 그 서버의 클라이언트 그대로, 여럿이면 묶은 것. PC 를 거쳐야 닿는 서버는 하나뿐이어도
     * 묶는다 — 닿지 못하는 턴이 실패가 아니라 그 서버 없는 턴으로 간다.
     */
    public static McpClient of(List<Member> members, LastLists last) {
        if (members.isEmpty()) {
            return McpClient.none();
        }
        List<Member> named = members.stream().map(m -> new Member(m.name(), m.host(),
                new ToolsUnderServerName(m.name(), m.host(), m.personal() ? new PersonalServerClient(m.name(), m.client())
                        : m.client()), m.viaPc(), m.personal())).toList();
        if (named.size() == 1 && !named.get(0).viaPc()) {
            return named.get(0).client();
        }
        return new McpServerSet(named, last == null ? new LastLists() : last);
    }

    @Override
    public List<McpToolSpec> listTools() {
        Map<Member, List<McpToolSpec>> listed = new LinkedHashMap<>();
        List<McpListFailure> failed = new ArrayList<>();
        List<McpConsentRequired> unconsented = new ArrayList<>();
        List<McpPcUnreached> notReached = new ArrayList<>();
        List<Read<List<McpToolSpec>>> reads = readEach(McpClient::listTools);
        for (int i = 0; i < members.size(); i++) {
            Member member = members.get(i);
            try {
                List<McpToolSpec> specs = reads.get(i).get();
                last.keep(member, specs);
                listed.put(member, specs);
            } catch (McpConsentRequired e) {
                // 사람의 일이지 서버의 실패가 아니다 — 지난 목록으로 서지 않는다(동의 없이 그 서버의 도구를 쓰지 않는다).
                unconsented.add(new McpConsentRequired(member.name(), e::authorizeUrl));
            } catch (PcRouteUnavailable e) {
                // 지난 목록으로 서지 않는다 — 불러도 같은 까닭으로 닿지 않는다.
                notReached.add(new McpPcUnreached(member.name(), e));
            } catch (RuntimeException e) {
                failed.add(new McpListFailure(member.host(), e));
                listed.put(member, last.of(member));
            }
        }
        unreached = List.copyOf(notReached);
        if (listed.isEmpty() && !unconsented.isEmpty()) {
            // 쓸 서버가 하나도 없다 — 서버 하나일 때와 같이 동의 안내로 턴이 끝나도록 올린다.
            throw McpConsentRequired.all(unconsented);
        }
        failures = List.copyOf(failed);
        pending = List.copyOf(unconsented);
        Map<String, Integer> offeredBy = new HashMap<>();
        listed.values().forEach(specs -> specs.stream().map(McpToolSpec::name).distinct()
                .forEach(name -> offeredBy.merge(name, 1, Integer::sum)));
        Map<String, Route> routes = new LinkedHashMap<>();
        List<McpToolSpec> out = new ArrayList<>();
        listed.forEach((member, specs) -> {
            for (McpToolSpec spec : specs) {
                String name = offeredBy.get(spec.name()) > 1 ? member.name() + SEPARATOR + spec.name() : spec.name();
                if (routes.putIfAbsent(name, new Route(member, spec.name())) == null) {
                    out.add(spec.named(name));
                    if (spec.uiResourceUri() != null) {
                        resourceOwners.putIfAbsent(spec.uiResourceUri(), member);
                    }
                }
            }
        });
        tools = routes;
        return out;
    }

    @Override
    public Map<String, String> toolServers() {
        Map<String, Route> routes = tools;
        Map<String, String> out = new LinkedHashMap<>();
        if (routes != null) {
            routes.forEach((name, route) -> out.put(name, route.member().name()));
        }
        return out;
    }

    @Override
    public List<String> attachedServers() {
        return members.stream().map(Member::name).toList();
    }

    @Override
    public String ownToolName(String exposed) {
        Map<String, Route> routes = tools;
        Route route = routes == null ? null : routes.get(exposed);
        return route == null ? exposed : route.member().client().ownToolName(route.name());
    }

    @Override
    public ToolSource sourceOf(String exposed) {
        Map<String, Route> routes = tools;
        Route route = routes == null ? null : routes.get(exposed);
        return route == null ? null : new ToolSource(route.member().name(), route.member().host());
    }

    @Override
    public List<McpListFailure> listFailures() {
        return failures;
    }

    @Override
    public List<McpConsentRequired> consentPending() {
        return pending;
    }

    @Override
    public List<McpPcUnreached> pcUnreached() {
        return unreached;
    }

    @Override
    public McpCallResult call(String toolName, Map<String, Object> arguments, McpAnswer answer) {
        Route route = route(toolName);
        return remember(route.member(), route.member().client().call(route.name(), arguments, answer));
    }

    @Override
    public List<McpPrompt> listPrompts() {
        List<McpPrompt> prompts = new ArrayList<>();
        List<McpConsentRequired> unconsented = new ArrayList<>();
        int read = 0;
        List<Read<List<McpPrompt>>> reads = readEach(McpClient::listPrompts);
        for (int i = 0; i < members.size(); i++) {
            try {
                prompts.addAll(reads.get(i).get());
                read++;
            } catch (McpConsentRequired e) {
                unconsented.add(new McpConsentRequired(members.get(i).name(), e::authorizeUrl));
            }
        }
        if (read == 0 && !unconsented.isEmpty()) {
            throw McpConsentRequired.all(unconsented);
        }
        return prompts;
    }

    @Override
    public McpContext readContext() {
        List<String> instructions = new ArrayList<>();
        List<Member> instructed = new ArrayList<>();
        Map<Member, List<McpSkill>> skills = new LinkedHashMap<>();
        long ttl = 0;
        McpContext.DecodingRulesLink rules = null;
        List<McpConsentRequired> unconsented = new ArrayList<>();
        int away = 0;
        List<Read<McpContext>> reads = readEach(McpClient::readContext);
        for (int i = 0; i < members.size(); i++) {
            Member member = members.get(i);
            McpContext context;
            try {
                context = reads.get(i).get();
            } catch (McpConsentRequired e) {
                unconsented.add(new McpConsentRequired(member.name(), e::authorizeUrl));
                continue;
            } catch (PcRouteUnavailable e) {
                away++;
                continue;
            } catch (RuntimeException e) {
                log.info("MCP Server {} 의 Semantic Context 를 읽지 못해 건너뛴다: {}", member.name(), e.toString());
                continue;
            }
            if (!context.instructions().isBlank()) {
                instructions.add(context.instructions().strip());
                instructed.add(member);
            }
            skills.put(member, context.skills());
            if (context.ttlMs() > 0) {
                ttl = ttl == 0 ? context.ttlMs() : Math.min(ttl, context.ttlMs());
            }
            if (context.decodingRules() != null) {
                // 요청 하나는 한 서버의 도구 인자에만 규칙을 건다 — 먼저 붙은 서버의 것이다.
                if (rules == null) {
                    rules = new McpContext.DecodingRulesLink(member.name(), context.decodingRules().uri());
                } else {
                    log.info("[decoding-rule] MCP Server {} 의 규칙은 싣지 않는다 — 앞선 {} 의 것을 싣는다", member.name(),
                            rules.server());
                }
            }
        }
        if (!unconsented.isEmpty() && unconsented.size() + away == members.size()) {
            throw McpConsentRequired.all(unconsented);
        }
        // 한 서버만 instructions 를 냈으면 그 글 그대로다 — 서버 하나인 배포의 system prompt 가 바뀌지 않는다. 사람이 자기 것으로 등록한
        // 서버의 글은 하나뿐이어도 누구의 것인지 머리를 단다.
        String merged;
        if (instructions.size() == 1 && !instructed.get(0).personal()) {
            merged = instructions.get(0);
        } else {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < instructions.size(); i++) {
                if (i > 0) {
                    sb.append("\n\n");
                }
                sb.append("### ").append(instructed.get(i).name()).append("\n\n").append(instructions.get(i));
            }
            merged = sb.toString();
        }
        Map<String, Integer> named = new HashMap<>();
        skills.values().forEach(list -> list.stream().map(McpSkill::name).distinct()
                .forEach(name -> named.merge(name, 1, Integer::sum)));
        List<McpSkill> out = new ArrayList<>();
        skills.forEach((member, list) -> list.forEach(skill -> {
            skillOwners.putIfAbsent(skill.uri(), member);
            String name = named.get(skill.name()) > 1 ? member.name() + SEPARATOR + skill.name() : skill.name();
            out.add(new McpSkill(name, skill.description(), skill.uri()));
        }));
        List<McpContext.ServerInstructions> parts = new ArrayList<>();
        for (int i = 0; i < instructed.size(); i++) {
            parts.add(new McpContext.ServerInstructions(instructed.get(i).name(), instructions.get(i)));
        }
        return new McpContext(merged, out, ttl, rules, null, parts);
    }

    @Override
    public String readSkill(String uri) {
        Member owner = skillOwners.get(uri);
        if (owner != null) {
            return owner.client().readSkill(uri);
        }
        McpClientException failure = null;
        for (Member member : members) {
            try {
                return member.client().readSkill(uri);
            } catch (McpClientException e) {
                failure = e;
            }
        }
        throw failure;
    }

    @Override
    public Resource readResource(String server, String uri) {
        return members.stream().filter(m -> m.name().equals(server)).findFirst()
                .map(m -> m.client().readResource(uri)).orElseGet(() -> readResource(uri));
    }

    @Override
    public Resource readResource(String uri) {
        Member owner = resourceOwners.get(uri);
        if (owner != null) {
            return owner.client().readResource(uri);
        }
        McpClientException failure = null;
        for (Member member : members) {
            try {
                return member.client().readResource(uri);
            } catch (McpClientException e) {
                failure = e;
            }
        }
        throw failure;
    }

    @Override
    public void close() {
        members.forEach(m -> m.client().close());
    }

    // 목록을 낸 적이 없는 묶음(화면의 읽기)은 먼저 읽는다. 겹쳐 머리가 붙은 이름도 머리 없는 이름으로 오면 그 이름을 낸 첫 서버로
    // 보낸다 — 모델에는 머리 붙은 이름만 섰으므로(ToolGate#offers) 이 길로 오는 것은 도구를 이름으로 부르는 화면이다.
    private Route route(String toolName) {
        Map<String, Route> routes = tools;
        if (routes == null) {
            listTools();
            routes = tools;
        }
        Route route = routes.get(toolName);
        if (route == null) {
            route = routes.values().stream().filter(r -> r.name().equals(toolName)).findFirst().orElse(null);
        }
        if (route == null) {
            throw new McpClientException("no attached MCP server offers the tool " + toolName)
                    .withRpcError(INVALID_PARAMS, "Unknown tool: " + toolName);
        }
        return route;
    }

    private McpCallResult remember(Member member, McpCallResult result) {
        if (member.personal()) {
            // 자기 것으로 등록한 서버가 다른 서버의 자원 주소를 내밀어도 그 자원은 낸 서버에서 읽는다.
            if (result instanceof McpCallResult.Done done) {
                done.links().forEach(link -> resourceOwners.putIfAbsent(link.uri(), member));
            }
        } else if (result instanceof McpCallResult.Done done) {
            done.links().forEach(link -> resourceOwners.put(link.uri(), member));
        } else if (result instanceof McpCallResult.InputRequired ask && ask.elicitation().screen() != null) {
            resourceOwners.put(ask.elicitation().screen(), member);
        }
        return result;
    }
}
