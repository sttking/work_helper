/**
 * quvi-data 가 보낸 시각을 순간으로 읽는 유일한 규칙 — 운영 화면·chat 화면·TimeText 가 모두 이것으로 읽는다. 이 규칙을 고칠 곳은 여기 하나다.
 * 모든 셸이 i18n 조각에서 TimeText 보다 먼저 싣고, ES 모듈은 이 파일을 import 한 뒤 `globalThis.QuviServerTime` 으로 꺼낸다.
 */
(function () {
    'use strict';

    // offset 을 단 값은 그대로, offset 이 없으면 KST 벽시계로 읽는다. quvi-data 는 zone 없는 벽시계(KST)를 보내기도 한다.
    function instantOf(v) {
        return new Date(/[zZ]$|[+-]\d{2}:?\d{2}$/.test(String(v)) ? v : String(v).replace(' ', 'T') + '+09:00');
    }

    // 서버 시계의 IANA 이름 — TimeText 의 zone 에 주면 Trace 와 같은 시계로 적는다.
    globalThis.QuviServerTime = { instantOf: instantOf, zone: 'Asia/Seoul' };
})();
