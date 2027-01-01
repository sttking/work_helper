/**
 * Linking Decision Node 의 Training Run 결과 — Threshold 마다의 질문 Coverage 와 결과 크기, 맨 위 질문 Coverage 를 정하는 질문, 질문별
 * 결과, 진단. 값과 진단의 상태는 quvi-data 가 교차 검증으로 정한 것이고 화면은 그리기만 한다.
 */
import { esc, infoTip } from '../shared/ops-common.js';

/** 질문별 결과에 싣는 질문 수 — 질문 Coverage 를 낮추는 것부터. */
export const SHOWN_QUESTIONS = 10;

function percent(value) {
    if (value === null || value === undefined || isNaN(Number(value))) return '—';
    return I18n.t('decision_training.percent', String(Math.round(Number(value) * 1000) / 10));
}

/** 토큰 수 — 천 단위는 k 로 한 자리까지. */
export function tokens(value) {
    if (value === null || value === undefined || isNaN(Number(value))) return '—';
    const n = Number(value);
    return n >= 1000 ? (Math.round(n / 100) / 10) + 'k' : String(Math.round(n));
}

function threshold(value) {
    return thresholdText(value);
}

/**
 * Threshold·확률 — 세 자리까지, 셋째 자리가 0 이면 둘째 자리까지. Training Run 이 정하는 기본(0.023 같은)을 두 자리로 자르면 표·카드·
 * 대화가 서로 다른 값을 말한다.
 */
export function thresholdText(value) {
    const text = Number(value).toFixed(3);
    return text.endsWith('0') ? text.slice(0, -1) : text;
}

function head(label, tip) {
    return `<div class="info-tip-head"><span class="form__label">${esc(label)}</span>${tip ? infoTip(tip) : ''}</div>`;
}

// 표 머리 칸 이름 뒤의 i
function thHead(label, tip) {
    return `<span class="info-tip-head"><span>${esc(label)}</span>${infoTip(tip)}</span>`;
}

function code(text) {
    return `<code class="code-preview code-preview--inline">${esc(text)}</code>`;
}

/**
 * 기본 점 — quvi-data 가 정해 실은 것. 그 표시가 없는 옛 run 은 quvi-data 가 그 head 의 Threshold 를 읽을 때와 같은 규칙으로 고른다(후보의 절반
 * 이하를 가져오는 점 가운데 마지막, 없으면 첫 점) — 서빙이 쓰는 기본과 화면이 어긋나지 않게.
 */
export function isStandard(points, i) {
    if (points.some(p => p.standard === true)) return points[i].standard === true;
    let pick = 0;
    points.forEach((p, j) => {
        if ((typeof p.candidateShare === 'number' ? p.candidateShare : 1) <= 0.5 + 1e-9) pick = j;
    });
    return i === pick;
}

function pointRow(p, isDefault) {
    return `<tr${isDefault ? ' class="dt-linking__default"' : ''}>
        <td>${esc(threshold(p.threshold))}</td>
        <td class="admin-table__num"><strong>${esc(percent(p.questionCoverage))}</strong></td>
        <td class="admin-table__num">${esc(percent(p.itemCoverage))}</td>
        <td class="admin-table__num">${esc(tokens(p.resultTokens))}</td>
        <td class="admin-table__num">${esc(tokens(p.outsideTokens))}</td>
        <td class="admin-table__num">${esc(percent(p.candidateShare))}</td>
        <td>${isDefault ? `<span class="pill pill--blue">${esc(lt('decision_training.linking.default'))}</span>` : ''}</td>
    </tr>`;
}

