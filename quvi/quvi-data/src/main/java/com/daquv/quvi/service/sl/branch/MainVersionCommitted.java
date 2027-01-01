package com.daquv.quvi.service.sl.branch;

/**
 * Branch 내용이 반영된 새 main commit 이 만들어졌다. 커밋 <b>이후</b> 카탈로그를 재료로 쓰는
 * 후속 계산(retrieval 가중치 재탐색 등)의 트리거.
 *
 * <p>구독자는 반드시 {@code AFTER_COMMIT} 에서 받아야 한다 — merge 는 통짜 트랜잭션이고
 * 후속 계산은 새 main 의 카탈로그를 DB 에서 다시 읽는다. 트랜잭션 안에서 받으면 아직 커밋되지
 * 않은 상태를 읽거나 무거운 계산이 merge 트랜잭션을 붙잡는다.
 *
 * <p>revert 는 이 이벤트를 내지 않는다 — 과거 시점으로 되돌리는 연산이라 그 시점의 가중치도
 * 함께 복원되며, 되돌린 직후 다시 튜닝하면 되돌린 의미가 사라진다.
 *
 * @param previousMainVersionId 이 merge 가 은퇴시킨 main. 그 data 는 남아 있어 merge 전후를 견줄 수 있다
 * @param reason 커밋 메시지. 운영자에게 "무엇 때문에 이 계산이 돌았나" 를 보여주는 용도.
 */
public record MainVersionCommitted(Long newMainVersionId, Long previousMainVersionId, String reason) {
}
