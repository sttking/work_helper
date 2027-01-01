package com.daquv.quvi.service.mcp.server;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.web.util.matcher.AntPathRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * MCP 정방향 서버 공용 상수 — control-plane.
 *
 * <p>값은 client 미러({@code service/mcp/HttpMcpToolClient})에서 확정 — 방향만 반전한다.
 */
public final class McpServer {

    private McpServer() {}

    /**
     * 정방향 JSON-RPC 엔드포인트(단일 POST). 두 경로가 같은 문 하나({@link McpSurface#ONE})다 — {@link #ENDPOINT_LEGACY} 는
     * client 설정이 작업자 머신에 있어 서버가 옮길 수 없으므로 남긴 <b>별칭</b>이다. redirect 가 아니라
     * 같은 핸들러에 매핑하는 별칭인 것이 요점 — POST redirect 는 {@code Authorization} 이 탈락할 수
     * 있고(스택마다 다름), 301/302 는 method 를 GET 으로 격하하며, quvi context-path({@code /v3}) 가
     * 섞인 {@code Location} 을 프록시가 다시 써야 한다.
     */
    public static final String ENDPOINT_DATA = "/mcp/data";
    public static final String ENDPOINT_LEGACY = "/mcp";

    /**
     * 비밀 카드의 문 — MCP client 가 링크로 연 카드({@code McpSecretCard})를 그 사람이 자기 access token 으로 읽고(GET) 누른다
     * ({@code /apply}·{@code /cancel}). JSON-RPC 문이 아니라 REST 이고, token 의 audience 는 문 하나의 주소({@link #ENDPOINT_DATA})
     * 그대로다. 브라우저의 로그인 사람이 아니라 token 이 신원이라 위임 헤더(web_quvi 의 key)로는 서지 않는다.
     */
    public static final String ENDPOINT_SECRET_CARDS = ENDPOINT_DATA + "/secret-cards";
    public static final String ENDPOINT_SECRET_CARD_APPLY = ENDPOINT_SECRET_CARDS + "/apply";
    public static final String ENDPOINT_SECRET_CARD_CANCEL = ENDPOINT_SECRET_CARDS + "/cancel";

    private static final List<String> SECRET_CARD_PATHS = List.of(
            ENDPOINT_SECRET_CARDS, ENDPOINT_SECRET_CARD_APPLY, ENDPOINT_SECRET_CARD_CANCEL);

    /**
     * 비밀 카드의 문 매처 — Audit Log 입구가 {@code /mcp/} 아래를 통째로 빼면서 이 문의 쓰기까지 빼지 않게, License 문이
     * JSON-RPC 의 답(200)을 이 문에 하지 않게 가르는 데 쓴다.
     */
    public static final RequestMatcher SECRET_CARD_MATCHER = new OrRequestMatcher(
            SECRET_CARD_PATHS.stream().<RequestMatcher>map(AntPathRequestMatcher::new).toList());

    /**
     * 경로 → 표면. <b>정방향 경로 목록의 유일한 정본</b> — {@link #ENDPOINT_MATCHER} 와
     * {@link #surfaceOf} 가 둘 다 여기서 나온다. 경로를 늘리면 여기 한 줄이다.
     *
     * <p>⛔ {@code /mcp/**} 와일드카드 금지 — {@code /mcp/oauth/**}(client 축 OAuth)가 형제 경로라
     * 함께 잡히면 그쪽 api key 인증이 사라진다. 명시 목록이어야 한다.
     */
    private static final Map<RequestMatcher, McpSurface> PATH_TO_SURFACE = pathToSurface();

    private static Map<RequestMatcher, McpSurface> pathToSurface() {
        Map<RequestMatcher, McpSurface> map = new LinkedHashMap<>();
        for (String path : List.of(ENDPOINT_DATA, ENDPOINT_LEGACY)) {
            map.put(new AntPathRequestMatcher(path), McpSurface.ONE);
        }
        // 비밀 카드의 문도 같은 목록에 선다 — 따로 두면 API key 전략이 이 경로에서 위임 헤더로 신원을 세운다.
        for (String path : SECRET_CARD_PATHS) {
            map.put(new AntPathRequestMatcher(path), McpSurface.ONE);
        }
        return map;
    }

