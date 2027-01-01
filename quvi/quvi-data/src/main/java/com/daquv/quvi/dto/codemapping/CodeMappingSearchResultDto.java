package com.daquv.quvi.dto.codemapping;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CodeMappingSearchResultDto {

    private int rank;
    private String name;
    private Object codeValue;
    private double score;
}
