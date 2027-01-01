/**
 * node 배선 — 어느 node 에 어느 prompt·tool 을 걸고, 그 node 의 LLM override 를 어떻게 둘지. 칸의 정의·값·patch 만 여기 있고,
 * 그리는 것은 Agent 화면의 카드다(카드마다 Apply).
 *
 * 배선은 version 의 값이다 — version 줄이 가리키는 branch 에 저장하고 PR 로 main 에 오른다. 고를 수 있는 prompt 도 그
 * version 의 카탈로그다.
 */
import { guard, notify } from '../shared/ops-common.js';
import { apiPost } from '../core/agent-api.js';
import { DECISION_NODES, LINKING_NODES, withoutHeadLabel, methodHint } from './agent-decision.js';

/**
 * 묶음 머리의 순서. 이름은 quvi-data 가 정하고(seed 의 category) 여기는 놓는 자리만 정한다 — 모르는 이름은
 * 뒤로 가나다순으로 선다.
 */
const TOOL_CATEGORY_ORDER = ['Query', 'Orchestrator', 'Semantic Layer', 'Column Label', 'Document', 'Context',
    'Eval', 'Files', 'Diagnostics', 'Report files', 'MCP', 'Other'];

export function sortCategories(categories) {
    const rank = c => {
        const i = TOOL_CATEGORY_ORDER.indexOf(c);
        return i < 0 ? TOOL_CATEGORY_ORDER.length : i;
    };
    return categories.slice().sort((a, b) => rank(a) - rank(b) || a.localeCompare(b));
}

/**
 * 묶음 머리로 보일 문장. seed 의 category 는 key 로만 쓰고 화면에는 고른 언어의 문장을 보인다 — 문장이 없는
 * 이름은 받은 그대로 선다.
 */
export function categoryLabel(category) {
    const key = 'agent.toolCategory.' + String(category).replace(/\s+/g, '');
    return I18n.has(key) ? I18n.t(key) : category;
}

/** @param qs version 줄의 query (예: {@code ?versionId=12}) — 배선은 그 branch 에 쓴다 */
export function enableNode(nodeType, qs, onDone) {
    return setNodeEnabled(nodeType, true, qs, onDone);
}

/**
 * 끄기 확인은 묻지 않는다 — 부른 쪽이 쓰기(branch 를 팔 수 있다)보다 먼저 받는다.
 * @param qs version 줄의 query (예: {@code ?versionId=12}) — 배선은 그 branch 에 쓴다
 */
export function disableNode(nodeType, qs, onDone) {
    return setNodeEnabled(nodeType, false, qs, onDone);
}

async function setNodeEnabled(nodeType, on, qs, onDone) {
    const path = '/agent/nodes/' + encodeURIComponent(nodeType) + (on ? '' : '/delete') + (qs || '');
    const done = await guard(() => apiPost(path, on ? {} : undefined),
        on ? I18n.t('agent.node.on.failed') : I18n.t('agent.node.off.failed'));
    if (done === undefined) return;
    notify(I18n.t(on ? 'agent.node.on.done' : 'agent.node.off.done', nodeType), 'success');
    if (onDone) await onDone();
}

/** 빈 값은 "전역 설정을 쓴다" 다 — 지운 것과 안 정한 것을 가르지 않는다(둘 다 아래 층 값). */
const CLEARED = { value: '', label: I18n.t('agent.ov.universeSetting') };

export function choiceOptions(list, emptyLabel) {
    return [{ value: '', label: emptyLabel }].concat((list || []).map(v => ({ value: v, label: v })));
}

/** prompt 선택지. 꼬리표는 quvi-data 가 붙인다 — 저장돼 있지만 이 version 에 없는 description 이 그 꼬리표를 달고 선다. */
export function promptOptions(choices) {
    return [{ value: '', label: I18n.t('agent.ctx.noneParen') }].concat((choices || []).map(c => ({
        value: c.description, label: c.tag ? c.description + '  ' + c.tag : c.description
    })));
}

