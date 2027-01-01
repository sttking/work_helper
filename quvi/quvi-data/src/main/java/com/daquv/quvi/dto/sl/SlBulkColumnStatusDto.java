package com.daquv.quvi.dto.sl;

import com.daquv.quvi.entity.ColumnVisibility;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class SlBulkColumnStatusDto {
    /** 계약: 전부 요청 경로의 semantic table 소속이어야 한다 — 하나라도 밖이면 통째로 거절된다. */
    @NotEmpty
    private List<Long> columnIds;
    @NotNull
    private ColumnVisibility visibility;
}