function pointsHtml(linking) {
    const points = Array.isArray(linking.points) ? linking.points : [];
    if (!points.length) return '';
    const all = linking.allCandidates;
    const reference = all ? `<tr class="dt-linking__reference">
        <td>${esc(lt('decision_training.linking.allCandidates'))}</td>
        <td class="admin-table__num">${esc(percent(all.questionCoverage))}</td>
        <td class="admin-table__num">${esc(percent(all.itemCoverage))}</td>
        <td class="admin-table__num">${esc(tokens(all.resultTokens))}</td>
        <td class="admin-table__num">${esc(tokens(all.outsideTokens))}</td>
        <td class="admin-table__num">${esc(percent(all.candidateShare))}</td><td></td></tr>` : '';
    return head(lt('decision_training.linking.points'), lt('decision_training.linking.points.help'))
        + `<table class="admin-table admin-table--inert-rows dt-result dt-linking">
            <thead><tr><th translate="no">Threshold</th>
                <th class="admin-table__num">${esc(lt('decision_training.linking.col.questionCoverage'))}</th>
                <th class="admin-table__num">${esc(lt('decision_training.linking.col.itemCoverage'))}</th>
                <th class="admin-table__num">${esc(lt('decision_training.linking.col.resultTokens'))}</th>
                <th class="admin-table__num">${esc(lt('decision_training.linking.col.outsideTokens'))}</th>
                <th class="admin-table__num">${esc(lt('decision_training.linking.col.candidateShare'))}</th><th></th></tr></thead>
            <tbody>${points.map((p, i) => pointRow(p, isStandard(points, i))).join('')}${reference}</tbody>
        </table>`;
}

function deciderHtml(linking) {
    const d = linking.decider;
    const points = Array.isArray(linking.points) ? linking.points : [];
    if (!d || !points.length) return '';
    const top = points[points.length - 1];
    return `<div class="alert alert--info alert--compact"><div class="alert__content"><p class="alert__message">${esc(lt(
        'decision_training.linking.decider', percent(top.questionCoverage), threshold(top.threshold), d.question, d.item,
        threshold(d.p), threshold(d.withoutThreshold)))}</p></div></div>`;
}

function questionsHtml(linking) {
    const all = Array.isArray(linking.perQuestion) ? linking.perQuestion : [];
    if (!all.length) return '';
    const shown = all.slice(0, SHOWN_QUESTIONS);
    const rows = shown.map(q => `<tr>
        <td class="cell-fill" title="${esc(q.question)}">${esc(q.question)}</td>
        <td class="admin-table__num">${esc(q.gold)}</td>
        <td class="admin-table__num">${esc(q.neededK)} <span class="dt-muted">/ ${esc(q.candidates)}</span></td>
        <td class="cell-wrap cell-wrap--min">${code(q.lowestGold)} <span class="dt-muted">${esc(threshold(q.lowestGoldP))}</span></td>
    </tr>`).join('');
    return head(lt('decision_training.linking.questions'), lt('decision_training.linking.questions.help'))
        + `<table class="admin-table admin-table--inert-rows dt-result dt-linking">
            <thead><tr><th>${esc(lt('decision_training.linking.col.question'))}</th>
                <th class="admin-table__num">${esc(lt('decision_training.linking.col.gold'))}</th>
                <th class="admin-table__num">${esc(lt('decision_training.linking.col.neededK'))}</th>
                <th>${esc(lt('decision_training.linking.col.lowestGold'))}</th></tr></thead>
            <tbody>${rows}</tbody>
        </table>
        <p class="dt-counts">${esc(lt('decision_training.linking.questions.count', all.length, shown.length))}</p>`;
}

// 진단 줄 아래의 다음에 할 일 — 상태만 보이면 Training Set 을 어떻게 고칠지는 읽는 사람이 다시 짐작해야 한다
function next(key) {
    return `<br><span class="dt-muted">${esc(lt(key))}</span>`;
}

function badge(kind, key) {
    return `<span class="status-badge status-badge--${kind}">${esc(I18n.t(key))}</span>`;
}

