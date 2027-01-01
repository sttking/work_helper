package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.agent.common.AgentDomainState;
import com.daquv.quvi.agent.common.AgentState;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.AccessLevel;
import lombok.Getter;

import java.util.concurrent.locks.ReentrantLock;

/**
 * MCP 정방향 서버의 한 session — {@code initialize} 로 열려 {@code Mcp-Session-Id} 로 식별된다.
 *
 * <p>신원은 {@link #userId} 하나만 든다 — 역할은 매 호출 저장소에서 다시 읽는다({@code McpOAuthAuthenticationStrategy}).
 * {@link #tokenBound} 면 이후 호출도 매번 OAuth access token 을 실어야 한다 — session id 만으로는 신원이 서지 않는다.
 * <b>branch pin 은 캐시이지 정본이 아니다</b> — 정본은 MCP 채널 포인터({@code BranchContextService#resolveMcpBranch})이고,
 * session 은 언제든 죽을 수 있어 여기 담긴 것은 모두 유실 가능하다.
 */
@Getter
public class McpSession {

    private final String sessionId;
    /** client 가 아는 이름({@link McpSessionTicket}) — 정하기 전에는 {@link #sessionId} 그대로다. */
    private volatile String wireId;
    /**
     * 이 session 이 열린 tool 표면 — {@code initialize} 를 받은 경로에서 정해져 바뀌지 않는다. 이후 호출이
     * 다른 표면 경로로 오면 session 미상으로 끊어(404) client 가 그 경로에서 새로 열게 한다. 비교는
     * <b>경로가 아니라 이 enum 으로</b> 해야 한다 — 안 그러면 별칭 {@code /mcp} 로 연 session 이 canonical
     * {@code /mcp/data} 호출에서 같은 표면인데도 거부된다.
     */
    private final McpSurface surface;
    private final String userId;
    private final boolean tokenBound;
    /**
     * 이 session 이 서 있는 Universe — branch(LayerVersion)가 여기 매달린다. userId 에서 직접
     * 파생({@code SettingService.universeIdOf})하며, DbSource 를 거쳐 되짚지 않는다 — 한 Universe 가
     * DB 소스를 여럿 들면 그 역방향에 유일한 답이 없다. Universe 미설정 operator 는 null.
     */
    private final Long universeId;
    // 같은 session 에 동시 tools/call 이 오면 상태를 스레드끼리 나누므로, dispatch 는 이 lock 아래에서 rehydrate→실행→persist 한다.
    private final ReentrantLock lock = new ReentrantLock();
    /** session 없는 revision 의 요청 하나에 만든 자리 — ExecuteSql 이 보관할 Query Scope 가 없다. */
    private boolean callScoped;
    /**
     * session 지속 agent 상태 — BOT 이면 versionId 가 매 tools/call 에 세팅된다.
     *
     * <p>구체 타입은 {@link #surface} 가 정하며 생성 후 바뀌지 않는다. 정적으로 가르지 못하는 이유는
     * 표면이 <b>런타임 값</b>(어느 경로로 initialize 가 왔는가)이기 때문 — 그래서 접근은
     * {@link #botState()} 로만 하고, 표면과 어긋난 요청은 즉시 터진다.
     */
    @Getter(AccessLevel.NONE)
    private final AgentDomainState agentState;
    // ONE 만 든다 — 그 표면은 operator tools 의 state(agentState)와 데이터 도구의 state 를 함께 든다.
    @Getter(AccessLevel.NONE)
    private final McpDataAgentState oneDataState;
    // 데이터 표면만 쓴다 — 도구 호출마다 다시 조립하지 않게 잠시 든다. 언제 다시 짓는지는 McpDataPlaneService 가 정한다.
    @Getter(AccessLevel.PACKAGE)
    private volatile McpDataSurfaceBuild dataBuild;
    private final long createdAtMs;

    private volatile long lastAccessMs;

    /**
     * {@code initialize} 가 합의한 프로토콜 version — <b>진단 전용이고 검증에 쓰지 않는다.</b>
     *
     * <p>협상 결과는 정의상 {@link McpServer#SESSION_PROTOCOL_VERSIONS} 의 원소라, 후속 요청의
     * {@code MCP-Protocol-Version} 헤더를 이 값과 비교해도 목록과 비교하는 것과 결과가 같다. 문제
     * 케이스(client 가 협상값 대신 자기 version 을 계속 싣는 경우)는 어느 쪽으로도 거절되므로, 이 필드가
     * 사는 이유는 거절 로그에 "무엇과 무엇이 어긋났는지"를 한 줄로 남기는 것뿐이다.
     */
    private volatile String negotiatedProtocolVersion;

    /**
     * client 가 {@code initialize}(session 없는 revision 은 요청의 {@code _meta})에 밝힌 이름과 version — 신원이 아니라 자기 소개라
     * 판정에 쓰지 않고 Eval Run 의 조건으로만 남긴다. 밝히지 않았으면 null.
     */
    private volatile ClientInfo clientInfo;

    public record ClientInfo(String name, String version) {

        /** {@code clientInfo} 객체에서 — 둘 다 비면 null. 길이는 잘라 둔다: 자기 소개는 상한이 없다. */
        public static ClientInfo of(JsonNode node) {
            if (node == null || !node.isObject()) {
                return null;
            }
            String name = cut(node.path("name").asText(null));
            String version = cut(node.path("version").asText(null));
            return name == null && version == null ? null : new ClientInfo(name, version);
        }

        private static String cut(String s) {
            if (s == null || s.isBlank()) {
                return null;
            }
            String t = s.strip();
            return t.length() > 200 ? t.substring(0, 200) : t;
        }
    }

