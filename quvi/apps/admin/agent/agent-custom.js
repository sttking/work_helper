/**
 * custom context 조각 — web_quvi operations/agent-custom.js 가운데 Node 카드가 쓰는 것만. 폼·실릴 자리 고르기·개인 custom context
 * 화면은 Custom Context 탭의 것이고 그 탭은 quring 의 Memory·Skill 화면으로 옮겨 갔다.
 */
import { esc } from '../shared/ops-common.js';

// Universe 소유로 sqlAgent 에 싣는 것은 Semantic Context 다 — 쓰는 창구는 Semantic Layer 화면 하나라 Agent 화면에서는 읽기만 한다.
export const SQL_AGENT = 'SQL_AGENT';

export function kindPill(kind) {
    return kind === 'SKILL'
        ? `<span class="pill pill--indigo">${esc(I18n.t('agent.kind.skill'))}</span>`
        : `<span class="pill pill--blue">${esc(I18n.t('agent.kind.memory'))}</span>`;
}
