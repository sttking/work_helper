package com.daquv.quviagent.relay;

import java.util.Map;

/** 사람이 화면에서 고른 조회 목적을 그 사람의 호출에 싣는 곳 — 서버가 인자로 받겠다고 밝힌 도구에만 쓰인다. */
@FunctionalInterface
public interface PurposeCarrier {

    /** 아무것도 싣지 않는다. */
    PurposeCarrier NONE = person -> null;

    /**
     * 이 사람이 들고 있는 목적을 {@code code}·{@code reason} 인자로, 없으면 null. 계약: 부를 때마다 한 호출분을 가져간다 — 조회마다
     * 고르는 목적은 가져가면 버린다.
     */
    Map<String, Object> take(String person);
}