/**
 * tool 선택지 — 묶음 순서로 정렬하고 묶음 머리·꼬리표·설명을 싣는다. `exclude` 에 든 이름은 뺀다.
 * `sameState` 면 모든 줄이 같은 상태(꺼진 제품 기본 tool)인 창이라 상태 꼬리표를 걷는다 — 창 제목이 한 번 말한다.
 */
export function toolChoiceOptions(tools, { exclude, sameState } = {}) {
    const list = (tools || []).filter(t => !exclude || !exclude.has(t.name));
    const order = sortCategories(Array.from(new Set((tools || []).map(t => t.category))));
    return list.slice().sort((a, b) => order.indexOf(a.category) - order.indexOf(b.category))
        .map(t => ({
            value: t.name,
            label: t.name,
            group: categoryLabel(t.category),
            // 상태 꼬리표는 quvi-data 의 문자열 대신 화면 언어로 단다 — quvi-data 가 `stateTag` 를 다는 꼬리표는 받지 못한 제품 기본 tool 하나뿐이다.
            note: t.stateTag ? (sameState ? '' : I18n.t('agent.tools.offDefault'))
                : (t.tag || (t.required ? I18n.t('agent.tools.required') : '')),
            // 상태를 말하는 꼬리표(받지 못한 제품 기본 도구, 필수)는 경고색으로 그리지 않는다.
            ...(t.stateTag || t.required ? { noteTone: 'neutral' } : {}),
            // 고장 꼬리표가 붙은 이름은 설명 대신 할 일을 싣는다. 상태 꼬리표는 설명을 가리지 않는다 — 켤지 고르려면 무엇을 하는
            // tool 인지 보여야 하고, 줄마다 같은 안내는 칩의 툴팁에 둔다(띠의 i 가 한 번 말한다).
            description: t.stateTag ? (t.description || t.hint) : (t.hint || t.description),
            ...(t.stateTag && t.hint && !sameState ? { noteTitle: t.hint } : {})
        }));
}

/**
 * 제품이 이 node 에 기본으로 붙이는데 고르는 중인 배선에 없는 tool 을 묶음 순서로 — 방금 더한 것은 빠진다.
 * quvi-data 가 `stateTag` 를 다는 꼬리표가 지금은 이것 하나뿐이라 그것으로 가른다. 상태 꼬리표가 늘면 이 거르기도 갈라야 한다.
 */
export function offDefaults(tools, wiredNames) {
    const wired = new Set(wiredNames || []);
    const off = (tools || []).filter(t => t.stateTag && !wired.has(t.name));
    return sortCategories(Array.from(new Set(off.map(t => t.category))))
        .map(category => ({ category, names: off.filter(t => t.category === category).map(t => t.name) }));
}

/**
 * 한 node 의 칸 목록 — Agent 화면의 카드와 Trigger 의 노드 설정이 같은 목록을 쓴다. 어느 node 가 어느 칸을 읽는지는 quvi-data 가 준
 * `view` 가 정하므로 Agent 에 항목이 늘면 두 화면이 함께 는다.
 *
 * `scope: 'trigger'` 는 Trigger 가 자기 turn 에 얹는 몫이다: prompt·tool 은 Agent 의 배선이라 그리지 않고, 비운 칸은 "(Universe 설정)"
 * 이 아니라 "(Agent 설정)" 을 따른다. 모델은 자유 입력이 아니라 운영자가 연 목록에서 고르므로 `modelField` 한 칸이 공급자·모델명·주소
 * 세 칸을 대신한다.
 */