    /**
     * 정방향 엔드포인트 전체 매처 — <b>context-path 무관</b>. {@code pathWithinApplication}(context-path 를
     * strip 한 앱-상대 경로)에 매칭하므로, 운영 환경에서 quvi context-path 가 {@code /v3} 이거나 고객사
     * WAR 컨텍스트로 바뀌어도(예: {@code /quvi/v3/mcp}) 안전하다. {@code request.getRequestURI()} 하드코딩
     * 비교는 context-path 를 포함해 깨지므로 금지.
     *
     * <p>이 매처는 정반대 목적 두 곳에서 쓰인다 — MCP 의 인증 전략은 "매칭되면 내 것", {@code ApiKeyAuthenticationStrategy}
     * 는 "매칭되면 손 뗀다". MCP 는 위임 헤더({@code X-Quvi-User-Id})를 받지 않으므로 api key + 헤더 1-layer 가 어느 경로에서도
     * 신원을 세우면 안 된다. 경로 목록을 두 벌로 갈라두면 언젠가 한쪽만 갱신돼 <b>새 엔드포인트가 위임 헤더로 조용히
     * 통과</b>하므로 목록은 {@link #PATH_TO_SURFACE} 하나다.
     */
    public static final RequestMatcher ENDPOINT_MATCHER = new OrRequestMatcher(
            PATH_TO_SURFACE.keySet().stream().toList());

    /** 이 요청의 경로가 서는 표면 — 정방향 경로면 늘 {@link McpSurface#ONE}, 아니면 empty. */
    public static Optional<McpSurface> surfaceOf(HttpServletRequest request) {
        for (Map.Entry<RequestMatcher, McpSurface> entry : PATH_TO_SURFACE.entrySet()) {
            if (entry.getKey().matches(request)) {
                return Optional.of(entry.getValue());
            }
        }
        return Optional.empty();
    }

    /** {@code Authorization: Bearer} 의 값. 없으면 null. */
    public static String bearerOf(HttpServletRequest request) {
        String header = request.getHeader("Authorization");
        return header != null && header.startsWith("Bearer ") ? header.substring("Bearer ".length()).trim() : null;
    }

    /** 광고할 MCP 프로토콜 version — client 상수({@code HttpMcpToolClient.PROTOCOL_VERSION})와 일치. */
    public static final String PROTOCOL_VERSION = "2025-06-18";

    /**
     * {@code initialize} 로 session 을 여는 revision 중 우리가 말할 수 있는 것 — {@code initialize} 협상과
     * {@code MCP-Protocol-Version} 헤더 검증이 같은 목록을 본다. 두 벌로 갈라두면 "협상은 통과했는데 후속 요청이
     * 400" 이 난다.
     */
    public static final Set<String> SESSION_PROTOCOL_VERSIONS = Set.of("2025-06-18", "2025-03-26");

    /**
     * session 없는 revision — {@code initialize}·{@code Mcp-Session-Id}·GET 스트림이 없고 매 요청이 자기 version 을
     * {@code _meta} 와 헤더에 싣는다. 한 endpoint 가 두 갈래를 함께 받으며, 어느 갈래인지는 요청마다 정한다.
     */
    public static final Set<String> STATELESS_PROTOCOL_VERSIONS = Set.of("2026-07-28");

    /** 우리가 받는 version 전부, 새것부터 — {@code server/discover} 와 version 거절의 {@code supported} 가 이것이다. */
    public static List<String> allProtocolVersions() {
        List<String> all = new ArrayList<>(STATELESS_PROTOCOL_VERSIONS);
        all.addAll(SESSION_PROTOCOL_VERSIONS);
        all.sort(Comparator.reverseOrder());
        return all;
    }

    /**
     * 헤더가 session 없는 revision 을 말하는가 — body 를 읽지 못하는 필터가 쓰는 판정이다. 그 revision 은 헤더와
     * {@code _meta} 가 같아야 하고 다르면 컨트롤러가 거절하므로, 필터가 헤더만 보고 갈라도 어긋난 요청은 통과하지 못한다.
     */
    public static boolean declaresStatelessVersion(HttpServletRequest request) {
        String header = request.getHeader(HEADER_PROTOCOL_VERSION);
        return header != null && STATELESS_PROTOCOL_VERSIONS.contains(header.trim());
    }

    /**
     * 헤더가 없을 때 가정하는 version. 헤더 자체가 2025-06-18 에 도입돼서, 안 보내는 client 는 그 이전
     * version 이라고 보는 것이 스펙의 규정이다 — 없다고 거절하면 옛 version client 가 전부 끊긴다.
     */
    public static final String PROTOCOL_VERSION_ASSUMED_WHEN_ABSENT = "2025-03-26";

