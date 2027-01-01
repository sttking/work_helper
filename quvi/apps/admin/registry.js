/**
 * 어드민 앱에 화면 묶음이 붙는 한 자리 — 메뉴 줄, 화면, 화면을 여는 역할, 묶음이 부르는 도구. 새 화면 묶음(Eval …)은
 * 여기에 그 줄·화면·역할·도구를 더하고, 화면의 markup 을 index.html 에 더한다. manifest.json 의 `tools`·`needs` 는 서버가 읽는
 * 사본이라 여기서 계산할 수 없다 — 시험(admin-registry)이 둘이 같은지 잰다.
 *
 * 메뉴는 web_quvi global-sidebar.html 의 운영 목록(`gnb-nav--console`) 그대로다: 순서·묶음·문구·아이콘·`data-also-path`·가름선. 옮긴
 * 화면의 줄만 둔다 — 줄을 더할 때는 web_quvi 목록의 같은 자리에 넣는다.
 *
 * 계약: 화면은 이 파일을 읽을 때 실리지 않는다(`load` 가 그 화면이 처음 설 때 부른다) — 그래서 시험이 DOM 없이 이 표를 읽는다.
 */
import { SYSTEM_ADMIN, ACCESS_ADMIN, UNIVERSE_ADMIN, SL_EDITOR, AUDITOR, holdsAny } from './core/roles.js';

/**
 * 화면(과 화면 안의 손잡이)마다 그것을 여는 역할 — web_quvi ConsoleGate 의 줄 가운데 이 앱의 화면 것만, 같은 이름·같은 역할(펴지 않은
 * 쪽, 판정은 사다리를 편 뒤 core/roles.js). 메뉴 줄과 화면이 같은 줄을 읽는다 — 따로 적으면 메뉴는 보이는데 화면이 닫힌다.
 */
