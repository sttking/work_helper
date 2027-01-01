package com.daquv.quvi.entity;

public enum LayerVersionStatus {
    ACTIVE,
    MERGED,
    CLOSED,
    PR_OPEN,
    /**
     * Eval Run 이 돌기 시작한 때의 Branch 를 통째로 복사해 둔 읽기 전용 version. Branch 는 제자리에서 고쳐져 run 시점의
     * 설정이 남지 않으므로, 두 run 사이 설정 변경은 이 복사본 둘의 diff 로 본다. 목록·merge·PR 의 어느 길에도 서지 않는다.
     */
    SNAPSHOT
}
