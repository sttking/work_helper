/**
 * 발화(workflow) 상세 — web_quvi trace/trace-workflow.html·trace/fragments/trace-detail.html(TraceViewController#workflowDetailPage 가
 * 서버에서 그리던 것)을 옮겼다 — 같은 markup·같은 클래스·같은 문장이다. 그린 뒤의 동작은 web_quvi 와 같은 모듈들이다(run-record.js
 * 의 폭포수·고르기·탭·ID 복사·요약 아코디언, trace-targets.js, trace-answer.js, retrieval-record.js, assembly-record.js).
 *
 * 주소는 web_quvi 와 같다: `/admin/trace/workflows/{workflowId}?back=…`. 발화를 못 읽으면 머리와 오류 한 줄만 선다. 결과·보고서·신고·
 * 하위 발화는 못 읽어도 상세가 뜬다(그 자리만 빈다) — 한 블록 때문에 실행 기록 전체를 못 보게 되는 쪽이 더 나쁘다. 큰 본문(node
 * 상태·기록·prompt·출력)은 판을 열 때 받는다(trace-viewers.js).
 *
 * 다른 화면으로 가는 링크는 그 화면이 앱에 있고 그 사람에게 열릴 때만 링크다 — 신고의 Issue(`/admin/inbox/{id}`)·보고서
 * (`/report/{id}`)는 앱 밖이라 표시·제목만 선다(web_quvi 가 채팅 꺼진 배포에서 보고서를 그리던 대로).
 */
import { frameLocation } from '../core/frame-history.js';
import { opensAt } from '../registry.js';
import { TraceAPI } from '../core/trace-api.js';
import { frameCodeBoxes } from '../shared/code-copy.js';
import { backOrDefault } from './trace-conditions.js';
import { TraceFailure } from './trace-dto.js';
import { esc, timeText, countText, zoneNote, statusBadge, workflowHref } from './trace-cells.js';
import { workflowOf, resultOf, failureKind, columnDisplay, TraceTimeline, Kind } from './trace-timeline.js';
import { colorizeSqlBlocks, clearLazy, lazyKey } from './trace-viewers.js';
import { RunRecord } from './run-record.js';
import { TraceTargets } from './trace-targets.js';
import { TraceAnswer } from './trace-answer.js';
import { RetrievalRecord } from './retrieval-record.js';
import { AssemblyRecord } from './assembly-record.js';

const ROOT = 'history-workflow-content';
// quvi-data 가 없는 발화에 싣는 사유(ExceptionMessage.NOT_FOUND) — 도구 거절에는 상태 번호가 없어 이 말로 404 를 안다.
const NOT_FOUND_REASON = '존재하지 않는 입력값입니다.';

let loadToken = 0;

function t(key, ...args) {
    return esc(I18n.t(key, ...args));
}

function attr(name, value) {
    return value == null ? '' : ' ' + name + '="' + esc(value) + '"';
}

function blank(s) {
    return s == null || String(s).trim() === '';
}

function workflowIdOf(path) {
    const m = /^\/admin\/trace\/workflows\/([^/]+)$/.exec(path);
    if (!m) return null;
    try { return decodeURIComponent(m[1]); } catch (e) { return m[1]; }
}

function fullTime(value) {
    const p = TimeText.parts(value, { zone: QuviServerTime.zone });
    return p ? p.full : '';
}

function infoTip(text) {
    return InfoTip.html(text);
}

const CHEVRON = '<path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M19 9l-7 7-7-7"></path>';

// ===== 머리 =====

function headHtml(backHref, workflow, vocs) {
    const q = workflow && !blank(workflow.inputQuestion) ? workflow.question.text : null;
    let html = `<div class="history__header hd-header">
        <a href="${esc(backHref)}" class="button button--dark button--sm flex items-center gap-2">
            <svg width="16" height="16" fill="none" stroke="currentColor" viewBox="0 0 24 24">
                <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M10 19l-7-7m0 0l7-7m-7 7h18" />
            </svg>${t('trace.detail.back')}</a>
        <h3 class="history__title hd-title">${!blank(q)
            ? `<span class="hd-title__text" title="${esc(q)}">${esc(q)}</span>` : t('trace.detail.title')}</h3>`;
    if (workflow) {
        const id = workflow.workflowId;
        const preset = workflow.effortPreset;
        html += `<div class="hd-header__meta">${zoneNote()}
            <button type="button" class="hd-title__id" data-copy-id="${esc(id)}" title="${t('trace.detail.copyId', id)}">${
                esc(id.length > 8 ? id.substring(0, 8) + '…' : id)}</button>`
            // 이 발화에 달린 신고로 건너가는 길 — 운영자가 신고를 다루는 자리는 그 신고의 Issue 다. Issue 로 옮겨지지 않은 옛 신고와
            // Issue 화면이 앱에 없거나 닫힌 사람에게는 표시만 남는다.
            + vocs.map(v => {
                const label = v.status === 'ANSWERED' ? t('trace.detail.vocAnswered') : 'VOC';
                const issue = v.issueId != null ? '/admin/inbox/' + encodeURIComponent(v.issueId) : null;
                return issue && opensAt(issue)
                    ? `<a class="status-badge status-badge--voc" href="${esc(issue)}"${attr('title', v.content)}>${label}</a>`
                    : `<span class="status-badge status-badge--voc"${attr('title', v.content)}>${label}</span>`;
            }).join('')
            + (preset != null ? `<span class="pill pill--neutral" title="${workflow.nodeEffortsText != null
                ? t('trace.detail.effortPreset.nodes', workflow.nodeEffortsText) : t('trace.detail.effortPreset.title')}">${
                t('trace.detail.effortPreset', I18n.has('common.effortPreset.' + preset) ? I18n.t('common.effortPreset.' + preset) : preset)}</span>` : '')
            + (workflow.clientIp != null ? `<span class="pill pill--neutral" title="${t('trace.detail.origin.title')}">${workflow.channel != null
                ? t('trace.detail.origin.withChannel', workflow.clientIp, workflow.channel) : t('trace.detail.origin', workflow.clientIp)}</span>` : '')
            // 단계를 골랐는데 그 단계를 정한 node 가 없으면 단계 이름만으로는 걸린 것처럼 보인다.
            + (preset != null && workflow.effortPresetChangedNoNode ? `<span class="status-badge status-badge--warning" title="${
                t('trace.detail.effortPreset.noNode.title')}">${t('trace.detail.effortPreset.noNode')}</span>` : '')
            + statusBadge(workflow.workflowStatus, null)
            + '</div>';
    }
    return html + '</div>';
}

