package com.daquv.quviagent.mcp;

import java.time.Clock;
import java.util.List;
import java.util.Map;

/**
 * 한 턴의 MCP 클라이언트 — 방금 받은 도구 목록을 잠깐 다시 쓴다. 릴레이로 도구를 만나는 오케스트레이터의 턴은 시작할 때 같은 목록을 여러 번
 * 필요로 한다(지시를 지을 때, quring 의 도구를 지을 때, {@code tools/list} 에 답할 때). 그때마다 서버를 부르면 느린 서버 하나가 턴의 시작을
 * 그만큼씩 잡는다.
 *
 * <p>계약: 겹쳐 부르면 한 번만 읽고 같은 답을 나눈다. 못 받은 것은 두지 않는다 — 다음 부름이 다시 읽는다. 나머지 호출은 그대로 넘긴다.
 * {@link #of} 로 지으면 하나뿐인 서버가 목록을 못 내도 던지지 않는다 — 여럿 가운데 하나일 때({@link McpServerSet})와 같이 그 대화의 지난 목록(없으면
 * 빈 목록)으로 서고 {@link #listFailures} 에 남는다. 동의가 없는 것({@link McpConsentRequired})은 그대로 던진다.
 */
public final class ReusedReads implements McpClient {

    /** 턴이 서는 동안은 넉넉히 덮고, 도는 턴이 도구를 다시 물으면 새로 읽는 길이. arbitrary. */
    static final long KEEP_MILLIS = 60_000;

    private final McpClient inner;
    private final Clock clock;
    // McpServerSet 이 묶지 않는 서버 하나일 때만 있다 — 묶은 것은 서버마다 같은 일을 스스로 한다.
    private final McpServerSet.Member only;
    private final McpServerSet.LastLists last;
    private List<McpToolSpec> tools;
    private long readAt;
    private volatile McpListFailure failure;

    public ReusedReads(McpClient inner, Clock clock) {
        this(inner, clock, null, null);
    }

    private ReusedReads(McpClient inner, Clock clock, McpServerSet.Member only, McpServerSet.LastLists last) {
        this.inner = inner;
        this.clock = clock;
        this.only = only;
        this.last = last;
    }

    /** @param last 그 대화의 턴들이 나눠 쥐는 지난 목록 */
    public static McpClient of(List<McpServerSet.Member> members, McpServerSet.LastLists last, Clock clock) {
        McpServerSet.Member only = members.size() == 1 && !members.get(0).viaPc() ? members.get(0) : null;
        return new ReusedReads(McpServerSet.of(members, last), clock, only, last);
    }

    @Override
    public synchronized List<McpToolSpec> listTools() {
        if (tools == null || clock.millis() - readAt >= KEEP_MILLIS) {
            tools = null;
            failure = null;
            try {
                tools = inner.listTools();
            } catch (McpConsentRequired e) {
                throw e;
            } catch (RuntimeException e) {
                if (only == null) {
                    throw e;
                }
                failure = new McpListFailure(only.host(), e);
                return last.of(only);
            }
            if (only != null) {
                last.keep(only, tools);
            }
            readAt = clock.millis();
        }
        return tools;
    }

    @Override
    public McpCallResult call(String toolName, Map<String, Object> arguments, McpAnswer answer) {
        return inner.call(toolName, arguments, answer);
    }

    @Override
    public List<McpPrompt> listPrompts() {
        return inner.listPrompts();
    }

    @Override
    public McpContext readContext() {
        return inner.readContext();
    }

    @Override
    public String readSkill(String uri) {
        return inner.readSkill(uri);
    }

    @Override
    public Resource readResource(String server, String uri) {
        return inner.readResource(server, uri);
    }

    @Override
    public Resource readResource(String uri) {
        return inner.readResource(uri);
    }

    @Override
    public boolean offersSubscription() {
        return inner.offersSubscription();
    }

    @Override
    public Subscription subscribe(String uri, Updates updates) {
        return inner.subscribe(uri, updates);
    }

    @Override
    public String serverName() {
        return inner.serverName();
    }

    @Override
    public List<McpListFailure> listFailures() {
        McpListFailure alone = failure;
        return alone == null ? inner.listFailures() : List.of(alone);
    }

    @Override
    public List<McpConsentRequired> consentPending() {
        return inner.consentPending();
    }

    @Override
    public List<McpPcUnreached> pcUnreached() {
        return inner.pcUnreached();
    }

    @Override
    public Map<String, String> toolServers() {
        return inner.toolServers();
    }

    @Override
    public List<String> attachedServers() {
        return inner.attachedServers();
    }

    @Override
    public String ownToolName(String exposed) {
        return inner.ownToolName(exposed);
    }

    @Override
    public ToolSource sourceOf(String exposed) {
        return inner.sourceOf(exposed);
    }

    @Override
    public void close() {
        inner.close();
    }
}
