package com.daquv.quvi.dto.sl;

/**
 * {@code /semantic-layer/manifest-for-sql} 의 반환 범위.
 *
 * <ul>
 *   <li>{@code MINIMAL} — SQL 이 참조한 semantic table 만 (기본값). 각 semantic table 은 INCLUDED semantic column 전체를 유지.</li>
 *   <li>{@code RELATED} — 참조 semantic table + 1-hop join 이웃 semantic table. 추가로 전역 catalog 요약을 함께 반환.</li>
 *   <li>{@code FULL} — 전체 semantic layer.</li>
 * </ul>
 *
 * <p>어느 범위든 선택된 semantic table 의 semantic column 은 컬럼 단위로 더 잘라내지 않는다 — column 단계 retrieval
 * 미적용 invariant 와 정합하며, 잘못 쓴 컬럼을 형제 컬럼으로
 * 고치는 use-case 를 위해 semantic table 단위 폭만 좁힌다.
 */
public enum SemanticScope {
    MINIMAL,
    RELATED,
    FULL
}
