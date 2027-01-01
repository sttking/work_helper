package com.daquv.quvi.service.sl.branch;

/**
 * revert 가 앞선 main 커밋의 내용으로 새 main 을 세웠다 — 그 커밋이 만들어진 릴리스의 표준 context 도 함께 되돌아온다.
 *
 * <p>구독자는 {@code AFTER_COMMIT} 에서 받는다 — 구독자의 실패가 revert 를 되돌리지 않게.
 *
 * @param previousMainVersionId 이 revert 가 은퇴시킨 main. 그 data 는 남아 있어 revert 전후를 견줄 수 있다
 */
public record MainReverted(Long universeId, Long versionId, Long previousMainVersionId) {
}
