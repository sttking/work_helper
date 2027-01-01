package com.daquv.quvi.dto.sl;

import jakarta.validation.constraints.NotBlank;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class SlExpressionDto {
    private String name;
    @NotBlank
    private String expr;
    /** null 이면 바꾸지 않는다(생성이면 꺼짐). */
    private Boolean referenceable;

    public SlExpressionDto(String name, String expr) {
        this(name, expr, null);
    }
}
