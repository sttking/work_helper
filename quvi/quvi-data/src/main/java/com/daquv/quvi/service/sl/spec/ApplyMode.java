package com.daquv.quvi.service.sl.spec;

import com.daquv.quvi.service.sl.branch.SlMergeCheckService;

/**
 * diff 를 어느 방향으로 쓰는가 — 부분 적용의 의존 확장 규칙이 갈린다
 * ({@code SlMergeCheckService.expandWithDependencies}). 적용 자체(필드 쓰기)는 두 방향이 같다.
 */
public enum ApplyMode {

    /** merge / rebase 의 전진 적용. */
    MERGE,

    /**
     * branch 변경 되돌리기(discard). 역방향 diff 위에서 돌아 같은 {@code ADDED TABLE} 이 "semantic table 삭제의
     * 취소"를 뜻하므로, 그 semantic table 의 자식도 함께 끌어온다.
     */
    RESTORE
}