    /**
     * {@code initialize} 이후 요청의 {@code MCP-Protocol-Version} 헤더를 받는가 — 헤더가 없으면
     * {@link #PROTOCOL_VERSION_ASSUMED_WHEN_ABSENT} 로 본다.
     */
    public static boolean acceptsSessionVersionHeader(String header) {
        String version = (header == null || header.isBlank()) ? PROTOCOL_VERSION_ASSUMED_WHEN_ABSENT : header.trim();
        return SESSION_PROTOCOL_VERSIONS.contains(version);
    }

    /**
     * {@code initialize} 협상 — client 가 부른 version 을 말할 수 있으면 그대로 받고, 아니면 우리가 쓸 version 을 돌려준다.
     * 자기 상수를 무조건 되돌려주면 client 는 합의됐다고 믿고 못 알아듣는 말을 하게 된다.
     *
     * @param requested {@code params.protocolVersion} — 없으면 null
     */
    public static String negotiateSessionVersion(String requested) {
        return requested != null && SESSION_PROTOCOL_VERSIONS.contains(requested) ? requested : PROTOCOL_VERSION;
    }

    /** session revision 에서는 {@code initialize} 이후 모든 요청의 협상 결과, session 없는 revision 에서는 매 요청의 version. */
    public static final String HEADER_PROTOCOL_VERSION = "MCP-Protocol-Version";
    /** session 없는 revision 이 body 의 {@code method}·{@code params.name}(또는 {@code uri}) 을 비춰 싣는 헤더. */
    public static final String HEADER_METHOD = "Mcp-Method";
    public static final String HEADER_NAME = "Mcp-Name";

    /** 부른 agent 가 이 호출을 낸 자기 turn 을 밝히는 헤더 — quring-agent 가 싣는다. */
    public static final String HEADER_CALLING_WORKFLOW = "X-Quring-Workflow-Id";
    private static final Pattern WORKFLOW_ID_SHAPE = Pattern.compile("[A-Za-z0-9._-]{1,64}");

    /**
     * 지금 요청이 밝힌 부른 쪽 turn 의 Workflow id. 밝히지 않았거나 모양이 틀렸으면 null.
     *
     * <p>계약: client 의 말이라 검증하지 않았다 — 사람이 찾아갈 곳을 가리키는 데만 쓰고 권한·신원 판정에 쓰지 않는다.
     */
    static String callingWorkflowId() {
        if (!(RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes)) {
            return null;
        }
        String header = attributes.getRequest().getHeader(HEADER_CALLING_WORKFLOW);
        return header != null && WORKFLOW_ID_SHAPE.matcher(header.trim()).matches() ? header.trim() : null;
    }

    // session 없는 revision 의 _meta 예약 키.
    public static final String META_PROTOCOL_VERSION = "io.modelcontextprotocol/protocolVersion";
    public static final String META_CLIENT_CAPABILITIES = "io.modelcontextprotocol/clientCapabilities";
    public static final String META_SERVER_INFO = "io.modelcontextprotocol/serverInfo";
    public static final String META_CLIENT_INFO = "io.modelcontextprotocol/clientInfo";
    /** 부른 사람이 카드를 볼 화면의 언어 코드 — client 가 tools/call 마다 싣는다. 확인 카드의 말이 이 언어다. */
    public static final String META_UI_LANGUAGE = "com.daquv.quring/ui-language";

    // 표면별 initialize instructions. 무엇을 하는 서버인지와 처음 지킬 순서만 적는다 — 도구별 설명은
    // tools/list 가 싣고, 여기 도구 목록을 옮겨 적으면 catalog 가 바뀔 때 함께 낡는다. operator tools 의 안내(INSTRUCTIONS_BOT)는 연결의
    // instructions 가 아니라 QUVIBOT_SKILL 의 본문 머리다.

    public static final String INSTRUCTIONS_BOT = """
            Operate and tune this server's Semantic Layer as the signed-in operator. Edit the Semantic Layer (Expressions, \
            Joins, the descriptions of its tables and columns, and which columns are exposed) and the context that \
            shapes how agents use it (ListContexts shows what is editable); read logs and workflow traces to find why \
            a question was answered wrongly. How far an edit can be undone \
            depends on the edit. Edits to the Semantic Layer or a Version's values land on your working Branch, never \
            on the deployed main Version — the `branch` prompt shows or switches it — and can be undone until merge. \
            Any other write has no Branch: your call writes nothing and returns what would change, and it takes \
            effect at once only after the person confirms it through your client; once applied it is undone only by \
            writing it back, and some writes not at all. Read before you \
            edit: GetTableSchema before changing an Expression or Join, GetContext before EditContext or DeleteContext. \
            Measure edits with an Eval Run — follow the Eval skill (StartEvalRun, SubmitEvalAnswer, ReadEval).""";

