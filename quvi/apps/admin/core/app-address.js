/**
 * 앱 안 주소를 콘솔 주소와 잇는다 — 호스트가 콘솔 주소에서 읽어 준 주소(host context 의 `address`, 새로고침·북마크가 남긴 자리)에서
 * 열고, 그 뒤로 주소가 바뀔 때마다(옮김·갈아 적기·뒤로·앞으로) 호스트에 알려 콘솔 주소가 따라 바뀌게 한다.
 *
 * 계약: Screens.start 보다 먼저 한 번 부른다 — start 가 이 주소의 화면을 세운다. 모르는 주소·닫힌 화면의 주소는 Screens 가 첫 화면으로
 * 갈아 적고, 그 주소도 알린다. 주소가 없으면 첫 화면이다.
 */
import { frameHistory, onFrameMove } from './frame-history.js';

export const ADDRESS_CHANGED = 'quvi/notifications/address-changed';

export function followAddress(address, notify) {
    if (typeof address === 'string' && address.charAt(0) === '/') frameHistory.replaceState(null, '', address);
    onFrameMove(function (now) {
        // 첫 화면 앞(빈 주소)은 알릴 것이 없다 — 곧 Screens 가 첫 화면을 적는다.
        if (now) notify(ADDRESS_CHANGED, { address: now });
    });
}
