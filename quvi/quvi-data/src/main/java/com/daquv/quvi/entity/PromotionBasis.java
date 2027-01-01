package com.daquv.quvi.entity;

/**
 * 이 gold 케이스가 어디서 왔나 — <b>SQL 축만</b>. 질문이 원 발화인지 재작성인지는 SQL_TEST text_store 의
 * {@code sourceUtterance} 가 따로 적는다(두 축은 직교한다).
 *
 * <p>계약: <b>등록을 부르는 코드가 정한다 — 요청 본문에서 오지 않는다.</b> 호출자가 실어 보낼 수
 * 있으면 "검수를 거쳤다" 고 자칭하는 행이 생긴다.
 *
 * <p>{@code null} 은 이 축이 생기기 전에 등록된 행이다. 출처를 모르는 것이지 저작물이 아니다.
 */
public enum PromotionBasis {

    /** 사람이 화면·엑셀·API 로 직접 저작했다. */
    AUTHORED,

    /**
     * 폐기된 Gold Digger 에이전트가 등록했다. <b>아무도 이 값을 새로 쓰지 않는다</b> —
     * 옛 배포의 행을 읽기 위해서만 산다. 지우면 그 행을 스치는 순간 enum 읽기가 터지고, NULL 로
     * 내리면 아는 출처를 모른다고 적는 것이 된다.
     */
    RETIRED_GOLD_DIGGER,

    /** 검수자가 gold 후보를 그 turn 의 SQL 그대로 승인했다. */
    REVIEW_APPROVED,

    /** 검수자가 gold 후보를 승인하면서 gold SQL 을 고쳤다. */
    REVIEW_SQL_EDITED,

    /**
     * 옛 등록이 "질문이 승인된 재작성이다" 를 SQL 축 대신 적은 값 — <b>새로 쓰지 않는다</b>. 옛 행을 읽기 위해서만
     * 남는다: 지우면 그 행의 enum 읽기가 터지고, 그 행이 SQL 을 그대로 승인했는지 보충했는지는 이미 잃어 옮길 값이 없다.
     */
    REVIEW_REWRITTEN
}
