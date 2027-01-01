package com.daquv.quvi.entity;

/**
 * Data Endpoint 를 누가 부를 수 있나 — 보고서의 공유 범위와 같은 이름이다. 셋 다 부르기와 목록만 넓히고, 고치기·지우기·쓰기 승인은
 * 소유자의 것으로 남는다.
 */
public enum DataEndpointVisibility {
    /** 소유자 한 사람. 저장값은 null 이다. */
    PERSONAL,
    /** 소유자가 지정한 같은 Universe 의 계정. */
    USERS,
    /** 그 Universe 에 선 사람 전부 — 운영자(Universe Admin·System Admin)가 자기 것만 연다. */
    UNIVERSE
}