export function nodeFields(view, { scope, modelField } = {}) {
    const trigger = scope === 'trigger';
    const cleared = trigger ? { value: '', label: I18n.t('trigger.node.follow') } : CLEARED;
    const fields = [];
    const prompts = promptOptions(view.promptChoices);
    const noPrompt = !(view.promptChoices || []).some(c => !c.tag);
    if (!trigger && view.userPromptSlot) {
        fields.push({
            key: 'userPromptDescription', label: I18n.t('agent.ctx.userPrompt'), type: 'select', options: prompts,
            hint: noPrompt ? I18n.t('agent.prompt.noneInUniverse', view.contextName) : '', hintShown: true
        });
    }
    if (!trigger) fields.push({
        key: 'systemPromptDescription', label: I18n.t('agent.ctx.systemPrompt'), type: 'select', options: prompts,
        hint: I18n.t('agent.prompt.system.hint')
    });
    if (!trigger && view.toolCalling) {
        fields.push({
            key: 'toolNames', label: I18n.t('agent.ctx.tools'), type: 'multiselect',
            options: toolChoiceOptions(view.tools),
            hint: I18n.t('agent.tools.flagged.hint'), hintShown: true
        });
    }
    if (trigger) {
        if (modelField) fields.push(modelField);
    } else {
        fields.push(
            { key: 'ov_modelType', label: I18n.t('settings.llm.modelType'), type: 'select',
              options: choiceOptions(view.modelTypeChoices, CLEARED.label) },
            { key: 'ov_modelName', label: I18n.t('settings.llm.modelName'), type: 'text' },
            { key: 'ov_url', label: I18n.t('agent.ov.url'), type: 'text' });
    }
    fields.push(
        { key: 'ov_temperature', label: I18n.t('settings.llm.temperature'), type: 'number' },
        { key: 'ov_maxTokens', label: I18n.t('settings.llm.maxTokens'), type: 'number' },
        { key: 'ov_topP', label: I18n.t('settings.llm.topP'), type: 'number', hint: I18n.t('settings.llm.topP.hint') },
        { key: 'ov_topK', label: I18n.t('settings.llm.topK'), type: 'number', hint: I18n.t('settings.llm.topK.hint') },
        { key: 'ov_thinkingBudget', label: I18n.t('settings.llm.thinkingBudget'), type: 'number' },
        { key: 'ov_verbosity', label: I18n.t('settings.llm.verbosity'), type: 'select',
          options: choiceOptions(view.verbosityChoices, cleared.label) },
        { key: 'ov_effort', label: I18n.t('settings.llm.effort'), type: 'select',
          options: choiceOptions(view.effortChoices, cleared.label) });
    // Effort Preset 마다의 생각 수준 — Effort 바로 아래에 얹혀 선다. 비운 칸은 이 node 의 Effort 를 따른다. Trigger 의 turn 은 칩으로
    // 고르는 질문이 아니라 그 몫이 없다.
    if (!trigger) {
        EFFORT_PRESETS.forEach(preset => fields.push({
            key: PRESET_EFFORT_KEY + preset, child: true, type: 'select',
            label: I18n.t('agent.ov.presetEffort', I18n.t('agent.ov.preset.' + preset)),
            hint: preset === EFFORT_PRESETS[0] ? I18n.t('agent.ov.presetEffort.hint') : '',
            options: choiceOptions(view.effortChoices, I18n.t('agent.ov.presetEffort.follow'))
        }));
    }
    fields.push(
        { key: 'ov_parallelToolCalls', label: I18n.t('settings.llm.parallelToolCalls'), type: 'select',
          options: [cleared, { value: 'true', label: I18n.t('agent.ov.on') }, { value: 'false', label: I18n.t('agent.ov.off') }] });
    // 어느 node 가 어느 on/off 를 읽는지와 빈 칸이 무엇으로 서는지는 quvi-data 가 준다. 빈 칸을
    // CLEARED('(universe setting)')로 그리면 따를 범위 설정이 없는데 있다고 말하게 된다.
    const switchDefaults = view.switchDefaults || {};
    // 모델이 한 응답에 여러 tool 을 부르는가 바로 아래에 — 그것이 꺼져 있으면 함께 실행할 호출이 없다.
    if ('concurrentToolExecution' in switchDefaults) {
        fields.push(Object.assign(switchField('concurrentToolExecution', switchDefaults.concurrentToolExecution),
            { requires: 'ov_parallelToolCalls' }));
    }
    fields.push(
        { key: 'ov_maxIterations', label: I18n.t('agent.ov.maxIterations'), type: 'number',
          placeholder: view.defaultMaxIterations > 0 ? String(view.defaultMaxIterations) : '' });
    // 어느 node 가 어느 숫자 칸을 읽는지와 빈 칸이 무엇으로 서는지는 quvi-data 가 준다 — 읽지 않는 node 에 내보이면
    // 넣어 둔 값이 아무 일도 하지 않는데 화면은 걸려 있다고 말한다.
    const numberDefaults = view.numberDefaults || {};
    if ('maxRepeatedFailures' in numberDefaults) {
        fields.push({ key: 'ov_maxRepeatedFailures', label: I18n.t('agent.ov.maxRepeatedFailures'), type: 'number',
          placeholder: String(numberDefaults.maxRepeatedFailures), hint: I18n.t('agent.ov.maxRepeatedFailures.hint') });
    }
    if ('noProgressWarnAfter' in numberDefaults) {
        fields.push({ key: 'ov_noProgressWarnAfter', label: I18n.t('agent.ov.noProgressWarnAfter'), type: 'number',
          placeholder: numberDefaults.noProgressWarnAfter > 0 ? String(numberDefaults.noProgressWarnAfter) : I18n.t('agent.ov.off'),
          hint: I18n.t('agent.ov.noProgressWarnAfter.hint') });
    }
    if ('sameToolWarnAfter' in numberDefaults) {
        fields.push({ key: 'ov_sameToolWarnAfter', label: I18n.t('agent.ov.sameToolWarnAfter'), type: 'number',
          placeholder: numberDefaults.sameToolWarnAfter > 0 ? String(numberDefaults.sameToolWarnAfter) : I18n.t('agent.ov.off'),
          hint: I18n.t('agent.ov.sameToolWarnAfter.hint') });
    }
    if ('maxLoopSeconds' in numberDefaults) {
        fields.push({ key: 'ov_maxLoopSeconds', label: I18n.t('agent.ov.maxLoopSeconds'), type: 'number',
          placeholder: String(numberDefaults.maxLoopSeconds), hint: I18n.t('agent.ov.maxLoopSeconds.hint') });
    }
    fields.push({ key: 'ov_retryCount', label: I18n.t('agent.ov.retryCount'), type: 'number',
      hint: I18n.t('agent.ov.retryCount.hint') });
    if ('resultViewMaxChars' in numberDefaults) {
        fields.push({ key: 'ov_resultViewMaxChars', label: I18n.t('agent.ov.resultViewMaxChars'), type: 'number',
          placeholder: String(numberDefaults.resultViewMaxChars), hint: I18n.t('agent.ov.resultViewMaxChars.hint') });
    }
    Object.entries(switchDefaults).forEach(([key, def]) => {
        if (key === 'concurrentToolExecution') return;
        fields.push(switchField(key, def));
    });
    // 판정 방식은 Decision Node 의 Version 값이다 — Node 설정 카드가 아니라 Decision Head 카드가 그린다(DECISION_KEYS)
    if (!trigger && DECISION_NODES.includes(view.nodeType)) {
        fields.push(
            { key: DECISION_MODE_KEY, label: I18n.t('agent.dm.method'), type: 'select', hint: methodHint(view.nodeType),
              options: [{ value: 'GENERATION', label: withoutHeadLabel(view.nodeType) },
                  { value: 'HEAD', label: I18n.t('agent.dm.method.HEAD') },
                  { value: 'PROVIDER', label: I18n.t('agent.dm.method.PROVIDER') }] },
            { key: DECISION_HEAD_KEY, label: I18n.t('agent.dm.head'), type: 'select', options: [] });
        if (LINKING_NODES.includes(view.nodeType)) {
            fields.push({ key: DECISION_THRESHOLD_KEY, label: 'Threshold', type: 'number' });
        }
    }
    return trigger ? fields.map(followAgent) : fields;
}

