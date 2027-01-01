package com.daquv.quvi.dto.context;

import jakarta.validation.constraints.NotBlank;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.List;

@Getter
@Setter
@NoArgsConstructor
public class PromptCreateRequestDto {
    @NotBlank(message = "프롬프트명은 필수입니다")
    private String promptName;
    private String description;
    private String content;
    private List<String> agentTypes;
}