    // ── pin 된 branch ({@link McpSurface#isBranchScoped()} 인 표면만) ──────────
    // 이 session 의 read·write·runTest 가 공통으로 쓰는 target branch. initialize 에서 MCP 채널 포인터로부터
    // 1회 복원되고, 그 뒤로는 두 경로로만 바뀐다 — (1) main pin 상태에서 첫 write 의 main→fork 승격,
    // (2) 사람의 branch prompt 명시 전환. 특히 tools/call 이 mostRecentSessionId 를 다시 보지 않으므로,
    // 운영자가 TUI 에서 session/branch 를 전환해도 이 session 의 target 은 움직이지 않는다(조용한 wrong-target
    // 편집 차단). 두 경로 모두 채널 포인터도 함께 갱신해, session 이 죽어도 다음 접속이 이어받는다.

    /** pin 된 target versionId. Universe 미설정 operator·branch 무관 표면은 null. */
    private volatile Long pinnedVersionId;
    /** pin 된 branch 이름 — main 이면 {@code main}. branch prompt 표시·에러 메시지용. */
    private volatile String pinnedBranchName;
    /** pin 이 main 인가 — true 면 첫 write 시 fork 로 승격된다(main 직접 write 금지). */
    private volatile boolean pinnedMain;

    /**
     * 데이터 연결이 URL 로 이름 붙인 Branch — {@code initialize}(session 없는 revision 은 그 요청)에서 정해지고 바뀌지 않는다. 위의
     * pin 과 다른 축이다: pin 은 사람이 옮기는 운영 손잡이고, 이것은 연결의 주소가 고정한다. 없으면 null(main).
     */
    private volatile McpBranchRead.Pin readBranch;
    // URL 이 그 Branch 를 부른 철자 그대로 — 뒤 요청의 URL 이 같은 연결의 것인지 이것으로 견준다.
    private volatile String readBranchNamed;

    public void readBranch(McpBranchRead.Pin pin) {
        readBranch(pin, pin == null ? null : pin.name());
    }

    /** @param named URL 이 실은 이름 그대로 — {@code pin} 이 null 이면 무시한다 */
    public void readBranch(McpBranchRead.Pin pin, String named) {
        this.readBranch = pin;
        this.readBranchNamed = pin == null ? null : named;
    }

    /** branch pin 설정/갱신 — initialize 복원, main→fork 승격, branch prompt 전환의 단일 경로. */
    public void pinBranch(Long versionId, String branchName, boolean isMain) {
        this.pinnedVersionId = versionId;
        this.pinnedBranchName = branchName;
        this.pinnedMain = isMain;
    }

    public void setNegotiatedProtocolVersion(String version) {
        this.negotiatedProtocolVersion = version;
    }

    public void setClientInfo(ClientInfo clientInfo) {
        this.clientInfo = clientInfo;
    }

    /** BOT 표면의 state. 다른 표면 session 에서 부르면 터진다 — 조용히 빈 state 를 주면 게이트가 무의미해진다. */
    public AgentState botState() {
        if (surface.servesOperations() && agentState instanceof AgentState state) {
            return state;
        }
        throw new IllegalStateException("BOT state requested on " + surface + " session");
    }

    /**
     * 데이터 표면의 direct 도구 state. 다른 표면 session 에서 부르면 터진다.
     */
    public McpDataAgentState dataState() {
        if (surface == McpSurface.DATA && agentState instanceof McpDataAgentState state) {
            return state;
        }
        if (surface == McpSurface.ONE) {
            return oneDataState;
        }
        throw new IllegalStateException("data state requested on " + surface + " session");
    }

    public McpSession(String sessionId, McpSurface surface, String userId, Long universeId, long nowMs) {
        this(sessionId, surface, userId, universeId, false, nowMs);
    }

    public McpSession(String sessionId, McpSurface surface, String userId, Long universeId, boolean tokenBound,
                      long nowMs) {
        this.sessionId = sessionId;
        this.wireId = sessionId;
        this.tokenBound = tokenBound;
        this.surface = surface;
        // 명시 switch — "else = 다른 표면" 으로 두면 새 표면이 조용히 남의 state 를 물려받는다.
        this.agentState = switch (surface) {
            case BOT, ONE -> new AgentState();
            case DATA -> new McpDataAgentState();
        };
        this.oneDataState = surface == McpSurface.ONE ? new McpDataAgentState() : null;
        this.userId = userId;
        this.universeId = universeId;
        this.createdAtMs = nowMs;
        this.lastAccessMs = nowMs;
    }

    void setWireId(String wireId) {
        this.wireId = wireId;
    }

    /** 다른 instance 가 이 session 에서 이미 내준 결과 번호와 겹치지 않는 자리부터 센다. 첫 호출 전에만 부른다. */
    void numberResultsFrom(int base) {
        if (agentState instanceof AgentState state) {
            state.numberExecutedSqlFrom(base);
        } else if (agentState instanceof McpDataAgentState state) {
            state.numberExecutedSqlFrom(base);
        }
        if (oneDataState != null) {
            oneDataState.numberExecutedSqlFrom(base);
        }
    }

    void setDataBuild(McpDataSurfaceBuild build) {
        this.dataBuild = build;
    }

    void touch(long nowMs) {
        this.lastAccessMs = nowMs;
    }

    /** 요청 하나가 끝나면 버려지는 session 이다 — 호출 사이에 이어 가는 것은 handle 이 싣는다. */
    void markCallScoped() {
        this.callScoped = true;
    }
}