export const GATES = {
    // 로그 ring 은 JVM 전체의 줄이라 Universe 로 좁히지 못한다 — System Admin 만 읽는다. Trace 의 탭 줄이 이 줄로 Slow Log 탭을 가린다.
    SLOW_LOG: [SYSTEM_ADMIN],
    TRACE: [SYSTEM_ADMIN, UNIVERSE_ADMIN, SL_EDITOR, AUDITOR],
    // Decision Training·Decoding Rule 판이 이 화면 안에 서므로 그 판을 읽는 Semantic Layer 역할과 Auditor 도 서는 문이다 — 고치는 것은
    // Editor 의 Branch 편집이고 그 판정은 quvi-data 가 다시 한다.
    AGENT: [SYSTEM_ADMIN, UNIVERSE_ADMIN, SL_EDITOR, AUDITOR],
    // 두 판을 그릴지 — web_quvi 의 can.DECODING_RULE·can.DECISION_TRAINING. 주소는 없다(판은 Agent 의 Node 안쪽 탭에 선다).
    DECODING_RULE: [SYSTEM_ADMIN, UNIVERSE_ADMIN, SL_EDITOR, AUDITOR],
    DECISION_TRAINING: [SYSTEM_ADMIN, UNIVERSE_ADMIN, SL_EDITOR, AUDITOR],
    // Trace 의 통계 탭도 이 화면의 읽기를 부른다 — 같은 사람이다.
    ANALYSIS_EVIDENCE: [SYSTEM_ADMIN, UNIVERSE_ADMIN, SL_EDITOR, AUDITOR],
    SEMANTIC_LAYER: [SYSTEM_ADMIN, UNIVERSE_ADMIN, SL_EDITOR, AUDITOR],
    VERSION: [SYSTEM_ADMIN, UNIVERSE_ADMIN, SL_EDITOR, AUDITOR],
    // Eval Case·Eval Run 을 읽는 사람 — 실행·중지·지우기·Eval Profile·전역 설정 쓰기는 채팅에서 agent 가 한다.
    EVAL: [SYSTEM_ADMIN, UNIVERSE_ADMIN, SL_EDITOR, AUDITOR],
    // Suggestion 큐는 Auditor 도 읽는다 — 반영·버림과 Gold SQL 실행 확인은 판정하는 사람(WORK)의 손잡이다.
    SUGGESTIONS: [SYSTEM_ADMIN, UNIVERSE_ADMIN, SL_EDITOR, AUDITOR],
    // 주소가 없는 줄 — 상태를 바꾸는 손잡이(Suggestion 반영·버림 등). Auditor 는 읽고 말만 남긴다.
    WORK: [SYSTEM_ADMIN, UNIVERSE_ADMIN, SL_EDITOR],
    // 주소가 없는 줄 — Prospector 설정을 읽는 사람. Suggestions 의 빈 큐 안내가 그 켜짐을 이 사람에게만 읽어 보인다.
    PROSPECTOR_SUGGESTION: [SYSTEM_ADMIN, UNIVERSE_ADMIN],
    UNIVERSE: [SYSTEM_ADMIN, UNIVERSE_ADMIN],
    // 주소가 없는 줄 — Universes 화면 안의 만들기·해체. quvi-data 가 System Admin 에게만 연다.
    UNIVERSE_LIFECYCLE: [SYSTEM_ADMIN],
    // 등록·수정·비활성화·연결 테스트가 전부 System Admin 의 일이다(quvi-data 의 dbSources 영역도 System Admin 만 읽는다).
    DB_SOURCE: [SYSTEM_ADMIN],
    MCP_SERVER: [SYSTEM_ADMIN, UNIVERSE_ADMIN],
    MCP_GATEWAY: [SYSTEM_ADMIN, UNIVERSE_ADMIN],
    MCP_EVENT: [SYSTEM_ADMIN, UNIVERSE_ADMIN],
    // web_quvi ConsoleGate API_KEY 의 자리 — License 를 바꿔 넣는 것은 System Admin 의 일이다.
    LICENSE: [SYSTEM_ADMIN],
    QUERY_GUARD: [SYSTEM_ADMIN, UNIVERSE_ADMIN],
    // DB Source 에 쓰는 정의라 그것을 고칠 수 있는 사람과 같다 — quvi 가 System Admin 에게만 연다.
    PIPELINE: [SYSTEM_ADMIN],
    // quvi-data 가 Resources Version 을 읽히는 사람과 같다 — Access Admin 은 Assignment Condition·Request Attribute 매핑을 고치는 사람이다.
    RESOURCES_VERSION: [SYSTEM_ADMIN, UNIVERSE_ADMIN, ACCESS_ADMIN, AUDITOR],
    // 주소가 없는 줄 — Resources Version 의 되돌리기. 읽는 Auditor 에게는 quvi-data 가 열지 않는다.
    RESOURCES_VERSION_RESTORE: [SYSTEM_ADMIN, UNIVERSE_ADMIN, ACCESS_ADMIN]
};

