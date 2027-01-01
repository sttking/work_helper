package com.daquv.quvi.dto.agent.content;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** 자연어 텍스트 part (finalAnswer · 되묻는 글 등). web_quvi {@code TextContent} 와 동형. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public final class TextPart implements ContentPart {

    @Builder.Default
    private String dataType = "text";
    private String text;

    public static TextPart of(String text) {
        return TextPart.builder().dataType("text").text(text).build();
    }

    @Override
    public String getDataType() {
        return dataType;
    }
}
