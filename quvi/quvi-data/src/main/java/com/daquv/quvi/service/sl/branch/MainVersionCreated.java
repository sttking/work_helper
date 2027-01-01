package com.daquv.quvi.service.sl.branch;

/**
 * {@code createVersionForUniverse} 가 main 커밋을 새로 세웠다. Universe 에 active main 이 없던 상태에서 main 을 주는
 * 길은 이것 하나다 — merge·advance·revert 는 지금의 main 에서 출발한다.
 *
 * <p>구독자는 {@code AFTER_COMMIT} 에서 받는다 — 구독자의 실패가 main 생성을 되돌리지 않게.
 */
public record MainVersionCreated(Long universeId, Long versionId) {
}