var ICON = {
    trace: '<circle cx="12" cy="12" r="10"/><polyline points="12 6 12 12 16 14"/>',
    // 두 단계가 다음 단계로 모이는 모양 = node 를 차례로 지나는 흐름.
    agent: '<circle cx="5" cy="6" r="2.2"/><circle cx="5" cy="18" r="2.2"/><circle cx="19" cy="12" r="2.2"/>'
        + '<path d="M7.2 6.6 16.8 11.4M7.2 17.4 16.8 12.6"/>',
    // 세워 놓은 정육면체 = 조립해 둔 모델.
    context: '<path d="M21 16V8a2 2 0 0 0-1-1.73l-7-4a2 2 0 0 0-2 0l-7 4A2 2 0 0 0 3 8v8a2 2 0 0 0 1 1.73l7 4a2 2 0 0 0 2 0l7-4A2 2 0 0 0 21 16z"/>'
        + '<polyline points="3.27 6.96 12 12.01 20.73 6.96"/><line x1="12" y1="22.08" x2="12" y2="12"/>',
    semanticLayer: '<ellipse cx="12" cy="5" rx="9" ry="3"/><path d="M21 12c0 1.66-4 3-9 3s-9-1.34-9-3"/>'
        + '<path d="M3 5v14c0 1.66 4 3 9 3s9-1.34 9-3V5"/>',
    // 플라스크 = 돌려 보는 실험.
    eval: '<line x1="9" y1="2" x2="15" y2="2"/><path d="M10 2v7L4.5 18a2 2 0 0 0 1.7 3h11.6a2 2 0 0 0 1.7-3L14 9V2"/>',
    version: '<circle cx="18" cy="18" r="3"/><circle cx="6" cy="6" r="3"/><path d="M6 21V9a9 9 0 0 0 9 9"/>',
    // 전구: 고쳐 보자는 제안
    suggestions: '<path d="M9 18h6"/><path d="M10 22h4"/>'
        + '<path d="M12 2a7 7 0 0 0-4 12.7c.6.5 1 1.2 1 2V17h6v-.3c0-.8.4-1.5 1-2A7 7 0 0 0 12 2z"/>',
    // 눈 = 사람 대신 지켜본다.
    quFeed: '<path d="M1 12s4-8 11-8 11 8 11 8-4 8-11 8-11-8-11-8z"/><circle cx="12" cy="12" r="3"/>',
    // 종 = 조건이 맞으면 구독한 쪽이 알림을 받는다.
    mcpEvent: '<path d="M18 8a6 6 0 0 0-12 0c0 7-3 9-3 9h18s-3-2-3-9"/><path d="M13.7 21a2 2 0 0 1-3.4 0"/>',
    // 쌓인 상자 = 붙여 쓰는 자원.
    resources: '<rect x="2" y="3" width="20" height="7" rx="1"/><rect x="2" y="14" width="20" height="7" rx="1"/>'
        + '<line x1="6" y1="6.5" x2="6.01" y2="6.5"/><line x1="6" y1="17.5" x2="6.01" y2="17.5"/>',
    // 구 = 범위, 원통 = 데이터 소스, 시계 = 바꾼 기록.
    universe: '<circle cx="12" cy="12" r="9"/><ellipse cx="12" cy="12" rx="9" ry="4"/><line x1="12" y1="3" x2="12" y2="21"/>',
    dbSource: '<ellipse cx="12" cy="6" rx="8" ry="3"/><path d="M4 6v12c0 1.66 3.58 3 8 3s8-1.34 8-3V6"/>'
        + '<path d="M4 12c0 1.66 3.58 3 8 3s8-1.34 8-3"/>',
    resourcesVersion: '<circle cx="12" cy="12" r="9"/><polyline points="12 7 12 12 15 14"/>',
    mcpServer: '<rect x="3" y="3" width="7" height="7" rx="1"/><rect x="14" y="14" width="7" height="7" rx="1"/>'
        + '<path d="M10 6.5h4a3 3 0 0 1 3 3V14"/>',
    mcpGateway: '<path d="M12 3l8 3v6c0 4.5-3.4 8.3-8 9-4.6-.7-8-4.5-8-9V6z"/><path d="M9 12l2 2 4-4"/>',
    // 열쇠 — web_quvi 의 API Key 줄의 것 그대로(그 자리를 License 가 받는다).
    license: '<path d="M21 2l-2 2m-7.61 7.61a5.5 5.5 0 1 1-7.78 7.78 5.5 5.5 0 0 1 7.78-7.78zm0 0L15.5 7.5m0 0l3 3L22 7l-3-3m-3.5 3.5L19 4"/>',
    queryGuard: '<circle cx="12" cy="3.5" r="1.8"/><circle cx="6" cy="11.5" r="1.8"/><circle cx="18" cy="11.5" r="1.8"/>'
        + '<circle cx="3.5" cy="19.5" r="1.5"/><circle cx="8.5" cy="19.5" r="1.5"/><circle cx="15.5" cy="19.5" r="1.5"/>'
        + '<circle cx="20.5" cy="19.5" r="1.5"/><line x1="11" y1="5" x2="7" y2="10"/><line x1="13" y1="5" x2="17" y2="10"/>'
        + '<line x1="5.3" y1="13" x2="4.1" y2="18"/><line x1="6.7" y1="13" x2="7.9" y2="18"/><line x1="17.3" y1="13" x2="16.1" y2="18"/>'
        + '<line x1="18.7" y1="13" x2="19.9" y2="18"/>',
    pipelines: '<rect x="2" y="4" width="6" height="6" rx="1"/><rect x="16" y="14" width="6" height="6" rx="1"/>'
        + '<path d="M8 7h4a2 2 0 0 1 2 2v6a2 2 0 0 0 2 2"/>'
};

