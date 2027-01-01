package com.daquv.quvi.dto.report;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class ReportFolderAssignRequest {
    /** null·빈 값이면 폴더에서 뺀다. */
    private String folderId;
    /** 옮긴 뒤의 보고서 순서 전부. null 이면 순서는 그대로다 — 폴더 메뉴로 옮길 때는 자리를 고르지 않는다. */
    private List<Long> reportIds;
}
