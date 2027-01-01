/**
 * 지금 어느 version 위에서 보는가 — web_quvi operations/code-mapping-form.js 의 resolveScope·versionQs·moveScope 와 같은 이름·같은 꼴.
 * web_quvi 는 운영자 채널 포인터를 읽었고, 앱은 version 줄이 읽은 지금 Branch 다(version/version-bar.js). 도구는 연결이 선 Version 을
 * 읽고 쓰므로 `versionId` 는 주소에 실어도 받기만 한다.
 */
import { VersionBar } from '../version/version-bar.js';

export async function resolveScope() {
    const active = (await VersionBar.load()) || {};
    // readVersionId 는 main 위에서도 그 main 을 가리킨다.
    return {
        versionId: active.isMain ? null : (active.versionId == null ? null : active.versionId),
        branchName: active.isMain ? null : active.branchName || null,
        readVersionId: active.versionId == null ? null : active.versionId
    };
}

export function versionQs(scope, prefix = '?') {
    return scope.versionId ? prefix + 'versionId=' + encodeURIComponent(scope.versionId) : '';
}

/** main 위의 쓰기가 판 Branch 로 scope 를 옮긴다 — 그 뒤 읽기·쓰기는 그 Branch 의 것이다. 판 Branch 의 versionId 는 모를 수 있다. */
export function moveScope(scope, branch) {
    if (branch.versionId != null) scope.versionId = branch.versionId;
    scope.branchName = branch.branchName;
    if (branch.versionId != null) scope.readVersionId = branch.versionId;
    scope.forked = true;
}
