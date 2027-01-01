/**
 * 연동 가이드 — 화면의 `<template id="…Template">`(shared/fragments/integration-guide.html)을 textModal 에 복제해 띄운다.
 * `data-guide-fill` 칸은 그 화면의 스크립트가 이미 읽은 응답에서 넘긴 이 배포의 값으로, 열 때마다 채운다.
 *
 * web_quvi operations/integration-guide.js 의 사본. 다른 것은 둘이다.
 *  - 문장: web_quvi 는 서버가 template 을 채웠고, 앱은 복제한 뒤 채운다 — template 안은 문서의 번역(translate)이 닿지 않는다.
 *    `data-i18n-html` 은 번역 파일의 신뢰된 markup(`<code>`·`<b>`)을 담은 문장이다(web_quvi 의 `th:utext`).
 *  - [인쇄]: 앱 frame 은 인쇄 창을 열 수 없어(sandbox) 단추가 없다.
 */
import { textModal, esc } from '../shared/ops-common.js';
import { translate } from '../shared/i18n.js';

/** template id → { 칸 이름 → 값 }. 화면이 응답을 읽기 전에 열면 비어 있다. */
const values = new Map();

/** 단추와 template 을 잇는다. 둘 중 하나라도 없으면(권한으로 빠진 자리) 아무 일도 하지 않는다. */
export function bindGuide(templateId, openButtonId) {
    const template = document.getElementById(templateId);
    const opener = document.getElementById(openButtonId);
    if (!template || !opener) return;
    opener.addEventListener('click', () => open(template));
}

/**
 * 칸의 값 — 문자열은 code 하나, 배열은 항목마다 code. `state` 는 `[{ on, text }]`(text 는 이미 번역된 글).
 * 값이 없으면(못 읽음) 그렇다고 적는다 — 빈 칸은 "값이 비어 있다" 로 읽혀 그대로 IdP 에 옮겨 적힌다.
 */
export function setGuideValues(templateId, next) {
    values.set(templateId, { ...(values.get(templateId) || {}), ...next });
}

function open(template) {
    const content = template.content.firstElementChild.cloneNode(true);
    translate(content);
    content.querySelectorAll('[data-i18n-html]').forEach(node => { node.innerHTML = I18n.t(node.getAttribute('data-i18n-html')); });
    fill(content, values.get(template.id) || {});
    textModal({
        title: I18n.t(template.dataset.guideTitle),
        sections: [{ html: content.outerHTML }]
    });
    const overlay = overlayOf(template.id);
    // 목차는 창 안에서만 움직인다 — 주소의 #조각을 바꾸면 화면의 다른 상태(?tab 등)와 섞인다.
    overlay?.querySelectorAll('[data-guide-toc]').forEach(a => a.addEventListener('click', e => {
        e.preventDefault();
        overlay.querySelector(a.getAttribute('href'))?.scrollIntoView({ behavior: 'smooth', block: 'start' });
    }));
}

// textModal 은 창을 body 끝에 붙인다 — 그 가이드의 첫 section id 로 방금 연 창을 찾는다.
function overlayOf(templateId) {
    const firstId = document.getElementById(templateId)?.content.querySelector('section[id]')?.id;
    return firstId ? document.getElementById(firstId)?.closest('.modal') : null;
}

function fill(content, vals) {
    content.querySelectorAll('[data-guide-fill]').forEach(slot => {
        const name = slot.getAttribute('data-guide-fill');
        const value = vals[name];
        if (name === 'state') {
            slot.innerHTML = Array.isArray(value) && value.length
                ? value.map(r => `<span class="status-badge ${r.on ? 'status-badge--success' : 'status-badge--neutral'}">${
                    esc(I18n.t(r.on ? 'integration_guide.state.on' : 'integration_guide.state.off'))}</span><span>${esc(r.text)}</span>`).join('')
                : esc(I18n.t('integration_guide.unknown'));
            return;
        }
        const list = Array.isArray(value) ? value : (value ? [value] : []);
        slot.innerHTML = list.length
            ? list.map(v => `<code>${esc(v)}</code>`).join(' ')
            : esc(I18n.t('integration_guide.unknown'));
    });
}
