/**
 * Version 화면 — 탭 하나가 화면을 다 쓰는 목록(Main History · Pull Requests · Branches). web_quvi version/versions.js 의 사본:
 * 그리기·주소·행 조작은 VersionPanel 이 들고, 여기서는 화면 머리의 단추만 잇는다. 앱 안 화면이라 설 때마다 그때의 주소를 다시 읽는다.
 */
import { VersionPanel } from './version-panel.js';
import { canEditSl } from '../core/roles.js';

var mounted = false;

export const Versions = {
    mount: function () {
        var newBtn = document.getElementById('vpNewBranchBtn');
        // Branch 를 세우는 것은 Editor 의 일이다 — web_quvi 는 그 밖의 사람에게 단추를 그리지 않았다.
        if (newBtn) newBtn.hidden = !canEditSl();
        if (newBtn) {
            newBtn.addEventListener('click', function () { VersionPanel.createBranch(null); });
        }
    },

    /** 화면이 설 때마다 — 처음에는 VersionPanel 을 세우고, 그 뒤에는 지금 주소로 다시 읽어 그린다. */
    open: function () {
        VersionPanel.showAutoCloseState(null);
        if (!mounted) {
            mounted = true;
            return VersionPanel.init(null, null);
        }
        return VersionPanel.reopen(null);
    },

    pop: function () {
        return VersionPanel.pop();
    }
};