export const DECISION_MODE_KEY = 'ov_decisionMode';
export const DECISION_HEAD_KEY = 'ov_decisionHeadId';
export const DECISION_THRESHOLD_KEY = 'ov_decisionThreshold';
/** Decision Head 카드가 Apply 로 실어 보내는 칸 — Node 설정 카드의 칸이 아니다. */
export const DECISION_KEYS = [DECISION_MODE_KEY, DECISION_HEAD_KEY, DECISION_THRESHOLD_KEY];

/**
 * Trigger 의 칸은 비우면 Agent 의 값을 따른다 — Agent 화면의 빈 칸 문구("(기본 켬)" 등)는 따를 Agent 값이 없을 때의 말이라 이 자리에서는
 * 거짓이다. 숫자 칸의 placeholder 도 따를 곳으로 바꾼다(Agent 화면이 보이는 기본 숫자가 아니라).
 */
function followAgent(f) {
    const follow = I18n.t('trigger.node.follow');
    if (f.type === 'select' && f.options && f.options.length && f.options[0].value === '') {
        return { ...f, options: [{ ...f.options[0], label: follow }, ...f.options.slice(1)] };
    }
    if (f.type === 'number') return { ...f, placeholder: follow };
    return f;
}

function switchField(key, def) {
    const copy = NODE_SWITCH_COPY[key] || { label: key };
    return { key: 'ov_' + key, label: copy.label, type: 'select', hint: copy.hint, offNote: copy.offNote,
      options: [{ value: '', label: def ? I18n.t('agent.ov.defaultOn') : I18n.t('agent.ov.defaultOff') },
        { value: 'true', label: I18n.t('agent.ov.on') }, { value: 'false', label: I18n.t('agent.ov.off') }] };
}