/**
 * 운영 목록 — 위에서부터 그린다. 묶음(`rows` 가 있는 것)은 눌렀을 때 옆으로 펴지는 머리이고 갈 곳이 아니다. 묶음은 안의 줄이
 * 하나라도 설 때만 선다. 줄의 `alsoPath` 는 따로 줄이 없어 이 줄이 같이 켜지는 주소들이고, `badge` 는 아이콘 우상단 신호 점의 id 다
 * (`badgeAlert` 면 급한 신호). 가름선(`divider`)은 그 아래 줄이 하나라도 설 때만 선다. 줄의 `shownIf` 는 역할이 연 뒤 다시 닫는
 * 조건의 이름이다({@link MENU_CONDITIONS}).
 *
 * web_quvi 목록의 Inbox·Code Mapping·Starter Question·Column Label·Inquiry Purpose 줄은 두지 않는다 — 목록을 보고 폼으로 고치는
 * 화면이라, 사람이 대화로 묻고 agent 가 같은 도구로 한다.
 */
export const MENU = [
    // 묶지 않는다: 장애 중에 여는 화면이라 한 겹 아래로 내리면 그만큼이 대기가 된다. Slow Log 는 따로 줄이 없다 — Trace 의 탭이고
    // 주소(`/admin/trace/slow-log`)가 이 줄 아래라 이 줄이 켜진다. 점은 최근 창에 실패가 몰릴 때만 선다(core/trace-badge.js).
    { gate: 'TRACE', path: '/admin/trace', label: 'Trace', icon: ICON.trace, badge: 'traceErrorBadge', badgeAlert: true },
    // agent 가 질문마다 받는 것을 짓고 고치는 일 — 한 Branch 위에서 같이 고치고 같은 Version 으로 merge 한다.
    { group: 'context', label: 'Context', icon: ICON.context, rows: [
        { gate: 'AGENT', path: '/admin/agent', label: 'Agent', icon: ICON.agent },
        // `/semantic-layer`(범위를 좁혀 읽는 화면)와 `/admin/analysis-evidence`(Semantic Table 카드에서 들어가는 분석 근거)는 따로
        // 줄이 없어 이 줄이 같이 켜진다.
        { gate: 'SEMANTIC_LAYER', path: '/admin/semantic-layer', alsoPath: ['/semantic-layer', '/admin/analysis-evidence'],
          label: 'Semantic Layer', icon: ICON.semanticLayer },
        { gate: 'EVAL', path: '/admin/eval', label: 'Eval', icon: ICON.eval },
        { gate: 'VERSION', path: '/admin/versions', label: 'Version', icon: ICON.version },
        { gate: 'SUGGESTIONS', path: '/admin/suggestions', label: 'Suggestions', icon: ICON.suggestions }
    ] },
    // QuFeed — 사람 없이 데이터를 지켜보고 대화를 열거나 밖에 알리는 설정. MCP Event 는 기능을 켠 배포에서만 선다(mcpEventOn).
    { group: 'qufeed', label: 'QuFeed', icon: ICON.quFeed, rows: [
        { gate: 'MCP_EVENT', path: '/admin/mcp-events', label: 'MCP Event', icon: ICON.mcpEvent, shownIf: 'mcpEventOn' }
    ] },
    // 선 위는 agent 가 읽을 수 있는 화면이고 선 아래(Resources·Users·Settings·Audit Log)는 읽을 수 없는 화면이다.
    { divider: true },
    // 무엇에 붙는가 — 자격증명들과 그것들을 모아 범위로 조립하는 자리, 그리고 그 위에 서는 것(DB 에 무거운 SQL 이 닿기 전에 막는
    // Query Guard)과 그 정의들을 바꾼 기록(Resources Version). Query Guard 를 끈 배포에는 줄이 없다(queryGuardOn).
    { group: 'resources', label: 'Resources', icon: ICON.resources, rows: [
        { gate: 'UNIVERSE', path: '/admin/universes', label: 'Universe', icon: ICON.universe },
        { gate: 'DB_SOURCE', path: '/admin/db-sources', label: 'DB Source', icon: ICON.dbSource },
        { gate: 'MCP_SERVER', path: '/admin/mcp-servers', label: 'MCP Server', icon: ICON.mcpServer },
        { gate: 'MCP_GATEWAY', path: '/admin/mcp-gateway', label: 'MCP Gateway', icon: ICON.mcpGateway },
        // web_quvi 의 API Key 줄 자리(MCP Gateway 다음). 그 화면은 옮기지 않는다 — v4.0 에서 계약 기한은 License 가 싣는다. 옛 주소
        // `/admin/api-keys` 도 이 줄을 켜고 이 화면을 연다.
        { gate: 'LICENSE', path: '/admin/license', alsoPath: ['/admin/api-keys'], label: 'License', icon: ICON.license },
        { gate: 'QUERY_GUARD', path: '/admin/query-guard', label: 'Query Guard', icon: ICON.queryGuard, shownIf: 'queryGuardOn' },
        // 원천에서 받아 DB Source 에 싣는 정의 — Query Guard 다음 · Resources Version 앞.
        { gate: 'PIPELINE', path: '/admin/pipelines', label: 'Pipelines', icon: ICON.pipelines },
        { gate: 'RESOURCES_VERSION', path: '/admin/resources-versions', label: 'Resources Version', icon: ICON.resourcesVersion }
    ] }
];

