package com.daquv.quvi.dto.report;

/**
 * 힙 한도를 넘어 저장소에 따로 사는 dataset 행의 좌표. 이 값을 든 {@link DatasetInfo} 의 {@code rawData} 는
 * 전체가 아니라 앞부분이다.
 *
 * @param ref       행이 사는 칸({@code CUSTOM_REPORT_DATA_ROWS} 의 entity_id)
 * @param totalRows 그 칸의 행 수 — 결과의 전체 행 수다
 */
public record StoredRows(String ref, int totalRows) {
}
