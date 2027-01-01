package com.daquv.quvi.dto.sl;

import jakarta.validation.constraints.NotBlank;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class SlTableDto {
    @NotBlank
    private String name;
    private String description;
    private String dbName;
    private String schemaName;
    @NotBlank
    private String tableName;
    /**
     * 계약: 소스를 binding 이 아니라 DB Source(DbSource id)로 지목한다 — 서버가 version 의 Universe 로
     * binding 을 푼다. 생성에서만 읽고 수정은 무시한다(좌표 이동은 다른 작업이다). 소스가 하나뿐인
     * Universe 에서는 비워도 되고, 여럿이면 지목이 없을 때 거부된다.
     */
    private Long connectionId;
}
