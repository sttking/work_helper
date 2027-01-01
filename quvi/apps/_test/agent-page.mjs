// The Agent screen for tests — the globals web_quvi's agent tests set, the screen's markup taken from the app's index.html, the fake
// host connected and the frame's address set. Messages come back as their key and arguments joined by `|` (web_quvi's agent tests'
// `I18n.t`). The screen reads through general tools' views — ListContexts area agentNodes, ReadTraining and ListDecodingRules — whose
// body is the screen's REST `data`. A test says what each read answers on `host.reads`, under the read's name (`ListAgentNodes`,
// `GetDecisionTrainingSummary` …, see READS) and with the screen's argument names, in the shape the screen request gave (a list wrapped
// under one field); `serveAgent` puts the tools up that route each view to its read. A read may answer `host.toolError(…)` or
// `host.pending()`.
// 파일 이름이 `*.test.mjs` 가 아니라 `node --test` 가 직접 돌리지 않는다.
import { MiniDocument } from './mini-dom.mjs';
import { host } from './fake-host.mjs';
import { screenMarkup, serveVersion, settle } from './eval-page.mjs';

export { host, settle, serveVersion };

export const ROOT = 'agent-content';

// tool → view → [read 이름, 목록을 싼 칸, 인자를 화면의 이름으로]
const same = a => a;
const READS = {
    ListContexts: {
        nodes: ['ListAgentNodes', 'groups', same],
        node: ['GetAgentNode', null, same],
        nodeContext: ['GetAgentNodeContext', null, same],
        prompts: ['ListAgentPrompts', 'prompts', same],
        tools: ['ListAgentTools', 'tools', same],
        responseFormats: ['ListAgentResponseFormats', 'formats', same],
        universeSetting: ['GetAgentUniverseSetting', null, same]
    },
    ReadTraining: {
        nodes: ['ListDecisionTrainingNodes', 'nodes', same],
        summary: ['GetDecisionTrainingSummary', null, a => ({ nodeType: a.node })],
        trainingSet: ['ListDecisionTrainingExamples', null, ({ node, ...rest }) => ({ nodeType: node, ...rest })],
        example: ['GetDecisionTrainingExample', null, same],
        runList: ['ListDecisionTrainingRuns', 'runs', a => ({ nodeType: a.node })],
        runResult: ['GetDecisionTrainingRun', null, a => ({ id: a.runId })],
        headList: ['ListDecisionTrainingHeads', 'heads', a => ({ nodeType: a.node })]
    },
    ListDecodingRules: {
        ruleRows: ['ListDecodingRuleRows', 'rules', same],
        summary: ['GetDecodingRuleSummary', null, same],
        candidateColumns: ['ListDecodingRuleCandidateColumns', 'columns', same],
        profiles: ['ListColumnProfiles', 'profiles', same],
        profileValuePage: ['ListColumnProfileValues', null, ({ limit, ...rest }) => (limit == null ? rest : { ...rest, size: limit })],
        draftProfile: ['GetDraftColumnProfile', null, ({ target, ...rest }) => ({ ...rest, ...(target || {}) })]
    }
};

async function viewAnswer(tool, view, args) {
    const spec = READS[tool] && READS[tool][view];
    if (!spec) return host.toolError(tool + ' has no view ' + view);
    const [name, field, translate] = spec;
    const handler = host.reads[name];
    if (!handler) return host.toolError('no read ' + name);
    const value = await handler(translate(args || {}));
    if (value === host.pending() || (value && value.raw)) return value;
    return { success: true, data: { view, body: field ? (value ? value[field] : value) : value } };
}

/** ListContexts area agentNodes·ReadTraining·ListDecodingRules 를 view 마다 `host.reads` 로 보낸다. `toolTuning` 은 ListContexts area toolTuning. */
export function routeViews(toolTuning = { descriptions: {}, responses: [] }) {
    host.tools.ListContexts = (a) => (a.area === 'agentNodes' && a.view
        ? viewAnswer('ListContexts', a.view, a.filters)
        : { success: true, data: { body: { value: a.area === 'toolTuning' ? toolTuning : {} } } });
    host.tools.ReadTraining = ({ view, ...rest }) => viewAnswer('ReadTraining', view, rest);
    host.tools.ListDecodingRules = ({ view, ...rest }) => viewAnswer('ListDecodingRules', view, rest);
}
export const key = (k, ...args) => [k, ...args].join('|');

/** NodeEditorView 의 빈 꼴 — 칸이 없는 node. 시험이 필요한 칸만 덮는다. */
export function editorView(nodeType, over = {}) {
    return Object.assign({ nodeType, toolCalling: false, userPromptSlot: false, systemPromptDescription: 'sys',
        promptChoices: [{ description: 'sys' }], tools: [], override: {}, defaultMaxIterations: 10,
        switchDefaults: {}, numberDefaults: {}, modelTypeChoices: [], verbosityChoices: [], effortChoices: [] }, over);
}

/** NodeContextView 의 빈 꼴. */
export function contextView(nodeType, over = {}) {
    return Object.assign({ nodeType, contextName: String(nodeType).toLowerCase(), toolCalling: false,
        systemPrompt: { description: 'sys', content: 'body' } }, over);
}

