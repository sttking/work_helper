package com.daquv.quvi.dto.dbbrowse;

import java.util.List;

/**
 * 자동완성 컬럼 후보. 요청한 테이블 중 카탈로그에 없거나 Access Rule 이 통째로 막은 것은 빠진 채로 온다 —
 * 편집 중인 문장의 오타 하나로 나머지 테이블의 후보까지 잃지 않게 하려고 거부하지 않는다.
 */
public record CompletionColumnsDto(List<TableColumns> tables) {

    public record TableColumns(String table, String schema, List<Column> columns) {
    }

    /**
     * @param numeric 카탈로그 타입을 서버가 판정한 숫자 여부 — 화면이 {@code type} 을 정규식으로 다시 추측하면
     *   {@code POINT} 가 {@code int} 에 걸리는 식으로 결과 표의 판정과 갈린다.
     */
    public record Column(String name, String type, String comment, boolean numeric) {
    }
}