/** 칸이 비었을 때 따르는 Universe 설정의 이름 — `GET /settings` 가 주는 키다. */
const UNIVERSE_SETTING_OF = { ov_parallelToolCalls: 'llmParallelToolCalls' };

/**
 * `requires` 가 걸린 칸이 지금 쓰이지 않는가 — 그 칸이 따르는 칸이 이 node 에서 꺼져 있으면 그렇다. 따르는 칸이 비었으면
 * Universe 설정을 보고, 거기도 비었으면 끔이다(제품 기본값). Universe 설정을 못 읽었으면({@code universeSetting} 이 null)
 * 막지 않는다 — 모르는 것을 꺼진 것으로 그리면 켜진 배포에서 칸을 못 고친다.
 */
export function requirementOff(field, draft, universeSetting) {
    if (!field.requires) return false;
    const own = draft[field.requires];
    if (own === 'true') return false;
    if (own === 'false') return true;
    if (!universeSetting) return false;
    return universeSetting[UNIVERSE_SETTING_OF[field.requires]] !== true;
}

/** node 만 읽는 on/off 의 <b>읽히는 이름과 설명</b>. 어느 node 에 서는지는 `view.switchDefaults` 가 정한다. */
const NODE_SWITCH_COPY = {
    dataResponseFallback: { label: I18n.t('agent.ov.dataResponseFallback'),
        hint: I18n.t('agent.ov.dataResponseFallback.hint') },
    finalOnLimit: { label: I18n.t('agent.ov.finalOnLimit'), hint: I18n.t('agent.ov.finalOnLimit.hint') },
    finalAfterDataResponse: { label: I18n.t('agent.ov.finalAfterDataResponse'),
        hint: I18n.t('agent.ov.finalAfterDataResponse.hint') },
    textToolCallGuard: { label: I18n.t('agent.ov.textToolCallGuard'), hint: I18n.t('agent.ov.textToolCallGuard.hint') },
    lengthRetryNudge: { label: I18n.t('agent.ov.lengthRetryNudge'), hint: I18n.t('agent.ov.lengthRetryNudge.hint') },
    toolCallRequired: { label: I18n.t('agent.ov.toolCallRequired'), hint: I18n.t('agent.ov.toolCallRequired.hint') },
    executeSqlFromText: { label: I18n.t('agent.ov.executeSqlFromText'),
        hint: I18n.t('agent.ov.executeSqlFromText.hint') },
    concurrentToolExecution: { label: I18n.t('agent.ov.concurrentToolExecution'),
        hint: I18n.t('agent.ov.concurrentToolExecution.hint'),
        offNote: I18n.t('agent.ov.concurrentToolExecution.off') }
};

