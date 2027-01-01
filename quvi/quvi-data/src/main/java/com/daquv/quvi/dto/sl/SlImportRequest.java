package com.daquv.quvi.dto.sl;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;
import java.util.Map;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class SlImportRequest {
    @NotNull
    private Long connectionId;
    @NotEmpty
    private List<String> tableNames;
    private String schema;
    private String database;
    /**
     * tableName → comment. 화면이 목록 불러오기에서 이미 받은 값을 실어 보낸다 — 있으면 미리보기·가져오기가
     * comment 를 얻으려고 DB 를 다시 조회하지 않는다. null 이면 서버가 조회한다. 항목이 없는 테이블은 comment 없음.
     */
    private Map<String, String> tableComments;

    public SlImportRequest(Long connectionId, List<String> tableNames, String schema, String database) {
        this(connectionId, tableNames, schema, database, null);
    }
}
