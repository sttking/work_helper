package com.daquv.quvi.dto.savedsql;

import java.time.LocalDateTime;

/**
 * 저장 SQL 1건. {@code sql} 은 <b>셰이핑 전 본문</b>이다 — 실행 시점에 그때의 권한
 * 규칙으로 셰이핑된다. 공유물도 마찬가지라, 남이 저장한 것을 열어도 보이는 행은 여는 사람의 것이다.
 *
 * <p>{@code universeSourceId} 는 이 SQL 이 돌 소스의 binding. 화면이 항목을 열 때 소스 선택을 여기로
 * 맞춘다 — 안 그러면 목록에서 고른 SQL 과 옆의 테이블 목록이 서로 다른 DB 를 가리킨다.
 *
 * <p>{@code shared} 는 Universe 전체에 열려 있는가, {@code mine} 은 내가 소유자인가. 둘은 독립이다 —
 * 내가 공유한 것은 둘 다 참이고, 남이 공유한 것은 {@code shared} 만 참이다. {@code ownerName} 은
 * 남의 공유물일 때만 채워진다(내 것에 내 이름을 붙이면 목록이 전부 내 이름으로 덮인다).
 */
public record SavedSqlResponse(Long id, String title, String sql, Long universeSourceId,
        boolean shared, boolean mine, String ownerName,
        LocalDateTime createdAt, LocalDateTime updatedAt) {
}
