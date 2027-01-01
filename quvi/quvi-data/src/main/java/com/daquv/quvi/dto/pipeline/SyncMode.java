package com.daquv.quvi.dto.pipeline;

public enum SyncMode {
    FULL_REFRESH_OVERWRITE, FULL_REFRESH_APPEND, INCREMENTAL_APPEND, INCREMENTAL_DEDUP, HISTORY;

    public boolean incremental() {
        return this == INCREMENTAL_APPEND || this == INCREMENTAL_DEDUP;
    }

    /** cursor 를 저장하고 옮기는 Sync Mode 인가 — history 는 cursor 칸이 있을 때만. */
    public boolean keepsCursor(boolean hasCursorColumn) {
        return incremental() || this == HISTORY && hasCursorColumn;
    }

    /** 같은 key 의 레코드 중 하나만 남기는가. */
    public boolean keyed() {
        return this == INCREMENTAL_DEDUP || this == HISTORY;
    }
}