// ===== 소요시간 요약 =====

function summaryHtml(workflow, profile, timeline) {
    if (!profile && !timeline.hasTokens) return '';
    let html = '<div class="hd-summary"><div class="hd-profile">';
    if (profile) {
        html += `<span class="hd-profile__total">${esc(profile.totalText)}</span>`
            // LLM·SQL 은 누적 합이다 — 후처리 node 가 병렬로 돌아 합이 위 경과 시간을 넘을 수 있어 비율은 내지 않는다.
            + `<span class="hd-profile__item"><i class="hd-profile__swatch hd-profile__swatch--llm"></i>LLM
                <b>${esc(profile.llm.totalText)}</b> <span>${t('trace.detail.profile.calls', countText(profile.llm.calls), profile.llm.avgText)}</span></span>`;
        if (profile.sqlExec.calls > 0) {
            html += `<span class="hd-profile__item"><i class="hd-profile__swatch hd-profile__swatch--sql"></i>SQL
                <b>${esc(profile.sqlExec.totalText)}</b> <span>${t('trace.detail.profile.calls', countText(profile.sqlExec.calls), profile.sqlExec.avgText)}</span></span>`;
        }
        if (profile.appText != null) {
            html += `<span class="hd-profile__item"><i class="hd-profile__swatch hd-profile__swatch--app"></i>${t('trace.detail.profile.appInternal')}${
                infoTip(I18n.t('trace.detail.profile.appInternal.hint'))} <b>${esc(profile.appText)}</b></span>`;
        }
    }
    if (timeline.hasTokens) {
        html += `<span class="hd-profile__item">${t('trace.detail.tokens')} <b>${esc(timeline.inputTokensText + ' / ' + timeline.outputTokensText)}</b></span>`;
    }
    if (timeline.models.length) {
        html += `<span class="hd-profile__item">${t('trace.detail.model')} <b>${esc(timeline.models.join(', '))}</b></span>`;
    }
    const detailId = 'profiledetail-' + workflow.workflowId;
    if (profile && profile.hasDetail) {
        html += `<button type="button" class="accordion-panel-toggle accordion-panel-toggle--inline" data-target="${esc(detailId)}">
            <span>${t('trace.detail.profile.details')}</span>
            <svg class="hd-accordion-icon" fill="none" stroke="currentColor" viewBox="0 0 24 24">${CHEVRON}</svg></button>`;
    }
    html += '</div>';
    if (profile && profile.hasDetail) {
        // 앱 내부 시간을 구간별로 쪼갠 계측 — 계측이 붙은 구간만 나오므로 합이 '앱 내부' 보다 작을 수 있다.
        html += `<div id="${esc(detailId)}" class="hidden hd-detail"><div class="hd-detail__section">
            <div class="hd-detail__caption">${t('trace.detail.profile.segments')}${infoTip(I18n.t('trace.detail.profile.segments.hint'))}</div>
            <table class="hd-detail__table"><thead><tr><th>${t('trace.detail.profile.col.section')}</th><th>${t('trace.detail.profile.col.count')}</th>
                <th>${t('trace.detail.profile.col.total')}</th><th>${t('trace.detail.profile.col.avg')}</th></tr></thead>
            <tbody>${profile.appBreakdown.map(st => `<tr><td>${esc(st.label)}</td><td>${t('trace.detail.profile.callCount', countText(st.calls))}</td>
                <td>${esc(st.totalText)}</td><td>${esc(st.avgText)}</td></tr>`).join('')}</tbody></table></div></div>`;
    }
    return html + '</div>';
}

// ===== 부모·하위·Support Call =====

function spawnHtml(workflow) {
    if (workflow.parentWorkflowId == null && !workflow.children.length && workflow.supportOf == null && !workflow.aboutCalls.length) return '';
    let html = '<div class="hd-spawn">';
    if (workflow.parentWorkflowId != null) {
        html += `<a class="hd-spawn__parent" href="${esc(workflowHref(workflow.parentWorkflowId))}">${t('trace.detail.parent')}</a>`;
    }
    // Support Call 의 상세는 대상 turn 으로 되돌아가는 길이 머리에 선다 — 관계 이름이 곧 "왜 이 호출이 있나" 의 답이다.
    if (workflow.supportOf != null) {
        html += `<a class="hd-spawn__parent" href="${esc(workflowHref(workflow.supportOf.workflowId))}">${
            t('trace.detail.supportOf.' + String(workflow.supportOf.relation).toLowerCase())}</a>`;
    }
    if (workflow.aboutCalls.length) {
        html += `<div class="hd-spawn__title">${t('trace.detail.supportCalls.about')} <b>${workflow.aboutCalls.length}</b></div>`
            + workflow.aboutCalls.map(c => `<a class="hd-spawn__child" href="${esc(workflowHref(c.workflowId))}">
                <span class="pill pill--indigo">${t('trace.detail.supportCall.relation.about')}</span>${statusBadge(c.workflowStatus, null)}
                <span class="hd-spawn__q">${esc(c.nodeName != null ? c.nodeName : c.workflowId)}</span>${c.workflowStart != null
                    ? `<span class="hd-spawn__meta">${esc(timeText(c.workflowStart))}</span>` : ''}</a>`).join('');
    }
    if (workflow.children.length) {
        html += `<div class="hd-spawn__title">${t('trace.detail.children')} <b>${workflow.children.length}</b></div>`
            + workflow.children.map(c => `<a class="hd-spawn__child" href="${esc(workflowHref(c.workflowId))}">${statusBadge(c.workflowStatus, null)}
                <span class="hd-spawn__q">${esc(c.inputQuestion != null ? c.inputQuestion : c.workflowId)}</span></a>`).join('');
    }
    return html + '</div>';
}

