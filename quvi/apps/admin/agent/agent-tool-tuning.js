/**
 * Tool Tuning 편집 모달 — tool 설명과 응답 규칙을 한 번에 고쳐 통째로 저장한다.
 *
 * 값의 유효성은 quvi-data 가 판정한다. 여기서 막는 것은 빈 값·id 형식·중복·SUCCESS+REPLACE 뿐이다.
 * formModal 로 못 그리는 이유: 설명은 tool 을 고를 때마다 제품 소유 설명이 바뀌고, 규칙은 줄을 더하고 빼는 표다.
 */
import { esc, trapTab, infoTip, confirmDiscard } from '../shared/ops-common.js';

const ID_PATTERN = /^[A-Za-z0-9_-]{1,40}$/;
const SUCCESS = 'SUCCESS';
const COMMON_CODES = [SUCCESS, 'PRECONDITION_NOT_MET', 'SQL_EXECUTION_ERROR', 'INVALID_ARGUMENT', 'MISSING_ARGUMENT',
    'NOT_PERMITTED', 'REPEATED_CALL', 'INTERNAL_ERROR'];

const isSuccess = code => String(code || '').trim().toUpperCase() === SUCCESS;
const sameName = (a, b) => String(a).toLowerCase() === String(b).toLowerCase();

function fromWire(current) {
    const descriptions = Object.entries((current && current.descriptions) || {}).map(([tool, text]) => ({ tool, text: text || '' }));
    const rules = ((current && current.responses) || []).map(r => ({
        id: r.id || '', tool: r.tool || '', code: r.code || '', contains: r.contains || '',
        mode: r.mode || 'REPLACE', text: r.text || ''
    }));
    return { descriptions, rules };
}

function toWire(draft) {
    const descriptions = {};
    draft.descriptions.forEach(d => { descriptions[d.tool] = d.text; });
    const responses = draft.rules.map(r => {
        const code = r.code.trim().toUpperCase();
        const ok = isSuccess(code);
        return { id: r.id.trim(), tool: r.tool, code, contains: ok || r.contains === '' ? null : r.contains,
            mode: ok ? 'APPEND' : r.mode, text: r.text };
    });
    return { descriptions, responses };
}

/** 가볍게만 잰다 — 첫 문제의 문장을 돌려주고, 없으면 null. */
function firstProblem(draft) {
    for (const d of draft.descriptions) {
        if (d.text.trim() === '') return I18n.t('agent.tuning.error.descEmpty', d.tool);
    }
    const seen = new Set();
    for (let i = 0; i < draft.rules.length; i++) {
        const r = draft.rules[i];
        const n = i + 1;
        const id = r.id.trim();
        if (!ID_PATTERN.test(id)) return I18n.t('agent.tuning.error.idFormat', n);
        if (seen.has(id)) return I18n.t('agent.tuning.error.idDup', id);
        seen.add(id);
        if (r.tool === '') return I18n.t('agent.tuning.error.toolEmpty', id);
        if (r.code.trim() === '') return I18n.t('agent.tuning.error.codeEmpty', id);
        if (r.text.trim() === '') return I18n.t('agent.tuning.error.textEmpty', id);
        if (isSuccess(r.code) && r.mode === 'REPLACE') return I18n.t('agent.tuning.error.successReplace', id);
    }
    return null;
}

/**
 * @param tools   Agent 화면의 tool 목록(`toolName`·`description`)
 * @param current 서버가 준 `{descriptions, responses}`
 * @param save    `async (data)` — 던지면 사유를 모달 안에 띄우고 친 값을 든 채 남는다. `notified` 가 붙은 오류(Branch 대화상자를
 *                닫은 쓰기)는 경고가 이미 떴으니 사유 없이 남는다.
 * @returns       저장했으면 true, 닫기만 했으면 false
 */
