package com.daquv.quvi.dto.dbbrowse;

/**
 * 테이블 비고 저장. {@code universeSourceId}·{@code schema} 가 null 이면 테이블 목록과 같은 기본 좌표로 간다.
 *
 * @param remark 비우면 비고를 지운다
 */
public record TableRemarkRequest(
        Long universeSourceId,
        String schema,
        String table,
        String remark) {
}