    public static final String INSTRUCTIONS_DATA = """
            Get data this server is connected to, as the signed-in user — the same access rules and masking as the web chat. \
            Write the SQL yourself: ListTables, then GetTableSchema for the tables you need (its Expressions and \
            Joins are the vetted way to compute this organization's measures), RetrieveCodeMapping when the user \
            names a coded value, then ExecuteSql. Tables and columns go by their Semantic Layer names; where the name \
            in the database differs, GetTableSchema shows it as `physical`, and SQL may use either.

            When you tell the user numbers from these results, write that sentence with MakeDataResponse: this server fills \
            each number from all rows of a SELECT, so none is mistyped or miscomputed. Show the \
            `text` it returns as it is and keep your own words to interpretation. Any other number you state comes from \
            the tool results as they are: when a result holds only part of the rows (it has a `notice` or `hasMore`), do \
            not total, average or count the rows you see — get that number from MakeDataResponse; if you still answer \
            from the rows you see, say it is based on the first M of N rows.

            When you draw a chart or a table from these results, take its rows from a Data Endpoint, never from rows \
            you copied out of a result: a chart drawn from a page of rows silently drops the \
            rest. The same goes for current data in a report or app that you build yourself (an artifact, a canvas, a \
            page) — this server does not host or render it. Turn the SELECT into a Data Endpoint once with CreateDataEndpoint, \
            using a SELECT you ran with ExecuteSql. It returns an `endpointId`, \
            the `columns` and a few masked `sampleRows` to code against. Your app then calls ReadDataEndpoint with the \
            `endpointId` whenever it needs the latest rows: the SQL runs again as the user each time, nothing is \
            cached, and a SQL that no longer runs is an error, never an empty result. When the app should change a \
            date, a period or a code from a fixed list on each call, write {{name}} places in your SELECT and declare \
            them in `parameters`; ReadDataEndpoint then takes `params`. UpdateDataEndpoint replaces an endpoint's \
            SQL and parameters under the same `endpointId`, ListDataEndpoints shows the endpoints you created and \
            DeleteDataEndpoint removes one.

            When RegisterVoc is listed: """ + McpVocCatalog.WHEN + ". " + McpVocCatalog.SENT_BY_THE_USER;

    // 문 하나의 instructions 는 데이터 쪽 안내 그대로에 operator tools 로 가는 문장 하나다 — operator tools 의 안내는 그것이 필요한 작업에서만
    // 펼치도록 skill(QUVIBOT_SKILL)로 내렸다. 운영 도구가 없는 사람에게는 그 skill 이 없고, 이 문장도 "있으면" 으로만 말한다.

    /** operator tools 의 안내를 싣는 skill 의 이름 — Agent Skills 의 이름 규칙(영문 소문자·숫자·{@code -})을 따른다. */
    public static final String QUVIBOT_SKILL = "quvibot";

    static final String QUVIBOT_POINTER = "\n\nWhen this connection lists tools that edit the Semantic Layer or "
            + "the context, or that read logs, workflow traces and settings, your account may operate this server as well: "
            + "read the `" + QUVIBOT_SKILL + "` skill before you use them. An edit tool either writes or leaves a "
            + "Suggestion — the server decides by your role and by whether a person is there to confirm — and its "
            + "result says which.";

    public static final String INSTRUCTIONS_ONE = INSTRUCTIONS_DATA + QUVIBOT_POINTER;

    // URL 로 Branch 를 읽는 데이터 연결의 instructions — 그 연결이 내는 도구(McpDataPlaneService#readsTheBranch)만 가리킨다. 어느 Branch
    // 인지는 신원 줄 뒤에 붙는다(McpCustomContext#instructionsOf).
    public static final String INSTRUCTIONS_DATA_ON_A_BRANCH = """
            Get data this server is connected to, as the signed-in user — the same access rules and masking as the web chat. \
            Write the SQL yourself: ListTables, then GetTableSchema for the tables you need (its Expressions and \
            Joins are the vetted way to compute this organization's measures), RetrieveCodeMapping when the user \
            names a coded value, then ExecuteSql. Tables and columns go by their Semantic Layer names; where the name \
            in the database differs, GetTableSchema shows it as `physical`, and SQL may use either.

            When you tell the user numbers from these results, write that sentence with MakeDataResponse: this server fills \
            each number from all rows of a SELECT, so none is mistyped or miscomputed. Show the \
            `text` it returns as it is and keep your own words to interpretation.""";

