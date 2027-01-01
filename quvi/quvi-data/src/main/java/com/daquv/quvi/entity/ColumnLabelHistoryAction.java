package com.daquv.quvi.entity;

/** Column Label 한 행을 바꾼 일의 갈래. 앞의 둘은 저장된 옛 줄에만 있고 새로 쓰지 않는다 — 나머지는 사람이 한다. */
public enum ColumnLabelHistoryAction {
    /** PENDING 으로 적립했거나 PENDING 행의 문구를 새로 지었다. */
    GENERATED,
    AUTO_FROZEN,
    CREATED,
    EDITED,
    APPROVED,
    REJECTED,
    DEACTIVATED,
    /** 운영자가 agent 에게 시켜 그 column 의 label 을 자기 값으로 정했다. */
    PINNED
}
