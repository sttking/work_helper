package com.daquv.quvi.service.universe.teardown;

import com.daquv.quvi.dto.universe.UniverseDeletionSummary;

import java.util.List;

/**
 * Universe 해체의 한 단계 — 한 도메인이 그 Universe 에 쌓은 것을 세고 지운다. 단계의 순서와 트랜잭션은
 * {@code UniverseDeletionService} 가 쥐고, 지우는 대상과 그 안의 순서는 단계가 쥔다.
 */
public interface UniverseTeardownStep {

    /** 이 단계가 지우는 종류마다 수를 싣는다 — 싣지 않은 종류는 확인 화면에 0 으로 보여 운영자가 모르는 채 사라진다. */
    void count(Long universeId, UniverseDeletionSummary.UniverseDeletionSummaryBuilder summary);

    /**
     * 커밋 단위로 나눈 삭제. 앞 단계가 전부 커밋된 뒤에 불리고, 단위마다 제 트랜잭션에서 차례로 돈다. 각 단위는 멱등이어야
     * 한다 — 끊긴 해체는 처음부터 다시 불려 남은 데부터 지운다.
     */
    List<Runnable> deletions(Long universeId);
}