/**
 * 읽기를 web_quvi REST 의 data 로 답한다(`host.reads`) — `groups` 는 ListAgentNodes, `editor(nodeType)`·`context(nodeType, args)` 는 node 하나,
 * 나머지는 목록이다. Version 은 main(100) 하나다 — `branch`({ versionId, branchName })를 주면 연결이 그 Branch 위에 선다(main 위의
 * 쓰기는 보내기 전에 Branch 를 묻는다).
 */
export function serveAgent({ groups = [], editor = editorView, context = contextView, prompts = [], tools = [], formats = [],
    toolTuning = { descriptions: {}, responses: [] }, universeSetting = { llmParallelToolCalls: null }, semantic = [], branch } = {}) {
    host.reads = {};
    if (branch) {
        serveVersion({ pinned: branch.versionId,
            branches: [{ versionId: branch.versionId, branchName: branch.branchName, status: 'ACTIVE', baseVersionId: 100 }] });
    } else {
        serveVersion();
    }
    host.reads.ListAgentNodes = () => ({ groups });
    host.reads.GetAgentNode = (a) => editor(a.nodeType);
    host.reads.GetAgentNodeContext = (a) => context(a.nodeType, a);
    host.reads.ListAgentPrompts = () => ({ prompts });
    host.reads.ListAgentTools = () => ({ tools });
    host.reads.ListAgentResponseFormats = () => ({ formats });
    host.reads.GetAgentUniverseSetting = () => universeSetting;
    host.reads.ListDecisionTrainingNodes = () => ({ nodes: [] });
    host.reads.GetDecisionTrainingSummary = () => null;
    host.reads.ListDecisionTrainingHeads = () => ({ heads: [] });
    host.reads.ListDecisionTrainingRuns = () => ({ runs: [] });
    host.reads.ListDecisionTrainingExamples = () => ({ items: [], total: 0 });
    host.reads.ListDecodingRuleRows = () => ({ rules: [] });
    host.reads.GetDecodingRuleSummary = () => null;
    host.reads.GetAnswerTextRuleSummary = () => ({ eligible: false });
    host.reads.ListDecodingRuleCandidateColumns = () => ({ columns: [] });
    host.reads.ListColumnProfiles = () => ({ profiles: [] });
    routeViews(toolTuning);
    host.reads.ListSemanticContext = () => ({ items: semantic });
    return host;
}

/**
 * 화면을 `address` 에 세운다 — 전역·markup·fake host·주소. 화면 모듈(agent/agent.js)은 부른 쪽이 import 해 mount·open 한다(모듈은 한
 * 번만 실린다 — 한 시험 파일에 화면 하나). `roles` 를 주면 host context 의 역할로 쓴다. → { doc, alerts, confirms }
 */
export async function agentPage({ address = '/admin/agent', roles, t = key, confirm = true, markup } = {}) {
    const doc = new MiniDocument();
    doc.readyState = 'complete';
    globalThis.document = doc;
    globalThis.window = globalThis;
    window.addEventListener = () => {};
    globalThis.I18n = { t, has: () => false, lang: 'en' };
    globalThis.ICONS = new Proxy({}, { get: () => '' });
    globalThis.InfoTip = { html: (text) => '<span class="info-tip">' + text + '</span>', htmlRaw: (text) => '<span class="info-tip">' + text + '</span>' };
    globalThis.CSS = { escape: s => String(s) };
    globalThis.Loading = { html: () => '<span class="loading"></span>', into() {}, failHtml: () => '<span class="load-failed"></span>', button() {} };
    globalThis.localStorage = { getItem: () => null, setItem() {} };
    globalThis.UnsavedGuard = { register() {}, confirmLeave: async () => true };
    const alerts = [];
    globalThis.SemanticUtils = { showAlert: (message, type) => alerts.push([message, type]) };
    const confirms = [];
    globalThis.ConfirmDialog = { show: async (message, opts) => { confirms.push([message, opts]); return confirm; }, discard: async () => true };
    Object.defineProperty(Object.getPrototypeOf(doc.createElement('div')), 'style', {
        get() { return (this._style ||= {}); },
        configurable: true
    });
    doc.head = doc.head || doc.createElement('head');
    await import('../admin/shared/escape.js');
    await import('../admin/shared/dom-utils.js');
    await import('../admin/shared/server-time.js');
    await import('../admin/shared/time-text.js');
    doc.body.innerHTML = markup || screenMarkup(ROOT);
    doc.querySelectorAll('select').forEach(s => { s.options = s.querySelectorAll('option'); });
    const { useRoles } = await import('../admin/core/roles.js');
    useRoles(roles);
    const { frameHistory } = await import('../admin/core/frame-history.js');
    frameHistory.replaceState(null, '', address);
    await host.connect();
    return { doc, alerts, confirms };
}

/** 화면 모듈을 싣고 세운다 — Screens 가 처음 설 때 하는 mount·open. → 화면 손잡이(Agent) */
export async function openAgent() {
    const { Agent } = await import('../admin/agent/agent.js');
    Agent.mount();
    await Agent.open();
    await settle();
    return Agent;
}