/** 진단 줄 — 상태는 quvi-data 가 정한 것이다. 정할 근거가 없는 줄은 서지 않는다. */
export function diagnosisRows(d) {
    const rows = [];
    if (!d) return rows;
    const sparse = Array.isArray(d.sparse) ? d.sparse : [];
    if (sparse.length) {
        rows.push([badge('warning', 'decision_training.linking.diag.sparse'),
            esc(lt('decision_training.linking.diag.sparse.text', sparse.length)) + ' '
            + sparse.map(s => code(s.item) + ` <span class="dt-muted">${esc(s.positives)}</span>`).join(' ')]);
    }
    if (d.fit) {
        const memorized = d.fit.state === 'MEMORIZED';
        rows.push([badge(memorized ? 'warning' : 'success', memorized ? 'decision_training.linking.diag.memorized'
            : 'decision_training.linking.diag.fit'),
            esc(I18n.t('decision_training.linking.diag.fit.text', threshold(d.fit.threshold), percent(d.fit.inSample),
                percent(d.fit.crossValidated))) + (memorized ? next('decision_training.linking.diag.memorized.next') : '')]);
    }
    const curve = d.learningCurve;
    if (curve && Array.isArray(curve.steps) && curve.steps.length && curve.state !== 'UNKNOWN') {
        const improving = curve.state === 'IMPROVING';
        const steps = curve.steps.map(s => lt('decision_training.linking.diag.curve.step', percent(s.share),
            percent(s.questionCoverage), tokens(s.resultTokens))).join(' → ');
        // 같은 몫의 후보를 가져올 때의 질문 Coverage 로 견준다 — 몫이 없는 옛 run 은 맨 위 질문 Coverage 로 견줬다
        const budget = curve.candidateShare != null
            ? lt('decision_training.linking.diag.curve.budget', percent(curve.candidateShare)) + ' ' : '';
        rows.push([badge(improving ? 'warning' : 'success', improving ? 'decision_training.linking.diag.improving'
            : 'decision_training.linking.diag.flat'), esc(budget + steps)
            + next(improving ? 'decision_training.linking.diag.improving.next' : 'decision_training.linking.diag.flat.next')]);
    }
    return rows;
}

function diagnosisHtml(d) {
    const rows = diagnosisRows(d);
    if (!rows.length) return '';
    return head(lt('decision_training.linking.diag'), lt('decision_training.linking.diag.help'))
        + `<table class="admin-table admin-table--inert-rows dt-result dt-linking"><tbody>${
            rows.map(([state, text]) => `<tr><td>${state}</td><td class="cell-wrap">${text}</td></tr>`).join('')}</tbody></table>`;
}

/** quvi-data 가 Training Set 으로 고른 학습 설정과 시도한 것들 — 고른 줄을 표시한다. 옛 run 에는 없다. */
export function settingHtml(setting) {
    const tried = setting && Array.isArray(setting.tried) ? setting.tried : [];
    if (!tried.length) return '';
    // 무게는 1, 비의 제곱근, 비 셋이다(비 = 필요 없음 : 필요함) — 가장 큰 것이 비다
    const ratio = Math.max(...tried.map(t => Number(t.neededWeight)));
    const weightName = w => w <= 1 + 1e-9 ? 'same' : Math.abs(w - ratio) < 1e-9 ? 'ratio' : 'sqrt';
    const rows = tried.map(t => {
        const chosen = t.lambda === setting.lambda && t.neededWeight === setting.neededWeight;
        return `<tr${chosen ? ' class="dt-linking__default"' : ''}>
            <td class="admin-table__num">${esc(String(t.lambda))}</td>
            <td class="admin-table__num">${esc(Number(t.neededWeight).toFixed(1))} <span class="dt-muted">${
                esc(I18n.t('decision_training.linking.setting.weight.' + weightName(Number(t.neededWeight))))}</span></td>
            <td class="admin-table__num">${esc(percent(t.questionCoverage))}</td>
            <td>${chosen ? `<span class="pill pill--blue">${esc(lt('decision_training.linking.setting.chosen'))}</span>` : ''}</td>
        </tr>`;
    }).join('');
    return head(lt('decision_training.linking.setting'), lt('decision_training.linking.setting.help'))
        + `<table class="admin-table admin-table--inert-rows dt-result dt-linking">
            <thead><tr><th class="admin-table__num" translate="no">L2</th>
                <th class="admin-table__num">${thHead(I18n.t('decision_training.linking.setting.col.weight'),
                    lt('decision_training.linking.setting.col.weight.help', Number(ratio).toFixed(1)))}</th>
                <th class="admin-table__num">${thHead(I18n.t('decision_training.linking.setting.col.coverage'),
                    I18n.t('decision_training.linking.setting.col.coverage.help'))}</th><th></th></tr></thead>
            <tbody>${rows}</tbody>
        </table>`;
}

