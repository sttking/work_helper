package com.daquv.quvi.dto.context;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.List;

@Getter
@Setter
@NoArgsConstructor
public class ResponseFormatUpdateRequestDto {

    private String description;
    private String schema;
    private String status;
    /**
     * AgentType enum 이름 리스트. null = "변경 없음". empty list = universal 로 명시 reset.
     */
    private List<String> agentTypes;
}