    /** 연결이 서는 표면의 {@code initialize} instructions. */
    public static String instructionsOf(McpSurface surface) {
        return switch (surface) {
            case DATA -> INSTRUCTIONS_DATA;
            case ONE -> INSTRUCTIONS_ONE;
            case BOT -> throw new IllegalArgumentException("operator tools 의 반쪽은 연결이 서는 표면이 아니다");
        };
    }

    /**
     * 사람이 Branch 를 고르는 슬래시 커맨드 — client 는 prompt 를 {@code /mcp__<서버 이름>__<prompt>} 로 낸다. 서버 이름은 client 설정의
     * 것이라 서버가 알 수 없어, 문 하나의 {@code serverInfo.name} 으로 흔히 붙는 이름을 적는다.
     */
    public static String branchCommand() {
        return "/mcp__quvi-data__branch";
    }

    /** 운영 쪽 안내 — {@link #QUVIBOT_SKILL} 의 본문 머리다. */
    public static String quviBotGuide() {
        return INSTRUCTIONS_BOT;
    }

    /** MCP session 헤더(발급/재사용). */
    public static final String SESSION_HEADER = "Mcp-Session-Id";

    /** 서빙 enablement 프로퍼티(default off, 배포별 env var {@code QUVI_MCP_SERVER_ENABLED}). */
    public static final String PROPERTY_ENABLED = "quvi.mcp-server.enabled";

    /**
     * 수신 스트림(GET SSE) enablement — {@link #PROPERTY_ENABLED} 와 <b>층이 다르다</b>. 서버를 켠
     * 배포에서도 이 채널은 따로 끈다(default off): 지금 여기로 나가는 것은 keepalive 주석뿐이라 꺼도
     * 잃는 기능이 없고, 켜 두면 쓰지 않는 장수 커넥션이 상한·회수·프록시 풀을 끌고 다닌다.
     */
    public static final String PROPERTY_STREAM_ENABLED = "quvi.mcp-server.stream-enabled";

    /**
     * Semantic Layer 구성요소의 주소({@code quvi-data://…})를 {@code resources/*} 로 읽게 하고 {@code ListTables}·{@code GetTableSchema}
     * 의 답에 싣는 설정(default off, 배포별 env var {@code QUVI_MCP_SERVER_COMPONENT_ADDRESSES_ENABLED}). 꺼진 배포의 도구 목록·응답·동작은
     * 이 설정이 없던 때와 같다.
     */
    public static final String PROPERTY_COMPONENT_ADDRESSES = "quvi.mcp-server.component-addresses-enabled";

    /** 데이터 표면의 답이 결과를 {@code largeResult} 로 표시하는 기준 행 수. 0 이면 표시하지 않는다. */
    public static final String PROPERTY_LARGE_RESULT_ROWS = "quvi.mcp-server.large-result-rows";
    public static final String DEFAULT_LARGE_RESULT_ROWS = "250000";

    /** @param threshold 0 이하면 어떤 결과도 크지 않다 */
    public static boolean isLargeResult(long rowCount, long threshold) {
        return threshold > 0 && rowCount >= threshold;
    }

    // ── JSON-RPC 표준 에러 코드 ─────────────────────────────────────────────
    public static final int ERR_PARSE = -32700;
    public static final int ERR_INVALID_REQUEST = -32600;
    public static final int ERR_METHOD_NOT_FOUND = -32601;
    public static final int ERR_INVALID_PARAMS = -32602;
    public static final int ERR_INTERNAL = -32603;
    /** MCP 의 {@code resources/read} 가 모르는 자원 — 남의 것·만료된 것도 같은 답이다. */
    public static final int ERR_RESOURCE_NOT_FOUND = -32002;
    // session 없는 revision 이 정한 코드 — 이 응답을 받은 겸용 client 는 initialize 로 물러나지 않고 고쳐 다시 보낸다.
    public static final int ERR_HEADER_MISMATCH = -32020;
    public static final int ERR_UNSUPPORTED_PROTOCOL_VERSION = -32022;
}
