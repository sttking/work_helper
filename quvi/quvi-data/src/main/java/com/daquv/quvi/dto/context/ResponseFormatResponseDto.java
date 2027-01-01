package com.daquv.quvi.dto.context;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.List;

@Getter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ResponseFormatResponseDto {

    private Long id;
    private String formatName;
    private String description;
    private String schema;
    private String status;
    private List<String> agentTypes;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
