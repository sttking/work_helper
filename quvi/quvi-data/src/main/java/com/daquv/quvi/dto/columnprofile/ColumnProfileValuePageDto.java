package com.daquv.quvi.dto.columnprofile;

import java.util.List;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** 값 화면의 한 페이지 — 빈도 내림차순. {@code total} 은 검색어에 걸린 값의 수다. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ColumnProfileValuePageDto {

    private List<ColumnProfileValueDto> items;
    private long total;
    private int page;
    private int size;
}
