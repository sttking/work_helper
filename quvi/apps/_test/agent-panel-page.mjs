// The Agent screen's Decision Training and Decoding Rule panels for tests — the panel's markup taken from the app's index.html, the
// globals and fake host of agent-page.mjs, and the version the panel reads. web_quvi's tests of these panels mount the panel module
// alone (not the whole Agent screen); so do these: the test imports `agent/decision-training.js` or `agent/decoding-rules.js` and
// mounts it. Messages come back as their key and arguments joined by a space (web_quvi's panel tests' `I18n.t`).
// 파일 이름이 `*.test.mjs` 가 아니라 `node --test` 가 직접 돌리지 않는다.
import fs from 'node:fs';
import { agentPage, serveAgent, serveVersion, host, settle } from './agent-page.mjs';

export { host, settle };

const INDEX = fs.readFileSync(new URL('../admin/index.html', import.meta.url), 'utf8');

export const spaced = (k, ...args) => [k, ...args].join(' ');

/** index.html 의 `<section id="…">` 하나 — 안에 선 section 을 세어 그 짝의 닫는 태그까지. */
export function panelMarkup(id) {
    const start = INDEX.indexOf('<section id="' + id + '"');
    if (start < 0) throw new Error(id + ' is not in index.html');
    const tag = /<(\/?)section\b[^>]*>/g;
    tag.lastIndex = start;
    let depth = 0;
    for (let m; (m = tag.exec(INDEX));) {
        depth += m[1] ? -1 : 1;
        if (depth === 0) return INDEX.slice(start, m.index + m[0].length);
    }
    throw new Error(id + ' is not closed in index.html');
}

/**
 * 판 하나를 `address` 에 세운다. `branch`({ versionId, branchName })를 주면 연결이 그 Branch 위에 선다 — 없으면 main(100)이다.
 * 읽기 도구는 serveAgent 의 빈 답이고, 시험이 필요한 것을 `host.tools` 에 덮는다. → { doc, alerts, confirms }
 */
export async function panelPage({ panel, address = '/admin/agent', roles, t = spaced, confirm, branch } = {}) {
    const page = await agentPage({ address, roles, t, confirm, markup: panelMarkup(panel) });
    serveAgent();
    if (branch) {
        serveVersion({ pinned: branch.versionId,
            branches: [{ versionId: branch.versionId, branchName: branch.branchName, status: 'ACTIVE', baseVersionId: 100 }] });
    }
    return page;
}

/** 쓰는 도구인가 — 앱의 쓰기는 편집 도구(Edit*·Add*·Delete*·Create*)다. 읽기는 List*·Get*·Read* 다. */
export const isWrite = name => /^(Edit|Add|Delete|Create)/.test(name);
