/**
 * License 화면의 읽기 — operator tool ReadResources 의 area license 의 값 그대로({ status, id?, deployment?, expires?, note?, daysLeft? }).
 *
 * 계약: License 가 서비스를 거절하는 동안에는 서버의 관문이 이 호출에 거절 문구로 답한다 — 그 문구를 message 로 단 Error 로 reject 한다.
 */
import { bodyOf } from './sl-api.js';

export const LicenseAPI = {
    get: function () {
        return bodyOf('ReadResources', { area: 'license' }).then(function (body) {
            if (!body || !body.value) throw new Error('ReadResources license returned no value');
            return body.value;
        });
    }
};