export function editToolTuning({ title, tools, current, save }) {
    return new Promise(resolve => {
        const restoreTo = document.activeElement;
        const draft = fromWire(current);
        const productOf = name => {
            const row = tools.find(t => sameName(t.toolName, name));
            return row ? (row.description || '') : '';
        };
        // 목록에 없는 저장값도 고른 채로 둔다 — 자리표시가 골리면 되읽을 때 r.tool 이 '' 로 지워진다. 유효한지는 quvi-data 가 판정한다.
        const toolOptions = (chosen, placeholder) => {
            const listed = tools.some(t => sameName(t.toolName, chosen));
            return `<option value="">${esc(placeholder)}</option>${
                chosen && !listed ? `<option value="${esc(chosen)}" selected>${esc(chosen)}</option>` : ''}${
                tools.map(t => `<option value="${esc(t.toolName)}"${sameName(t.toolName, chosen) ? ' selected' : ''}>${esc(t.toolName)}</option>`).join('')}`;
        };

        const overlay = document.createElement('div');
        overlay.className = 'modal modal--scroll';
        overlay.innerHTML = `
          <div class="modal__container modal__container--xl" role="dialog" aria-modal="true" aria-label="${esc(title)}">
            <div class="modal__header modal__header--bar">
              <h2 class="modal__title">${esc(title)}</h2>
              <button type="button" class="modal__close" data-act="cancel" aria-label="${esc(I18n.t('ops.close'))}">&times;</button>
            </div>
            <div class="modal__body">
              <div class="alert alert--info alert--compact"><div class="alert__content"><p class="alert__message">${esc(I18n.t('agent.tuning.notice'))}</p></div></div>
              <div data-sections></div>
              <p data-problem hidden></p>
            </div>
            <div class="modal__footer">
              <div class="modal__footer-right">
                <button type="button" class="button button--sm button--dark" data-act="cancel">${esc(I18n.t('ops.cancel'))}</button>
                <button type="button" class="button button--sm button--primary" data-act="submit">${esc(I18n.t('ops.save'))}</button>
              </div>
            </div>
          </div>`;
        const sections = overlay.querySelector('[data-sections]');
        const problem = overlay.querySelector('[data-problem]');
        const datalist = `<datalist id="plTuningCodes">${COMMON_CODES.map(c => `<option value="${esc(c)}"></option>`).join('')}</datalist>`;

        /** 화면의 입력을 draft 로 되읽는다 — 다시 그리기 전과 저장 전에 부른다. */
        const read = () => {
            sections.querySelectorAll('[data-desc]').forEach(box => {
                draft.descriptions[Number(box.getAttribute('data-desc'))].text = box.querySelector('[data-desc-text]').value;
            });
            sections.querySelectorAll('[data-rule]').forEach(box => {
                const r = draft.rules[Number(box.getAttribute('data-rule'))];
                box.querySelectorAll('[data-f]').forEach(input => { r[input.getAttribute('data-f')] = input.value; });
            });
        };

        const descMarkup = (d, i) => `<div class="pl-tt-item" data-desc="${i}">
            <div class="pl-tt-item__head"><strong>${esc(d.tool)}</strong>
              <button type="button" class="button button--xs button--ghost" data-remove-desc="${i}">${esc(I18n.t('agent.tuning.remove'))}</button></div>
            <details class="pl-tt-product"><summary>${esc(I18n.t('agent.tuning.desc.product'))}</summary>
              <pre class="code-preview code-preview--block">${esc(productOf(d.tool))}</pre></details>
            <label class="form__label" for="plTtDesc${i}">${esc(I18n.t('agent.tuning.desc.text'))}</label>
            <textarea class="form__textarea" id="plTtDesc${i}" rows="6" data-desc-text>${esc(d.text)}</textarea>
          </div>`;

        const ruleMarkup = (r, i) => {
            const ok = isSuccess(r.code);
            const mode = ok ? 'APPEND' : r.mode;
            return `<div class="pl-tt-item" data-rule="${i}">
            <div class="pl-tt-grid">
              <div><label class="form__label">${esc(I18n.t('agent.tuning.col.id'))}</label>
                <input type="text" class="settings-input" data-f="id" value="${esc(r.id)}" maxlength="40"></div>
              <div><label class="form__label">${esc(I18n.t('agent.tuning.col.tool'))}</label>
                <select class="settings-input" data-f="tool">${toolOptions(r.tool, I18n.t('agent.tuning.pick'))}</select></div>
              <div><label class="form__label">${esc(I18n.t('agent.tuning.col.code'))}</label>
                <input type="text" class="settings-input" data-f="code" list="plTuningCodes" value="${esc(r.code)}" autocomplete="off"></div>
              <div><label class="form__label">${esc(I18n.t('agent.tuning.col.contains'))}</label>
                <input type="text" class="settings-input" data-f="contains" value="${esc(r.contains)}"
                  placeholder="${esc(I18n.t('agent.tuning.contains.placeholder'))}"${ok ? ' disabled' : ''}></div>
              <div><label class="form__label">${esc(I18n.t('agent.tuning.col.mode'))}</label>
                <select class="settings-input" data-f="mode">
                  <option value="REPLACE"${mode === 'REPLACE' ? ' selected' : ''}${ok ? ' disabled' : ''}>${esc(I18n.t('agent.tuning.mode.replace'))}</option>
                  <option value="APPEND"${mode === 'APPEND' ? ' selected' : ''}>${esc(I18n.t('agent.tuning.mode.append'))}</option>
                </select></div>
            </div>
            <label class="form__label">${esc(I18n.t('agent.tuning.col.text'))}</label>
            <textarea class="form__textarea" rows="3" data-f="text">${esc(r.text)}</textarea>
            <div class="pl-tt-item__foot"><button type="button" class="button button--xs button--ghost" data-remove-rule="${i}">${esc(I18n.t('agent.tuning.remove'))}</button></div>
          </div>`;
        };

        const render = () => {
            const free = tools.filter(t => !draft.descriptions.some(d => sameName(d.tool, t.toolName)));
            sections.innerHTML = `
              <section class="pl-tt-section">
                <div class="info-tip-head"><h3 class="settings-title">${esc(I18n.t('agent.tuning.desc.title'))}</h3>${infoTip(I18n.t('agent.tuning.desc.hint'))}</div>
                ${draft.descriptions.length ? draft.descriptions.map(descMarkup).join('')
                    : `<p class="settings-hint">${esc(I18n.t('agent.tuning.desc.empty'))}</p>`}
                <div class="pl-tt-add">
                  <select class="settings-input" data-pick-desc aria-label="${esc(I18n.t('agent.tuning.desc.pick'))}">${
                    free.length ? '<option value="">' + esc(I18n.t('agent.tuning.pick')) + '</option>'
                        + free.map(t => `<option value="${esc(t.toolName)}">${esc(t.toolName)}</option>`).join('')
                        : '<option value="">' + esc(I18n.t('agent.tuning.desc.allTuned')) + '</option>'}</select>
                  <button type="button" class="button button--xs button--dark" data-add-desc${free.length ? '' : ' disabled'}>${esc(I18n.t('agent.tuning.desc.add'))}</button>
                </div>
                <p class="form__error pl-tt-add__error" id="plTtPickDescError" data-pick-desc-error hidden>${esc(I18n.t('agent.tuning.desc.pickFirst'))}</p>
              </section>
              <section class="pl-tt-section">
                <div class="info-tip-head"><h3 class="settings-title">${esc(I18n.t('agent.tuning.rules.title'))}</h3>${infoTip(I18n.t('agent.tuning.rules.hint'))}</div>
                ${draft.rules.length ? draft.rules.map(ruleMarkup).join('')
                    : `<p class="settings-hint">${esc(I18n.t('agent.tuning.rules.empty'))}</p>`}
                <div class="pl-tt-add"><button type="button" class="button button--xs button--dark" data-add-rule>${esc(I18n.t('agent.tuning.rules.add'))}</button></div>
              </section>${datalist}`;
        };

        const close = saved => {
            overlay.remove();
            if (restoreTo && document.contains(restoreTo)) restoreTo.focus();
            resolve(saved);
        };

        let busy = false;
        let initial = null;
        const snapshot = () => { read(); return JSON.stringify(draft); };
        const dismiss = async () => {
            if (busy) return;
            if (initial !== null && snapshot() !== initial) {
                busy = true;
                try {
                    if (!await confirmDiscard()) return;
                } finally {
                    busy = false;
                }
            }
            close(false);
        };
        const showProblem = text => {
            problem.textContent = text;
            problem.className = 'alert alert--compact alert--error';
            problem.hidden = false;
        };
        const submit = async () => {
            if (busy) return;
            read();
            const found = firstProblem(draft);
            problem.hidden = true;
            if (found !== null) return showProblem(found);
            busy = true;
            Loading.button(overlay.querySelector('[data-act="submit"]'), true);
            try {
                await save(toWire(draft));
                close(true);
            } catch (e) {
                if (!(e && e.notified)) showProblem(I18n.t('agent.tuning.saveFailed') + ': ' + (e && e.message ? e.message : e));
            } finally {
                busy = false;
                Loading.button(overlay.querySelector('[data-act="submit"]'), false);
            }
        };

        const nextRuleId = () => {
            const taken = new Set(draft.rules.map(r => r.id.trim()));
            let n = draft.rules.length + 1;
            while (taken.has('r' + n)) n++;
            return 'r' + n;
        };

        overlay.addEventListener('click', ev => {
            const t = ev.target.closest ? ev.target.closest('button') : null;
            if (!t) return;
            const act = t.getAttribute('data-act');
            if (act === 'cancel') return dismiss();
            if (act === 'submit') return submit();
            read();
            if (t.hasAttribute('data-add-desc')) {
                const picker = sections.querySelector('[data-pick-desc]');
                const pick = picker.value;
                // 꺼 두지 않는다 — 꺼진 단추는 왜 못 누르는지 말하지 못한다. 눌리면 tool 칸 아래에 먼저 고르라고 말하고 그 칸으로 간다.
                if (!pick) {
                    sections.querySelector('[data-pick-desc-error]').hidden = false;
                    picker.setAttribute('aria-invalid', 'true');
                    picker.setAttribute('aria-describedby', 'plTtPickDescError');
                    picker.focus();
                    return;
                }
                draft.descriptions.push({ tool: pick, text: productOf(pick) });
                render();
                const boxes = sections.querySelectorAll('[data-desc-text]');
                boxes[boxes.length - 1].focus();
            } else if (t.hasAttribute('data-remove-desc')) {
                draft.descriptions.splice(Number(t.getAttribute('data-remove-desc')), 1);
                render();
            } else if (t.hasAttribute('data-add-rule')) {
                draft.rules.push({ id: nextRuleId(), tool: '', code: '', contains: '', mode: 'REPLACE', text: '' });
                render();
                const ids = sections.querySelectorAll('[data-rule] [data-f="id"]');
                ids[ids.length - 1].focus();
            } else if (t.hasAttribute('data-remove-rule')) {
                draft.rules.splice(Number(t.getAttribute('data-remove-rule')), 1);
                render();
            }
        });
        // SUCCESS 는 APPEND 만 된다 — code 를 확정하는 즉시 그 줄의 mode·contains 를 맞춘다(다시 그리면 치던 초점이 날아간다).
        overlay.addEventListener('change', ev => {
            if (ev.target.hasAttribute('data-pick-desc')) {
                sections.querySelector('[data-pick-desc-error]').hidden = true;
                ev.target.removeAttribute('aria-invalid');
                return;
            }
            if (ev.target.getAttribute('data-f') !== 'code') return;
            const box = ev.target.closest('[data-rule]');
            const ok = isSuccess(ev.target.value);
            const mode = box.querySelector('[data-f="mode"]');
            if (ok) mode.value = 'APPEND';
            mode.querySelector('option[value="REPLACE"]').disabled = ok;
            box.querySelector('[data-f="contains"]').disabled = ok;
        });
        overlay.addEventListener('keydown', ev => {
            if (ev.key === 'Escape') {
                ev.preventDefault();
                return dismiss();
            }
            if (ev.key === 'Tab') trapTab(overlay, ev);
        });

        render();
        document.body.appendChild(overlay);
        overlay.querySelector('[data-pick-desc]').focus();
        // 그린 뒤 화면에서 되읽어 잰다 — 대소문자만 다른 tool 이름·SUCCESS 의 REPLACE 처럼 화면이 고쳐 보이는 값은 사람이 바꾼 것이 아니다.
        initial = snapshot();
    });
}
