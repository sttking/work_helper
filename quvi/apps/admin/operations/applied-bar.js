/**
 * Resources 화면들의 맨 위 줄 — 그 설정은 Branch 를 거치지 않으므로 version 줄(version/version-bar.js) 대신 서서, 저장하면 바로 적용된다고
 * 말한다. web_quvi 에는 없다(거기서는 모든 화면에 version 줄이 섰다).
 *
 * 승인을 켠 배포의 MCP Server 는 저장이 요청일 뿐이라 바로 적용되지 않는다 — 그 화면만 목록과 함께 온 답({@link AppliedBar.approval})으로
 * 문장을 고르고, 답이 오기 전에는 어느 쪽도 말하지 않는다.
 */
import { MENU } from '../registry.js';
import { groupAt } from '../core/admin-menu.js';
import { el } from '../shared/ops-common.js';

const HISTORY = '/admin/resources-versions';
const MCP_SERVERS = '/admin/mcp-servers';

let here = '';
let approvalRequired = null;

function paint() {
    const asks = here === MCP_SERVERS || here.startsWith(MCP_SERVERS + '/');
    const lead = el('appliedBarLead');
    lead.hidden = asks && approvalRequired === null;
    lead.textContent = I18n.t(asks && approvalRequired ? 'resources.appliedBar.onApproval' : 'resources.appliedBar.onSave');
    // 바꾼 기록 화면에서는 자기에게 가는 링크다.
    el('appliedBarHistory').hidden = here === HISTORY;
}

export const AppliedBar = {
    /** 화면이 설 때마다 그 주소로 부른다 — 두 줄 가운데 하나만 세운다. */
    show: function (path) {
        const resources = groupAt(MENU, path) === 'resources';
        here = path;
        el('versionBar').hidden = resources;
        el('appliedBar').hidden = !resources;
        if (resources) paint();
    },
    /** MCP Server 의 변경이 승인을 거치는 배포인가. */
    approval: function (required) {
        approvalRequired = !!required;
        if (el('appliedBar')) paint();
    }
};
