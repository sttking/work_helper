package com.daquv.quvi.dto.savedsql;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class FormatFieldDefinition {
    private String name;
    private String description;
    private String exampleValue;
}
