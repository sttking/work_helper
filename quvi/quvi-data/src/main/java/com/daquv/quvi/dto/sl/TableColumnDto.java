package com.daquv.quvi.dto.sl;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TableColumnDto {
    private String columnName;
    private String dataType;
    private String mappedType;
    private Integer ordinalPosition;
}
