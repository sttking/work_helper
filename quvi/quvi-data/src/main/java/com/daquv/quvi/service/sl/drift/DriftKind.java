package com.daquv.quvi.service.sl.drift;

/** Drift Watch 가 다는 표시의 종류. */
public enum DriftKind {
    /** Semantic Table 의 table 이 DB 목록에 없다. */
    TABLE_GONE,
    /** INCLUDED·EXCLUDED Semantic Column 의 column 이 그 table 의 DB column 에 없다. */
    COLUMN_GONE,
    /** import 가 기록한 source comment 와 DB 의 지금 comment 가 다르다 — Semantic Table(table comment) 또는 Semantic Column(column comment). */
    COMMENT_CHANGED;

    /** 한 번 안 보인 것은 다음 읽기까지 접어 둔다 — 권한이 잠깐 걷힌 밤 하나가 목록을 채우지 않게. */
    boolean needsSecondRead() {
        return this != COMMENT_CHANGED;
    }
}