// ===== 실패 띠 =====

// 오류로 끝난 턴이면 어디서 무엇이 났는지가 화면 첫 줄이다. 짚는 자리: 오류로 끝난 node 의 마지막 실패한 SQL 시도, 없으면 그 node.
function failHtml(workflow, timeline) {
    if (workflow.workflowStatus !== 'error') return '';
    const parent = timeline.failureParent;
    const failure = timeline.failure;
    let msg = '';
    // 사유 기록은 quvi 가 turn 끝에 남긴 분류와 사용자에게 나간 문구다 — 기록이 없는 옛 turn 은 이 줄이 없다.
    if (workflow.failure) {
        msg += `<div><b>${t('trace.detail.fail.reason')}</b> <span>${esc(TraceFailure.labelOf(workflow.failure.category))}</span>${
            workflow.failure.message != null ? ` — <span>${esc(workflow.failure.message)}</span>` : ''}</div>`;
    }
    if (parent) {
        msg += `<b>${t('trace.detail.fail.at', parent.name + (failure ? ' › SQL #' + failure.index : ''))}</b>`;
        if (failure && failure.attempt.errorMessage != null) {
            msg += ` — <code class="hd-fail__error">${esc(failure.attempt.errorMessage)}</code>`;
        }
        // 그 node 가 LLM 을 다시 부르고도 끝내 실패했으면 몇 번이었고 각각 무엇으로 끝났는지 — 모두 같으면 한 줄, 아니면 시도마다.
        if (!failure && parent.allCallsFailed) {
            const tries = parent.calls;
            const same = parent.sharedOutcomeLabel();
            if (same != null) msg += ' ' + esc('— ' + I18n.t('trace.detail.fail.triesAll', tries.length, same));
            else msg += ' ' + esc('— ' + I18n.t('trace.detail.fail.tries', tries.length));
            if (same == null && parent.anyCallOutcome) {
                msg += tries.map(g => {
                    const outcome = g.outcomeLabel();
                    return `<div>${outcome != null ? t('trace.run.try.outcome', g.index, outcome) : t('trace.run.try.error', g.index)}</div>`;
                }).join('');
            }
        }
    } else {
        msg += t('trace.detail.fail.unknown');
    }
    return `<div class="alert alert--error alert--compact hd-fail"><div class="alert__content"><div class="alert__message">${msg}</div></div>${
        parent ? `<button type="button" class="button button--danger button--xs" data-trace-jump="${esc(parent.id)}"${
            attr('data-trace-tab', failure ? 'sql' : null)}${attr('data-trace-focus', failure ? failure.id : null)}>${t('trace.detail.fail.jump')}</button>` : ''}</div>`;
}

// ===== 그 발화가 내놓은 것 =====

/** 결과 항목 하나 — 상태 띠·(시도 판이 아니면) SQL·오류·빈 표·미리보기 표. row 가 있으면 SQL 은 그 판이 이미 보였다. */
function resultItemHtml(item, row) {
    let html = `<div><div class="hd-answer__head"><span class="hd-answer__caption">${row == null ? 'SQL' : t('trace.detail.result')}</span>`;
    // 칩은 사람이 부르는 이름이다. quvi 의 code 는 찾아 볼 때만 쓰니 툴팁에 둔다.
    if (item.failed) {
        html += `<span class="status-badge status-badge--error"${attr('title', item.error.code)}>${t('trace.detail.sql.failure.' + failureKind(item.error.code))}</span>`;
    }
    if (item.rowCount != null) {
        html += `<span class="status-badge ${item.emptyResult ? 'status-badge--warning' : 'status-badge--neutral'}">${t('trace.detail.rows', countText(item.rowCount))}</span>`;
    }
    if (item.documentIndex) html += '<span class="status-badge status-badge--info">Document Index</span>';
    if (item.loadName != null) html += `<span class="status-badge status-badge--info">${esc('load: ' + item.loadName)}</span>`;
    // 미리보기는 표의 앞부분이다. 안 말하면 10행짜리 답으로 읽힌다.
    if (item.truncated) html += `<span class="hd-answer__hint">${t('trace.detail.sql.showingFirst', countText(item.rows.length))}</span>`;
    html += '</div>';
    if (row == null && !blank(item.sql)) html += `<pre class="hd-sql-block" data-copyable="sql">${esc(item.sql)}</pre>`;
    // 실패한 시도의 판은 그 오류를 SQL 바로 아래에 이미 보였다 — 같은 문장을 두 번 그리지 않는다.
    if (item.failed && item.error.message != null && (row == null || row.attempt.success)) {
        html += `<div class="hd-answer__norows hd-answer__norows--error">${esc(item.error.message)}</div>`;
    }
    // 0행은 가장 조용한 오답이다 — 빈 표로 그리면 아무도 못 본다.
    if (item.emptyResult) html += `<div class="hd-answer__norows">${t('trace.detail.sql.empty')}</div>`;
    if (item.rows.length) {
        // 머리글은 라벨, 제목은 실제 컬럼명 — 문장과 대조할 때 필요한 건 후자다.
        html += `<div class="result-preview__table-wrapper"><table class="result-preview__table"><thead><tr>${
            item.columns.map(c => `<th${attr('title', c.name)}>${esc(columnDisplay(c))}</th>`).join('')}</tr></thead><tbody>${
            item.rows.map(r => `<tr>${r.map(cell => `<td${cell == null ? ' class="hd-null"' : ''}>${esc(cell != null ? cell : 'NULL')}</td>`).join('')}</tr>`).join('')
        }</tbody></table></div>`;
    }
    return html + '</div>';
}