const OVERRIDE_KEYS = ['modelType', 'modelName', 'url', 'temperature', 'maxTokens', 'topP', 'topK', 'thinkingBudget',
    'verbosity', 'effort', 'parallelToolCalls', 'maxIterations', 'maxLoopSeconds', 'retryCount',
    'maxRepeatedFailures', 'noProgressWarnAfter', 'sameToolWarnAfter', 'resultViewMaxChars', 'concurrentToolExecution',
    'dataResponseFallback', 'finalOnLimit', 'finalAfterDataResponse', 'textToolCallGuard', 'lengthRetryNudge', 'toolCallRequired',
    'executeSqlFromText', 'decisionMode', 'decisionHeadId', 'decisionThreshold'];
/** Effort Preset 의 이름 — quvi-data 의 고정 네 단계와 같다. 칸 key 는 `ov_presetEffort_<이름>` 이고 저장은 `presetEfforts` 묶음 하나다. */
const EFFORT_PRESETS = ['none', 'low', 'medium', 'high'];
const PRESET_EFFORT_KEY = 'ov_presetEffort_';
const BOOLEAN_OVERRIDE_KEYS = ['parallelToolCalls', 'concurrentToolExecution',
    'dataResponseFallback', 'finalOnLimit', 'finalAfterDataResponse', 'textToolCallGuard', 'lengthRetryNudge', 'toolCallRequired',
    'executeSqlFromText'];

export function nodeValues(view) {
    const values = {
        userPromptDescription: view.userPromptDescription || '',
        systemPromptDescription: view.systemPromptDescription || '',
        toolNames: (view.tools || []).filter(t => t.on).map(t => t.name),
        // null = seed 기본값을 따름. 빈 목록은 "전부 Deferred" 라는 다른 값이다.
        residentTools: view.override && Array.isArray(view.override.residentTools) ? view.override.residentTools : null
    };
    const ov = view.override || {};
    OVERRIDE_KEYS.forEach(key => {
        const v = ov[key];
        values['ov_' + key] = v === null || v === undefined ? '' : String(v);
    });
    EFFORT_PRESETS.forEach(preset => {
        values[PRESET_EFFORT_KEY + preset] = (ov.presetEfforts && ov.presetEfforts[preset]) || '';
    });
    return values;
}

/**
 * 고르던 배선(저장 전)을 "이 node 가 받는 것" 읽기에 실을 query — 저장값과 다른 칸만 싣는다(안 실은 칸은 저장값으로 푼다).
 * Resident 의 null(seed 기본값)은 목록 칸 하나로는 빈 목록("전부 Deferred")과 갈리지 않아 따로 싣는다.
 */
export function contextDraftQuery(view, saved, draft) {
    const q = new URLSearchParams();
    if (!saved || !draft) return '';
    const changed = k => JSON.stringify(draft[k] ?? null) !== JSON.stringify(saved[k] ?? null);
    ['systemPromptDescription', 'userPromptDescription'].forEach(k => { if (changed(k)) q.set(k, draft[k] || ''); });
    if (view.toolCalling) {
        if (changed('toolNames')) q.set('toolNames', (draft.toolNames || []).join(','));
        if (changed('residentTools')) {
            if (draft.residentTools == null) q.set('residentToolsDefault', 'true');
            else q.set('residentTools', draft.residentTools.join(','));
        }
    }
    return q.toString();
}

