package com.daquv.quvi.dto.trace;

import java.util.List;

/**
 * 한 발화가 실제로 내놓은 것 — 시도한 SQL 전부(실패 포함, 시도 순서)와 사용자가 받은 답변.
 *
 * <p>계약: 항목의 {@code rows} 는 <b>미리보기</b>라 {@code rowCount} 와 길이가 다르다. {@code rowCount} 가 null 이면
 * 행이 남지 않은 항목이다(실패·행이 없는 설정). 이 형식 이전의 turn 은 {@code sqls} 가 빈다.
 *
 * <p>셀은 문자열로 굳혀 보내되 DB NULL 은 {@code null} 로 남긴다.
 */
public record TraceResultDto(String finalAnswer, List<Item> sqls) {

    public record Item(int index, String sql, boolean documentIndex, String loadName, Error error,
                       Integer rowCount, List<Column> columns, List<List<String>> rows) {
    }

    public record Error(String code, String message) {
    }

    /** {@code label} 은 라벨 단계의 산물이라 비어 있을 수 있다 — 그때 화면이 쓰는 건 {@code name}. */
    public record Column(String name, String label) {
    }
}