// 그 run 의 Node — 같은 칸이 Node 마다 다른 대상(Semantic Table · Expression)을 센다
let linkingNode = null;
// Provider Decision 을 잰 run 인가 — 학습이 없어 "교차 검증"·"head 가 매긴" 이 아니라 provider 가 낸 확률을 말한다
let linkingProvider = false;

// Provider Decision 을 잰 run 에서 바꿔 읽는 문구 — key 를 통째로 적는 것은 NODE_TEXT 와 같은 까닭이다
const PROVIDER_TEXT = {
    'decision_training.linking.points.help': 'decision_training.linking.points.help.PROVIDER',
    'decision_training.linking.questions.help': 'decision_training.linking.questions.help.PROVIDER',
    'decision_training.linking.decider': 'decision_training.linking.decider.PROVIDER',
};

// 같은 뜻(필요함·필요 없음, Coverage)이 Node 마다 다른 대상을 가리키는 문구 — 없는 Node·key 는 기본 문구를 쓴다.
// key 를 통째로 적어 두는 것은 화면 문자열 key 가 어디서 읽히는지 찾을 수 있게 하려는 것이다.
const NODE_TEXT = {
    EXPRESSION_LINKING: {
        'decision_training.edit.description': 'decision_training.edit.description.EXPRESSION_LINKING',
        'decision_training.linking.col.itemCoverage': 'decision_training.linking.col.itemCoverage.EXPRESSION_LINKING',
        'decision_training.linking.diag.sparse.text': 'decision_training.linking.diag.sparse.text.EXPRESSION_LINKING',
        'decision_training.linking.diag.memorized.next': 'decision_training.linking.diag.memorized.next.EXPRESSION_LINKING',
        'decision_training.linking.setting.col.weight.help': 'decision_training.linking.setting.col.weight.help.EXPRESSION_LINKING',
        'decision_training.served.questions.help': 'decision_training.served.questions.help.EXPRESSION_LINKING',
    },
};

/** {@code nodeType} 에만 맞는 문구의 key — 없으면 {@code key} 그대로. */
export function nodeKey(key, nodeType) {
    return (nodeType && NODE_TEXT[nodeType] && NODE_TEXT[nodeType][key]) || key;
}

function lt(key, ...args) {
    if (linkingProvider && PROVIDER_TEXT[key]) return I18n.t(PROVIDER_TEXT[key], ...args);
    return I18n.t(nodeKey(key, linkingNode), ...args);
}

/**
 * 결과 모달의 칸들 — {@code linking} 이 없으면(Classification, 옛 run) 빈 목록이다.
 *
 * @param provider Provider Decision 을 잰 run 인가 — 학습 설정·외움·학습 곡선이 없고 문구가 provider 의 확률을 말한다
 */
export function linkingSections(linking, nodeType, provider = false) {
    linkingNode = nodeType || null;
    linkingProvider = provider;
    if (!linking) return [];
    const out = [];
    for (const html of [pointsHtml(linking), deciderHtml(linking), questionsHtml(linking), diagnosisHtml(linking.diagnostics),
        settingHtml(linking.setting)]) {
        if (html) out.push({ html });
    }
    if (linking.unsizedItems) {
        out.push({ html: `<p class="settings-hint">${esc(lt('decision_training.linking.unsized', linking.unsizedItems))}</p>` });
    }
    return out;
}
