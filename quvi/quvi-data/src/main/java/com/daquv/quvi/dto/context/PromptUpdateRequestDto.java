package com.daquv.quvi.dto.context;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.List;

@Getter
@Setter
@NoArgsConstructor
public class PromptUpdateRequestDto {
    private String content;
    private String description;
    /**
     * AgentType enum 이름 리스트. null = "변경 없음". empty list = universal 로 명시 reset.
     */
    private List<String> agentTypes;
}