function questionRowHtml(workflow) {
    if (blank(workflow.inputQuestion)) return '';
    const q = workflow.question;
    if (!q.targets.length) {
        return `<div class="hd-answer__row"><span class="hd-answer__label">Q</span><span class="hd-answer__body">${esc(q.text)}</span></div>`;
    }
    // 요소를 골라 보낸 수정 지시 — 고른 요소는 칩으로, 친 말은 그 아래다. 칩의 종류·이름은 trace-targets.js 가 원문에서 읽는다.
    return `<div class="hd-answer__row"><span class="hd-answer__label">Q</span>
        <div class="hd-answer__body hd-answer__body--stack" data-trace-targets><div class="hd-target-chips">${
            q.targets.map((target, i) => `<button type="button" class="hd-target-chip" data-snippet="${esc(target.snippet)}"${attr('data-qid', target.qid)}
                aria-expanded="false"><span class="hd-target-chip__num">${i + 1}</span><span class="hd-target-chip__kind">${t('trace.target.element')}</span><span
                class="hd-target-chip__label"></span></button>`).join('')}</div>
            <pre class="code-preview code-preview--block" data-trace-target-source hidden></pre>
            <span class="hd-answer__text">${esc(q.text)}</span></div></div>`;
}

function noAnswerText(workflow) {
    // 보고서 작업은 애초에 답을 내놓는 자리가 아니고, '완료' 로 끝난 턴은 결과 저장소에 답을 남기지 않아도 답이 있다(Node 출력).
    if (workflow.workflowType === 'REPORT') return t('trace.detail.noRows.report');
    return workflow.workflowStatus === 'completed' ? t('trace.detail.noRows.completed') : t('trace.detail.noRows.answer');
}

function reportRowHtml(report) {
    // 보고서 화면은 앱 밖이라 제목만 선다 — web_quvi 가 채팅을 안 여는 배포에서 그리던 대로.
    return `<div class="hd-answer__row"><span class="hd-answer__label" title="${t('trace.detail.report.label')}">R</span>
        <span class="hd-answer__body hd-answer__body--inline"><span>${esc(report.title)}</span>${report.changedSinceSaved
            ? `<span class="hd-answer__hint">${t('trace.detail.report.editedAfter', timeText(report.updatedAt))}</span>` : ''}${!report.madeHere
            ? `<span class="hd-answer__hint">${t('trace.detail.report.actedOn')}</span>` : ''}</span></div>`;
}

function receivedButton(r) {
    return `<button type="button" class="button button--ghost button--xs" data-trace-jump="${esc(r.jumpId)}" data-trace-tab="sql" data-trace-focus="${esc(r.id)}">${
        r.receivedLabel != null ? `<span>${esc(r.receivedLabel + ' · ')}</span>` : ''}<span>${esc('SQL #' + r.index)}</span>${
        r.result.failed ? `<span class="hd-dt__err">${esc(' · ' + I18n.t('trace.detail.sql.failed'))}</span>` : ''}${
        r.result.rowCount != null ? `<span>${esc(' · ' + I18n.t('trace.detail.rows', countText(r.result.rowCount)))}</span>` : ''}</button>`;
}

// 결과가 없는 턴(에러·되묻기·취소)에도 질문은 선다 — 운영자가 가장 열어보고 싶은 것이 실패한 턴이다.
function answerHtml(workflow, result, report, timeline) {
    if (result == null && report == null && blank(workflow.inputQuestion)) return '';
    let qa = questionRowHtml(workflow);
    if (result && result.hasAnswer) {
        qa += `<div class="hd-answer__row"><span class="hd-answer__label">A</span><span class="hd-answer__body" data-trace-answer>${esc(result.finalAnswer)}</span></div>`;
    }
    if ((result == null || (!result.sqls.length && !result.hasAnswer)) && report == null) {
        qa += `<div class="hd-answer__row"><span class="hd-answer__label">A</span><span class="hd-answer__body hd-answer__body--none">${noAnswerText(workflow)}</span></div>`;
    }
    // 사용자가 받은 표 — 그 표를 내놓은 SQL 시도로 가는 손잡이. 표 자체는 그 node 판의 SQL 탭에 있다.
    if (timeline.receivedRows.length) {
        qa += `<div class="hd-answer__row"><span class="hd-answer__label"></span><span class="hd-answer__body hd-answer__body--inline">
            <span class="hd-answer__hint">${t('trace.detail.received')}</span>${timeline.receivedRows.map(receivedButton).join('')}</span></div>`;
    }
    if (report) qa += reportRowHtml(report);
    let html = `<div class="hd-answer"><div class="hd-answer__qa">${qa}</div>`;
    // SQL 원문이 같은 시도가 없어 어느 행에도 못 붙은 결과 — 버리면 그 turn 의 표를 볼 자리가 없어진다.
    if (timeline.looseResults.length) {
        html += `<div class="hd-answer__loose"><div class="hd-answer__head"><div class="info-tip-head"><span class="hd-answer__caption">${
            t('trace.detail.result.loose')}</span>${infoTip(I18n.t('trace.detail.result.loose.hint'))}</div></div>${
            timeline.looseResults.map(item => `<div class="hd-answer__item">${resultItemHtml(item, null)}</div>`).join('')}</div>`;
    }
    return html + '</div>';
}

// ===== 실행 기록 — 왼쪽 폭포수 · 오른쪽 상세 =====

function kindHtml(row) {
    const k = row.kind;
    return `<span class="hd-kind hd-kind--${k.toLowerCase()}">${k === Kind.NODE ? 'N' : k === Kind.RECORD ? 'R' : 'SQL'}</span>`;
}

function rowName(row) {
    return row.kind === Kind.SQL ? 'SQL #' + row.index : row.name != null ? row.name : I18n.t('trace.detail.node.unnamed');
}

function barStyle(r) {
    return 'left:' + r.left + ';width:' + r.width;
}