/**
 * 역할이 연 줄을 Universe·배포의 설정이 다시 닫는 조건 — 이름 → 줄을 세울지(boolean)를 resolve 하는 함수. 역할이 그 줄을 열 때만 한 번
 * 부른다(core/admin-menu.js menuOpens). 못 읽으면(reject) 줄을 세운다. 줄만이 아니라 그 주소의 화면까지 닫는 조건은
 * `{ check, closesScreen }` 이고, `closesScreen` 은 그 주소로 온 사람에게 왜 옮겼는지 말하는 문장 key 다.
 */
export const MENU_CONDITIONS = {
    // web_quvi queryGuardEnabled — 끈 배포에는 줄이 없고 그 주소는 꺼져 있다는 화면이다(QueryGuardOffViewController). 꺼진 배포에는
    // ReadResources 의 queryGuard 영역이 없어 읽기가 거절된다 — 그 거절을 꺼진 것으로 읽는다(그 화면의 모든 읽기가 같은 영역이다).
    queryGuardOn: {
        check: function () {
            return import('./core/query-guard-api.js').then(function (m) { return m.queryGuardAvailable(); });
        },
        closesScreen: 'error.featureOff.queryGuard'
    },
    // web_quvi mcpEventEnabled — 끈 배포에는 줄도 라우트도 없다(McpEventViewController). 꺼진 배포의 ReadQuFeed 는 영역 목록에
    // eventConditions 를 싣지 않는다 — 그것을 꺼진 것으로 읽고, 그 주소로 온 사람에게는 꺼져 있다고 말한다.
    mcpEventOn: {
        check: function () {
            return import('./core/mcp-event-api.js').then(function (m) { return m.mcpEventAvailable(); });
        },
        closesScreen: 'error.featureOff.mcpEvent'
    }
};

// 화면 모듈의 손잡이를 한 모양으로 — 처음 설 때 `mount`, 설 때마다 `open`, 같은 화면 안의 뒤로 가기에 `pop`(없으면 다시 연다).
function screen(module) {
    return { mount: module.mount, open: module.open || module.show, pop: module.pop };
}

/**
 * 화면 묶음 — 묶음마다 화면들(`root` 는 index.html 의 화면 뿌리, `match` 는 그 화면의 주소)과 묶음이 부르는 도구(서버 이름 →
 * 도구 이름).
 */
