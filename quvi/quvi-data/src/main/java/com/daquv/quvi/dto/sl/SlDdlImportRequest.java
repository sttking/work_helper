package com.daquv.quvi.dto.sl;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class SlDdlImportRequest {
    @NotNull
    private Long connectionId;
    /** DDL 이 이름을 한정하지 않은 테이블의 자리. 비면 그 소스의 기본값이다. */
    private String schema;
    private String database;
    @NotBlank
    @Size(max = 2_000_000)
    private String ddl;
}