function wfRowHtml(row, timeline) {
    const subs = timeline.subRunsOf(row.id);
    let html = `<div class="hd-wf__row${row.failed ? ' hd-wf__row--err' : ''}${row.kind === Kind.RECORD ? ' hd-wf__row--record' : ''}" role="button" tabindex="0" data-row="${esc(row.id)}">
        <div class="hd-wf__name">${kindHtml(row)}<span class="hd-wf__dot hd-wf__dot--${esc(row.status)}"></span>
            <span class="hd-wf__nm">${esc(rowName(row))}</span>${row.retryCount > 0
                ? `<span class="status-badge status-badge--warning">${t('trace.run.retry', row.retryCount)}</span>` : ''}${row.afterTurn
                ? `<span class="pill pill--amber">${t('trace.run.afterTurn.pill')}</span>` : ''}${row.description != null
                ? `<span class="hd-wf__ds">${esc(row.description)}</span>` : ''}${subs.length
                ? `<button type="button" class="hd-wf__expand" data-sub-toggle aria-expanded="false" data-sub-for="${esc(row.id)}" title="${
                    t('trace.run.sub.toggle')}"><span aria-hidden="true">▸</span> ${subs.length}</button>` : ''}</div>
        <div class="hd-wf__track">`;
    if (row.afterTurn && row.startText != null) html += `<span class="hd-wf__muted">${esc(row.startText)}</span>`;
    if (row.record && row.record.recordedAt != null) {
        html += `<span class="hd-wf__muted hd-wf__at" title="${esc(fullTime(row.record.recordedAt))}">${esc(timeText(row.record.recordedAt))}</span>`;
    }
    if (row.placed) {
        html += `<i class="hd-wf__bar hd-wf__bar--${row.kind.toLowerCase()}${row.failed ? ' hd-wf__bar--err' : ''}" style="${barStyle(row)}"${attr('title', row.startText)}></i>`;
    }
    // 그 회차의 LLM 호출·SQL 시도 — node 막대 위에 구간으로 얹는다.
    row.calls.filter(c => c.placed).forEach(c => {
        html += `<i class="hd-wf__bar ${c.discarded ? 'hd-wf__bar--llm-discarded' : 'hd-wf__bar--llm'}" style="${barStyle(c)}" title="${
            esc('LLM ' + c.startText + ' · ' + c.durationText + (c.discarded ? ' · ' + I18n.t('trace.run.discarded') : ''))}"></i>`;
    });
    row.attempts.filter(a => a.placed).forEach(a => {
        html += `<i class="hd-wf__bar ${a.failed ? 'hd-wf__bar--err' : 'hd-wf__bar--sql'}" style="${barStyle(a)}" title="${
            esc('SQL #' + a.index + ' ' + a.startText + ' · ' + (a.notRun ? I18n.t('trace.run.notRun') : a.durationText))}"></i>`;
    });
    return html + `</div>
        <span class="hd-wf__num">${esc(row.notRun ? I18n.t('trace.run.notRun') : (row.durationText || ''))}</span>
        <span class="hd-wf__num">${esc(row.tokensText || '')}</span></div>`;
}