export const BUNDLES = [
    {
        id: 'agent',
        screens: [
            { gate: 'AGENT', root: 'agent-content', match: function (p) { return p === '/admin/agent'; },
              load: function () { return import('./agent/agent.js').then(function (m) { return screen(m.Agent); }); } }
        ],
        // 읽기는 에이전트도 쓰는 일반 도구의 view 다 — Node 배선·본문 목록·Tool Tuning 은 ListContexts(agentNodes·toolTuning 영역), Decision
        // Training 판은 ReadTraining, Decoding Rule 판은 ListDecodingRules. ListContexts 와 본문·배선·태그·Tool Tuning 쓰기(AddContext·
        // EditContext·DeleteContext)는 semantic-layer 묶음이 이미 든다(한 이름은 한 묶음에만 선다).
        tools: {
            'quvi-data': ['ReadTraining', 'ListDecodingRules', 'EditDecodingRules']
        }
    },
    {
        id: 'semantic-layer',
        screens: [
            { gate: 'SEMANTIC_LAYER', root: 'sl-content', match: function (p) { return p === '/admin/semantic-layer'; },
              load: function () { return import('./explorer/sl-screen.js').then(function (m) { return screen(m.SlScreen); }); } },
            { gate: 'ANALYSIS_EVIDENCE', root: 'analysis-evidence-content', match: function (p) { return p === '/admin/analysis-evidence'; },
              load: function () { return import('./operations/analysis-evidence.js').then(function (m) { return screen(m.AnalysisEvidence); }); } },
            { gate: 'VERSION', root: 'versions-content', match: function (p) { return p === '/admin/versions'; },
              load: function () { return import('./version/versions.js').then(function (m) { return screen(m.Versions); }); } }
        ],
        // 읽기는 에이전트도 쓰는 일반 도구의 view 다 — ListTables 의 area semanticLayer(탐색기)·analysisEvidence(Analysis Evidence 화면)와
        // ListContexts 의 area semanticContext.
        tools: {
            'quvi-data': [
                'ListTables', 'ListContexts', 'ReadVersions', 'CreateBranch', 'EditTable',
                'DeleteTable', 'EditColumn', 'SetColumnVisibility', 'DeleteColumn', 'EditColumnLabel', 'AddExpression',
                'EditExpression', 'DeleteExpression', 'AddJoin', 'EditJoin', 'DeleteJoin', 'AddContext', 'EditContext',
                'DeleteContext', 'EditVersions', 'EditIssues', 'ReadUniverses'
            ]
        }
    },
    {
        id: 'trace',
        screens: [
            { gate: 'TRACE', root: 'history-content', match: function (p) { return p === '/admin/trace'; },
              load: function () { return import('./trace/trace-list.js').then(function (m) { return screen(m.TraceList); }); } },
            { gate: 'TRACE', root: 'history-session-content', match: function (p) { return /^\/admin\/trace\/sessions\/[^/]+$/.test(p); },
              load: function () { return import('./trace/trace-session.js').then(function (m) { return screen(m.TraceSession); }); } },
            // Slow Log — Trace 의 넷째 탭. 로그 ring 은 System Admin 만 읽는다(SLOW_LOG).
            { gate: 'SLOW_LOG', root: 'slow-log-content', match: function (p) { return p === '/admin/trace/slow-log'; },
              load: function () { return import('./observability/slow-log.js').then(function (m) { return screen(m.SlowLog); }); } },
            // 발화 상세 — 목록·Session 상세·Analysis Evidence·Eval 의 Trace 링크가 여기로 온다.
            { gate: 'TRACE', root: 'history-workflow-content', match: function (p) { return /^\/admin\/trace\/workflows\/[^/]+$/.test(p); },
              load: function () { return import('./trace/trace-detail.js').then(function (m) { return screen(m.TraceDetail); }); } }
        ],
        tools: {
            // 읽기는 에이전트도 쓰는 일반 도구의 view 다 — ListWorkflows 는 Workflow 목록·Session 목록과 상세·대화 기록·건수와 레일의 점
            // (errorSpike 보기)·Statistics 탭(statistics 보기), GetWorkflowTrace 는 발화 상세(timeline·result·state·record·llmCall·vocs),
            // GetLog 는 Slow Log(slowEvents 보기, System Admin 만 부른다).
            'quvi-data': ['ListWorkflows', 'GetWorkflowTrace', 'GetLog']
        }
    },
    {
        id: 'eval',
        screens: [
            // 메뉴 줄의 주소(`/admin/eval`)는 web_quvi 처럼 집인 Eval Runs 가 받는다 — 옛 한 장 화면의 주소(거르기·고른 run)는
            // Eval Runs 가 web_quvi evalHome 의 규칙대로 그 화면으로 옮긴다(eval-address.js legacyEvalAddress).
            { gate: 'EVAL', root: 'evalRuns-content',
              match: function (p) { return p === '/admin/eval' || p === '/admin/eval/runs'; },
              load: function () { return import('./eval/eval-runs.js').then(function (m) { return screen(m.EvalRuns); }); } },
            { gate: 'EVAL', root: 'evalRun-content', match: function (p) { return /^\/admin\/eval\/runs\/\d+$/.test(p); },
              load: function () { return import('./eval/eval-run-page.js').then(function (m) { return screen(m.EvalRun); }); } },
            // 목록과 연 Eval Case 는 한 화면이다(탐색기) — web_quvi 의 casesPage 가 두 주소를 받는다. web_quvi 의 편집·새 Eval Case·
            // 업로드 화면 주소도 이 화면이 받아 그 Eval Case·목록으로 옮긴다 — 그 화면들은 앱에 없다(eval-address.js
            // legacyCaseWriteAddress).
            { gate: 'EVAL', root: 'eval-content',
              match: function (p) { return /^\/admin\/eval\/cases(\/\d+|\/\d+\/edit|\/new|\/upload)?$/.test(p); },
              load: function () { return import('./eval/eval-cases.js').then(function (m) { return screen(m.EvalCases); }); } }
        ],
        tools: {
            'quvi-data': ['ReadEval']
        }
    },
    {
        id: 'suggestions',
        screens: [
            { gate: 'SUGGESTIONS', root: 'suggestions-content', match: function (p) { return p === '/admin/suggestions'; },
              load: function () { return import('./operations/suggestions.js').then(function (m) { return screen(m.Suggestions); }); } }
        ],
        // 큐·Batch·수·한 건은 ListSuggestions 의 view, 카드 내용·Gold SQL 실행 확인은 ReviewSuggestion 의 preview, 판정은 같은 도구의 카드
        // (사람에게 묻는다), 빈 큐 안내의 Prospector 켜짐은 ReadProspector 의 prospector 영역이다.
        tools: {
            'quvi-data': ['ListSuggestions', 'ReviewSuggestion', 'ReadProspector']
        }
    },
    {
        id: 'mcp-event',
        screens: [
            { gate: 'MCP_EVENT', root: 'mcp-events-content', match: function (p) { return p === '/admin/mcp-events'; },
              load: function () { return import('./operations/mcp-events.js').then(function (m) { return screen(m.McpEvents); }); } }
        ],
        // 저장된 SQL 의 본문은 채팅 화면의 ListSavedSql 이 준다. 사람 이름(ReadResources users)은 resources 묶음의 선언을 쓴다.
        tools: { 'quvi-data': ['ListSavedSql', 'ReadQuFeed', 'EditQuFeed'] }
    },
    {
        id: 'license',
        screens: [
            { gate: 'LICENSE', root: 'license-content', match: function (p) { return p === '/admin/license' || p === '/admin/api-keys'; },
              load: function () { return import('./operations/license.js').then(function (m) { return screen(m.License); }); } }
        ],
        // 읽기 ReadResources(area license)는 inquiry-purpose 묶음이 이미 든다(한 이름은 한 묶음에만 선다).
        tools: {}
    },
    {
        id: 'query-guard',
        screens: [
            { gate: 'QUERY_GUARD', root: 'query-guard-pool-content', match: function (p) { return p === '/admin/query-guard'; },
              load: function () { return import('./query-guard/query-guard.js').then(function (m) { return screen(m.QueryGuard); }); } }
        ],
        // 읽기 ReadResources(area queryGuard)는 resources 묶음이 이미 든다(한 이름은 한 묶음에만 선다).
        tools: { 'quvi-data': ['EditResources'] }
    },
    {
        id: 'resources',
        screens: [
            { gate: 'UNIVERSE', root: 'universes-content', match: function (p) { return p === '/admin/universes'; },
              load: function () { return import('./operations/universes.js').then(function (m) { return screen(m.Universes); }); } },
            { gate: 'DB_SOURCE', root: 'db-sources-content', match: function (p) { return p === '/admin/db-sources'; },
              load: function () { return import('./operations/db-sources.js').then(function (m) { return screen(m.DbSources); }); } },
            { gate: 'RESOURCES_VERSION', root: 'resources-versions-content', match: function (p) { return p === '/admin/resources-versions'; },
              load: function () { return import('./operations/checkpoint-versions.js').then(function (m) { return screen(m.ResourcesVersions); }); } }
        ],
        // 읽기 ReadUniverses 는 semantic-layer 묶음이, 쓰기 EditResources 는 query-guard 묶음이 이미 든다(한 이름은 한 묶음에만 선다).
        // ReadResources 는 이 화면들과 Query Guard·MCP Event(사람 이름)·MCP Server·MCP Gateway·Pipelines 가 함께 읽는다. Resources Version 의
        // 기록과 그 시점의 모습도 ReadResources(area resourcesVersions)다.
        tools: { 'quvi-data': ['ReadResources', 'EditUniverses'] }
    },
    {
        id: 'mcp-servers',
        screens: [
            // 서버 하나는 `#서버 id` 로 가리킨다. 옛 `/admin/mcp-servers/{id}` 는 web_quvi 처럼 그 hash 로 넘어온다.
            { gate: 'MCP_SERVER', root: 'mcp-servers-content', match: function (p) { return /^\/admin\/mcp-servers(\/[^/]+)?$/.test(p); },
              load: function () { return import('./operations/mcp-servers.js').then(function (m) { return screen(m.McpServers); }); } }
        ],
        // 목록·이력·시험·저장은 ReadResources·EditResources(area mcpServers, 폴더 포함)다 — 그 둘은 resources·query-guard 묶음이 든다.
        tools: { 'quvi-data': [] }
    },
    {
        id: 'mcp-gateway',
        screens: [
            { gate: 'MCP_GATEWAY', root: 'mcp-gateway-content', match: function (p) { return p === '/admin/mcp-gateway'; },
              load: function () { return import('./operations/mcp-gateway.js').then(function (m) { return screen(m.McpGateway); }); } }
        ],
        // 도구 정책·Guardrail·신원 연결은 ReadResources·EditResources(area mcpGatewayToolPolicies·mcpGuardrail·mcpServers …)이고 그 둘은 다른 묶음이
        // 든다. 호출 기록은 Audit Log 를 `tool.` 로 거른 ReadAuditLog 다.
        tools: { 'quvi-data': ['ReadAuditLog'] }
    },
    {
        id: 'pipelines',
        screens: [
            { gate: 'PIPELINE', root: 'pipelines-content', match: function (p) { return p === '/admin/pipelines'; },
              load: function () { return import('./operations/pipelines.js').then(function (m) { return screen(m.Pipelines); }); } }
        ],
        tools: { 'quvi-data': ['ReadPipelines', 'EditPipelines', 'PreviewPipeline'] }
    }
];

/**
 * 그 주소의 화면이 앱에 있고 그 사람에게 열리는가 — web_quvi 의 `can.<줄 이름>`. 다른 화면으로 가는 링크를 그릴지 글로 둘지를 이것으로
 * 가른다(앱에 아직 없는 화면도 거짓이다). query·hash 는 보지 않는다.
 */
export function opensAt(href) {
    const path = String(href).split(/[?#]/)[0];
    return BUNDLES.some(b => b.screens.some(s => s.match(path) && !!GATES[s.gate] && holdsAny(GATES[s.gate])));
}