/**
 * 카드 하나의 Apply — 그 카드가 고친 칸만 draft 값으로, 나머지는 저장된 값 그대로 실어 보낸다. 다른 카드에서 고치다 만 값이
 * 함께 반영되면 사람이 누른 Apply 와 반영된 것이 갈린다.
 */
export function wiringPatch(view, saved, draft, keys) {
    const merged = Object.assign({}, saved);
    keys.forEach(k => { merged[k] = draft[k]; });
    // 값 꼴을 폼이 읽은 꼴로 맞춘다(ops-common 의 readForm 과 같다) — 빈 칸은 null("위 층을 따름"), 숫자 칸은 숫자.
    // 빈 문자열을 그대로 보내면 on/off 칸은 false 로 접혀, 쓴 적 없는 "끔"이 저장된다.
    nodeFields(view).forEach(f => {
        if (!(f.key in merged) || f.type === 'multiselect') return;
        const v = merged[f.key];
        if (v === '' || v === undefined) merged[f.key] = null;
        else if (f.type === 'number' && v !== null) merged[f.key] = Number(v);
    });
    return nodePatch(view, merged);
}

/**
 * 모달이 보여준 칸만 실어 보낸다. 안 보여준 칸을 빈 값으로 보내면 그 칸이 지워진다 — quvi-data 는
 * 없는 항목(손대지 않음)과 빈 항목(비움)을 가르므로, 그 구분을 여기서 뭉개면 안 된다.
 */
function nodePatch(view, submitted) {
    const patch = { systemPromptDescription: submitted.systemPromptDescription || '' };
    if (view.userPromptSlot) patch.userPromptDescription = submitted.userPromptDescription || '';
    if (view.toolCalling) patch.toolNames = submitted.toolNames || [];
    // 모달이 안 보여준 노브는 아예 싣지 않는다 — override 는 통째로 교체되므로, 안 보여준 칸을
    // 값으로 채워 보내면 그 node 에 쓴 적 없는 설정이 생긴다.
    const shown = new Set(nodeFields(view).map(f => f.key));
    const override = {};
    OVERRIDE_KEYS.forEach(key => {
        if (shown.has('ov_' + key)) override[key] = submitted['ov_' + key];
    });
    // 가리키는 head 의 id 는 select 의 문자열로 읽혀 오므로 숫자로 접는다
    if (shown.has(DECISION_HEAD_KEY)) {
        const id = submitted[DECISION_HEAD_KEY];
        override.decisionHeadId = id === null || id === undefined || id === '' ? null : Number(id);
    }
    // 삼상(미설정/on/off)이라 select 의 문자열을 여기서 접는다 — 숫자·문자 칸과 달리 그대로 보내면
    // 'false' 라는 참인 문자열이 된다.
    BOOLEAN_OVERRIDE_KEYS.forEach(key => {
        if (!shown.has('ov_' + key)) return;
        const v = submitted['ov_' + key];
        override[key] = v === null ? null : v === 'true';
    });
    if (EFFORT_PRESETS.some(preset => shown.has(PRESET_EFFORT_KEY + preset))) {
        const efforts = {};
        EFFORT_PRESETS.forEach(preset => {
            const v = submitted[PRESET_EFFORT_KEY + preset];
            if (v) efforts[preset] = v;
        });
        override.presetEfforts = Object.keys(efforts).length ? efforts : null;
    }
    // override 는 통째로 교체되므로 tool-calling node 는 다른 카드의 Apply 도 이 값을 실어 보낸다 — 빼면 지워진다.
    if (view.toolCalling) override.residentTools = submitted.residentTools ?? null;
    patch.override = override;
    return patch;
}
