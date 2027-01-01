package com.daquv.quvi.dto.columnprofile;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ColumnProfileValueDto {

    private String itemValue;
    private Long frequency;
}
