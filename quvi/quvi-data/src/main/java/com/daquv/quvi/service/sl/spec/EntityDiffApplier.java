package com.daquv.quvi.service.sl.spec;

import com.daquv.quvi.dto.sl.SlDiffResult.DiffEntry;

/**
 * 단일 엔티티 카테고리의 DiffEntry 를 대상 version 에 반영.
 *
 * <p>{@code switch(category)} 한 덩어리 대신 카테고리별 구현으로 쪼갠 이유는 등록 누락을
 * 기계적으로 잡기 위해서다 — 등록은 {@code SlVersionDiffApplyService} 의 registry 가 하고,
 * 빠진 카테고리는 그쪽 완전성 테스트가 잡는다.
 */
@FunctionalInterface
public interface EntityDiffApplier {
    /**
     * @param targetVersionId  적용 대상 version (예: merge 시 새 main commit)
     * @param sourceVersionId  일부 엔티티(Context, CodeMapping 등) 가 자식 테이블을 source 에서 재복사할 때 필요.
     *                         필요 없는 엔티티는 무시.
     */
    void apply(DiffEntry entry, Long targetVersionId, Long sourceVersionId);
}
