package com.daquv.quvi.dto.context;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
public class ToolUpdateRequestDto {

    private String toolName;
    private String description;
    private String parameters;
    private String status;
}
