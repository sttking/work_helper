package com.daquv.quvi.dto.context;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class PromptSearchConditionDto {
    private String promptName;

    public boolean isEmpty() {
        return promptName == null || promptName.isBlank();
    }
}
