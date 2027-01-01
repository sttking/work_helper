package com.daquv.quvi.dto.report;

import java.util.Map;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.daquv.quvi.entity.MaskFormat;
import com.daquv.quvi.dto.query.ColumnHeader;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * Report dataset rows의 page-fetch 응답.
 * iframe 내부 fetch override 가 /api/datasets/dataset_N 호출 시 이 DTO 로 응답되며,
 * totalRows > size 인 경우 fetch override 가 page=1, 2, ... 추가 호출로 자동 concat.
 *
 * <p><b>wire 포맷(캐리어)</b>: {@code columns}(헤더) + {@code rows}(positional 배열).
 * web_quvi {@code canvas-iframe.js} 가
 * {@code columns}+{@code rows} 를 sandbox 용 row-object 로 reshape 한다 —
 * {@code rows.map(arr => Object.fromEntries(columns.map((c,i)=>[c.name, arr[i]])))}.
 * 0행이어도 {@code columns} 는 살아 있다(저장 포맷이 0행 스키마를 보존).
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ReportDatasetPageDto {
    private Long reportId;
    private int datasetIdx;
    private String label;
    private String columnMetadata;
    private int page;
    private int size;
    private int totalRows;
    /** 캐리어 헤더(컬럼명 + 소스 타입). 0행이어도 산다. */
    private List<ColumnHeader> columns;
    /** positional 행 — 각 행은 {@code columns.size()} 길이의 배열. */
    private List<Object[]> rows;
    /** 이 행을 낸 문장에 실제로 들어간 Access Rule 의 사용자용 사본({@code AccessDisclosure}). 셰이핑이 없으면 null */
    private List<Map<String, Object>> accessRules;

    /** 저장된 컬럼 판정 — 사람에게 내는 자리가 이것으로 {@link #rows} 를 가린다. wire 로는 나가지 않는다. */
    @JsonIgnore
    private Map<Integer, MaskFormat> operatorMask;
    @JsonIgnore
    private Map<Integer, MaskFormat> userMask;
}