// 하위 발화의 한 단계 — 폭포수 줄과 같은 모양의 요약. 상세 판이 없으니 고르지 않는다.
function wfSubRowHtml(row) {
    return `<div class="hd-wf__row hd-wf__row--sub${row.failed ? ' hd-wf__row--err' : ''}">
        <div class="hd-wf__name">${kindHtml(row)}<span class="hd-wf__dot hd-wf__dot--${esc(row.status)}"></span>
            <span class="hd-wf__nm">${esc(row.name != null ? row.name : I18n.t('trace.detail.node.unnamed'))}</span>${row.description != null
                ? `<span class="hd-wf__ds">${esc(row.description)}</span>` : ''}</div>
        <div class="hd-wf__track">${row.placed ? `<i class="hd-wf__bar hd-wf__bar--node${row.failed ? ' hd-wf__bar--err' : ''}" style="${
            barStyle(row)}"${attr('title', row.startText)}></i>` : ''}${row.calls.filter(c => c.placed).map(c => `<i class="hd-wf__bar ${
            c.discarded ? 'hd-wf__bar--llm-discarded' : 'hd-wf__bar--llm'}" style="${barStyle(c)}"></i>`).join('')}</div>
        <span class="hd-wf__num">${esc(row.durationText || '')}</span>
        <span class="hd-wf__num">${esc(row.tokensText || '')}</span></div>`;
}

// 응답 오류로 다시 부른 회차 — 프롬프트·출력 탭에서 시도를 고른다. 처음엔 버리지 않은 시도다. node 를 오류로 끝낸 마지막 시도도
// 버린 시도와 같은 꼬리표를 단다. 꼬리표는 그 시도가 무엇으로 끝났는지이고, 기록에 없으면 '오류'.
function callPickerHtml(row) {
    if (row.calls.length <= 1) return '';
    return `<div class="segmented segmented--sm hd-dt__calls" role="group">${row.calls.map(g => {
        const outcome = g.failedCall ? g.outcomeLabel() : null;
        const text = !g.failedCall ? t('trace.run.try', g.index)
            : outcome != null ? t('trace.run.try.outcome', g.index, outcome) : t('trace.run.try.error', g.index);
        return `<button type="button" class="segmented__option${!g.discarded ? ' segmented__option--active' : ''}" data-dt-pick="${g.index}">${text}</button>`;
    }).join('')}</div>`;
}

// SQL 시도 하나의 본문. 사용자가 받은 표를 내놓은 시도면 그 표가 여기 선다 — SQL 과 그 표를 한 자리에서 대조한다.
function attemptBodyHtml(a) {
    return `<div><pre class="hd-sql-block" data-copyable="sql">${esc(a.attempt.sql)}</pre>${!a.attempt.success
        ? `<div class="hd-attempt__error">${esc(a.attempt.errorMessage)}</div>` : ''}${a.result == null && a.attempt.rowCount != null
        ? `<p class="hd-answer__hint">${t('trace.run.rowsHint', countText(a.attempt.rowCount))}</p>` : ''}${a.result != null
        ? `<div class="hd-dt__result">${resultItemHtml(a.result, a)}</div>` : ''}</div>`;
}

function lazyAttr(kind, workflowId, id, fields) {
    return ` data-lazy="${esc(lazyKey(kind, workflowId, id, fields))}"`;
}

function nodeBodyHtml(row, first, workflowId, timeline) {
    const n = row.node;
    let html = '';
    if (first != null) {
        const tab = (name, label, extra) => `<button type="button" class="tabs__tab${extra || ''}${first === name ? ' tabs__tab--active' : ''}" data-dt-tab="${name}">${label}</button>`;
        html += `<div class="tabs tabs--sm hd-dt__tabs" translate="no">${row.anyOutput ? tab('output', t('trace.detail.output')) : ''}${
            row.anyPrompt ? tab('prompt', t('trace.detail.prompt')) : ''}${row.attempts.length ? tab('sql', 'SQL') : ''}${
            n.hasState ? tab('state', t('trace.detail.node.state'), ' hd-dt__tab--dev') : ''}</div>`;
    } else {
        html += `<div class="hd-dt__body hd-empty">${t('trace.run.noBody')}</div>`;
    }
    const hidden = name => first !== name ? ' hidden' : '';
    if (n.hasState) {
        html += `<div class="hd-dt__body" data-dt-section="state"${hidden('state')}><div class="hd-json-viewer"${
            lazyAttr('node-state', workflowId, n.nodeId)} data-lazy-field="data"></div></div>`;
    }
    if (row.anyPrompt) {
        html += `<div class="hd-dt__body" data-dt-section="prompt"${hidden('prompt')}>${callPickerHtml(row)}${row.calls.map(g => `<div data-dt-call="${g.index}"${
            g.discarded ? ' hidden' : ''}>${g.generation.hasPrompt
            // 같은 Generation 을 필드별로도, 전체 글로도 본다. 필드별이 기본이고 전체는 처음 누를 때 받아 그린다.
            ? `<div class="hd-pf__toolbar"><div class="segmented segmented--sm" data-pf-switch>
                <button type="button" class="segmented__option segmented__option--active" data-pf-view="fields">${t('trace.detail.prompt.view.fields')}</button>
                <button type="button" class="segmented__option" data-pf-view="full">${t('trace.detail.prompt.view.full')}</button></div>
                <span class="hd-pf__toolbar-note" data-pf-note></span></div>
                <div data-pf-pane="fields" data-pf-load${lazyAttr('generation', workflowId, g.generation.id, true)}></div>
                <div data-pf-pane="full" hidden><div class="hd-pf__jump" data-pf-jump></div>
                <div class="hd-prompt-viewer" data-rendered="deferred"${lazyAttr('generation', workflowId, g.generation.id)} data-lazy-field="prompt"></div></div>`
            : `<div class="hd-empty">${t('trace.run.noBody')}</div>`}</div>`).join('')}</div>`;
    }
    if (row.anyOutput) {
        // 출력의 tool 카드는 부른 것만 말한다 — 그 SQL 이 막혔거나 실패했으면 결과를 카드 앞에 한 줄로 세운다.
        html += `<div class="hd-dt__body" data-dt-section="output"${hidden('output')}>${row.attempts.filter(a => a.failed).map(a => `<div class="hd-dt__attempt">
            <div class="hd-dt__attempt-head"><span class="hd-dt__attempt-name">${esc('SQL #' + a.index)}</span><span class="status-badge status-badge--error">${
                a.result != null && a.result.failed ? t('trace.detail.sql.failure.' + failureKind(a.result.error.code)) : t('trace.detail.attempt.failed')}</span>${
                a.notRun ? `<span>${t('trace.detail.attempt.notRun')}</span>` : ''}</div>
            <div class="hd-attempt__error">${esc(a.attempt.errorMessage)}</div></div>`).join('')}${callPickerHtml(row)}${row.calls.map(g => `<div data-dt-call="${g.index}"${
            g.discarded ? ' hidden' : ''}>${g.generation.hasOutput
            ? `<div class="hd-json-viewer" data-pf-output${lazyAttr('generation', workflowId, g.generation.id, true)} data-lazy-field="output"></div>`
            : `<div class="hd-empty">${t('trace.run.noBody')}</div>`}</div>`).join('')}</div>`;
    }
    // 그 회차의 SQL 시도. 한 응답이 ExecuteSql 을 여럿 부르면 시도가 차례로 쌓인다.
    if (row.attempts.length) {
        html += `<div class="hd-dt__body" data-dt-section="sql"${hidden('sql')}>${row.attempts.map(a => `<div class="hd-dt__attempt" data-dt-attempt="${esc(a.id)}">
            <div class="hd-dt__attempt-head"><span class="hd-dt__attempt-name">${esc('SQL #' + a.index)}</span><span class="status-badge ${
                a.failed ? 'status-badge--error' : 'status-badge--success'}">${a.failed ? t('trace.detail.attempt.failed') : t('trace.detail.attempt.success')}</span>${
                timeline.failure != null && timeline.failure.id === a.id ? `<span class="status-badge status-badge--error">${t('trace.detail.attempt.fatal')}</span>` : ''}
                <span>${esc(a.notRun ? I18n.t('trace.detail.attempt.notRun') : a.durationText)}</span>${a.attempt.rowCount != null
                ? `<span>${t('trace.detail.rows', countText(a.attempt.rowCount))}</span>` : ''}</div>${attemptBodyHtml(a)}</div>`).join('')}
            <p class="hd-answer__hint">${t('trace.detail.attempts.hint')}</p></div>`;
    }
    return html;
}

function recordBodyHtml(row, workflowId) {
    const field = row.record.field;
    // Semantic Layer 검색·조립 기록은 읽기 좋은 모양을 원문 위에 그린다(retrieval-record.js · assembly-record.js).
    return `<div class="hd-dt__body" data-dt-section="record">${row.retrievalRecord
        ? `<div class="hd-retrieval" data-retrieval-record${lazyAttr('record', workflowId, field)}></div>` : ''}${row.record.kind === 'ASSEMBLY'
        ? `<div class="hd-retrieval" data-assembly-record${lazyAttr('record', workflowId, field)}></div>` : ''}${row.record.kind === 'FINAL_STATE'
        ? `<p class="hd-dt__lead">${t('trace.record.finalState.about')}</p>` : ''}
        <div class="hd-json-viewer"${lazyAttr('record', workflowId, field)} data-lazy-field="data"></div></div>`;
}

// 고른 행의 상세. 본문은 탭을 처음 열 때 받는다.
function dtPaneHtml(row, timeline, workflowId) {
    const first = row.firstTab;
    const last = row.lastCall;
    let status = '';
    if (row.record == null) {
        const cls = row.status === 'ok' ? 'status-badge--success' : row.status === 'err' ? 'status-badge--error' : 'status-badge--neutral';
        const text = row.node != null ? row.node.nodeStatus : I18n.t(row.failed ? 'trace.detail.attempt.failed' : 'trace.detail.attempt.success');
        status = `<span class="status-badge ${cls}">${esc(text)}</span>`;
    }
    let head = `<div class="hd-dt__head"><div class="hd-dt__title">${kindHtml(row)}<span class="hd-dt__name">${esc(rowName(row))}</span>${status}${
        timeline.failureParent != null && timeline.failureParent.id === row.id ? `<span class="status-badge status-badge--error">${t('trace.detail.attempt.fatal')}</span>` : ''}${
        // node 상태는 응답을 마쳤는지만 말한다 — 그 응답이 보낸 SQL 이 막혔는지는 별 칩이 말한다.
        row.failedAttemptCount > 0 ? `<span class="status-badge status-badge--warning">${t('trace.detail.node.attemptsFailed', row.failedAttemptCount)}</span>` : ''}${
        row.received ? `<span class="status-badge status-badge--neutral">${esc(row.receivedLabel != null ? row.receivedLabel : I18n.t('trace.detail.received.one'))}</span>` : ''}</div>
        <div class="hd-dt__meta">`;
    if (row.startText != null) head += `<span>${t('trace.run.start')} <b>${esc(row.startText)}</b></span>`;
    if (row.notRun) head += `<span><b>${t('trace.detail.attempt.notRun')}</b></span>`;
    if (!row.notRun && row.durationText != null) head += `<span>${t('trace.run.col.elapsed')} <b>${esc(row.durationText)}</b></span>`;
    if (row.attempt && row.attempt.rowCount != null) head += `<span><b>${t('trace.detail.rows', countText(row.attempt.rowCount))}</b></span>`;
    if (last) head += `<span>${t('trace.detail.model')} <b>${esc(last.generation.model != null ? last.generation.model : '-')}</b></span>`;
    if (last && last.generation.tokenDisplay != null) head += `<span>${esc(last.generation.tokenDisplay)}</span>`;
    if (row.retryCount > 0) head += `<span class="status-badge status-badge--warning">${t('trace.run.retry.detail', row.retryCount)}</span>`;
    // 세 기록이 같은 자리에 언제 적은 기록인지를 단다 — 기록 시각이 무엇의 시각인지가 기록마다 다르다.
    if (row.record) {
        head += `<span><b>${t('trace.record.when.' + row.record.kind)}</b>${infoTip(I18n.t('trace.record.when.' + row.record.kind + '.hint'))}</span>`;
    }
    if (row.record && row.record.recordedAt != null) head += `<span>${esc(timeText(row.record.recordedAt))}</span>`;
    if (row.node && row.node.nodeStart != null) head += `<span>${esc(timeText(row.node.nodeStart))}</span>`;
    if (row.description != null) head += `<span>${esc(row.description)}</span>`;
    head += '</div></div>';

    let body = '';
    // 시간축에 못 놓은 SQL 시도 — 품은 node 가 없어 제 판을 갖는다.
    if (row.attempt) {
        body += `<div class="hd-dt__body" data-dt-section="sql">${attemptBodyHtml(row)}<p class="hd-answer__hint">${t('trace.detail.attempts.hint')}</p></div>`;
    }
    if (row.record) body += recordBodyHtml(row, workflowId);
    if (row.node) body += nodeBodyHtml(row, first, workflowId, timeline);
    return `<section class="hd-dt__pane" data-pane="${esc(row.id)}"${row.id !== timeline.selectedId ? ' hidden' : ''}>${head}${body}</section>`;
}

function runHtml(workflow, timeline) {
    const all = timeline.allRows;
    if (!all.length) return `<div class="hd-runpanel"><div class="hd-empty">${t('trace.detail.noNodes')}</div></div>`;
    let list = '';
    timeline.turnRows.forEach(r => {
        list += wfRowHtml(r, timeline);
        // 이 node 가 띄운 하위 발화 — 접어 둔 채로 서고, 줄의 펼침 단추가 연다. 요약 줄이라 고를 수 없다.
        timeline.subRunsOf(r.id).forEach(subs => {
            list += `<div class="hd-wf__sub" hidden data-sub-of="${esc(r.id)}"><a class="hd-wf__subhead" href="${esc(workflowHref(subs.workflowId))}" title="${
                t('trace.run.sub.open')}"><span class="hd-child-mark">↳</span><span class="hd-wf__subq">${esc(subs.question != null ? subs.question : subs.workflowId)}</span></a>${
                subs.rows.map(wfSubRowHtml).join('')}</div>`;
        });
    });
    // turn 이 답한 뒤 그 turn 을 읽은 호출 — 종료 선 아래에 따로 선다. 막대를 그리면 turn 이 더 오래 걸린 것으로 읽힌다.
    if (timeline.afterTurnRows.length) {
        list += `<div class="hd-wf__end"><span>${t('trace.run.afterTurn.end')}</span>${workflow.workflowEnd != null
            ? `<span>${esc(timeText(workflow.workflowEnd))}</span>` : ''}<span class="hd-wf__muted">${t('trace.run.afterTurn.note')}</span></div>`
            + timeline.afterTurnRows.map(r => wfRowHtml(r, timeline)).join('');
    }
    // 실행 단계가 아닌 그 turn 의 기록 — 켜야 보인다. 막대가 없다: 그 시각은 기록을 쓴 때다.
    if (timeline.records.length) {
        list += `<div class="hd-wf__group hd-wf__group--records">${t('trace.run.records')}</div>` + timeline.records.map(r => wfRowHtml(r, timeline)).join('');
    }
    if (timeline.unplacedAttempts.length) {
        list += `<div class="hd-wf__group">${t('trace.run.unplaced', timeline.unplacedAttempts.length)}</div>`
            + timeline.unplacedAttempts.map(r => wfRowHtml(r, timeline)).join('');
    }
    // 조립됐지만 이번 턴에 돌지 않은 node — 그 turn 의 조립 기록이 적은 nodeSkips.
    const skips = timeline.skips.length ? `<div class="hd-wf__skips"><span>${t('trace.run.skips')}</span> ${timeline.skips.map((s, i) => `<code>${
        esc(s.node)}</code> <span>${esc(s.reason)}</span>${i < timeline.skips.length - 1 ? '<span> · </span>' : ''}`).join('')}</div>` : '';
    return `<div class="hd-runpanel"><div class="hd-run" data-trace-run${attr('data-selected', timeline.selectedId)}>
        <div class="hd-wf"><div class="hd-wf__tools">${timeline.records.length ? `<label class="hd-wf__opt"><input type="checkbox" data-trace-records>
            <span>${t('trace.run.showRecords')}</span></label>` : ''}</div>
            <div class="hd-wf__axis"><span>Node</span><div class="hd-wf__ticks">${timeline.ticks.map(tk => `<span style="left:${tk.left}">${esc(tk.label)}</span>`).join('')}</div>
                <span class="hd-wf__num">${t('trace.run.col.elapsed')}</span><span class="hd-wf__num">${t('trace.run.col.tokens')}</span></div>
            <div class="hd-wf__list">${list}</div>${skips}</div>
        <div class="hd-dt">${all.map(r => dtPaneHtml(r, timeline, workflow.workflowId)).join('')}</div></div></div>`;
}

/**
 * 상세 화면 한 벌의 markup — web_quvi trace-detail.html 의 `detail` 조각. `state` 는 `{ backHref, workflow, result, report, vocs,
 * timeline, error }` 이고, workflow 나 timeline 이 null 이면 본문 대신 `error` 한 줄이다.
 */
export function detailHtml(state) {
    const { backHref, workflow, result, report, vocs, timeline } = state;
    let html = `<div class="history__view hd-view">${headHtml(backHref, workflow, vocs || [])}`;
    if (!workflow || !timeline) {
        return html + `<div class="hd-empty">${esc(state.error || I18n.t('trace.detail.loadFailed'))}</div></div>`;
    }
    return html + `<div class="history__detail-content hd-content hd-content--tabs">${summaryHtml(workflow, workflow.profile, timeline)}${
        spawnHtml(workflow)}${failHtml(workflow, timeline)}${answerHtml(workflow, result, report, timeline)}${runHtml(workflow, timeline)}</div></div>`;
}

/** 그린 상세에 손잡이를 단다 — 화면이 다시 그려질 때마다 새 markup 에 단다. */
export function wireDetail(root) {
    const view = root.querySelector('.hd-view');
    if (!view) return;
    // 접힌 판 안의 SQL 은 펼칠 때 칠한다(renderViewers) — 답 칸의 SQL 은 처음부터 보인다.
    const answer = view.querySelector('.hd-answer');
    if (answer) colorizeSqlBlocks(answer);
    TraceTargets.init(view);
    TraceAnswer.init(view);
    RetrievalRecord.init(view);
    AssemblyRecord.init(view);
    RunRecord.init(view);
    frameCodeBoxes(view);
}

// 발화를 못 읽었을 때의 한 줄 — 없는 발화는 "기록이 없다", 거절은 quvi-data 의 사유, 그 밖은 일반 문장.
function loadError(e) {
    const said = e && e.message ? e.message : '';
    if (said.trim() === NOT_FOUND_REASON) return I18n.t('trace.detail.notFound');
    return said || I18n.t('trace.detail.loadFailed');
}

// 하위 발화는 폭포수 안에서 펼쳐진다. 하위 하나를 못 읽어도 상세는 뜬다 — 그 하위만 안 얹힌다.
async function attachChildren(timeline, workflow) {
    const children = await Promise.all(workflow.children.map(c => TraceAPI.workflow(c.workflowId).then(workflowOf, (e) => {
        console.warn('[Trace] 하위 발화를 폭포수에 얹지 못함 - child: ' + c.workflowId, e);
        return null;
    })));
    children.forEach(child => { if (child) timeline.attachSubRun(child); });
}

export const TraceDetail = {
    /** 화면이 설 때마다 주소의 발화와 back 을 읽고 다시 그린다. */
    async open() {
        const token = ++loadToken;
        const root = document.getElementById(ROOT);
        const workflowId = workflowIdOf(frameLocation.pathname);
        const backHref = backOrDefault(new URLSearchParams(frameLocation.search).get('back'), 'workflow');
        clearLazy();
        Loading.into(root);
        let workflow;
        try {
            workflow = workflowOf(await TraceAPI.workflow(workflowId));
        } catch (e) {
            if (token !== loadToken) return;
            console.warn('[Trace] workflow detail refused or failed - workflowId=' + workflowId, e);
            root.innerHTML = detailHtml({ backHref, workflow: null, error: loadError(e) });
            return;
        }
        // 결과·보고서·신고는 그 발화를 연 뒤의 읽기다 — 못 읽으면 그 자리만 빈다(신고는 chat 이 꺼진 배포에 도구가 없다).
        const result = TraceAPI.workflowResult(workflowId).then(resultOf, (e) => {
            console.warn('[Trace] 발화 결과 조회 실패 - workflowId=' + workflowId, e);
            return null;
        });
        const report = TraceAPI.workflowReport(workflowId).catch((e) => {
            console.warn('[Trace] 발화가 만든 보고서 조회 실패 - workflowId=' + workflowId, e);
            return null;
        });
        const vocs = TraceAPI.workflowVocs(workflowId).catch(() => []);
        const state = { backHref, workflow, result: await result, report: await report, vocs: await vocs, timeline: null };
        try {
            state.timeline = new TraceTimeline(workflow, state.result);
            await attachChildren(state.timeline, workflow);
        } catch (e) {
            // 발화는 읽었는데 그 뒤(폭포수 등)에서 실패하면 머리와 오류 한 줄이다 — 화면 전체가 비지 않게.
            console.error('[Trace] Error building workflow detail - workflowId=' + workflowId, e);
            state.timeline = null;
            state.error = I18n.t('trace.detail.loadFailed');
        }
        if (token !== loadToken) return;
        root.innerHTML = detailHtml(state);
        wireDetail(root);
    }
};
