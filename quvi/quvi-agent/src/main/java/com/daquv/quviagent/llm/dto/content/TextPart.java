package com.daquv.quviagent.llm.dto.content;

import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.ToString;

@Getter
@AllArgsConstructor
@EqualsAndHashCode
@ToString
public class TextPart implements LlmContent {

    private final String text;

    public static TextPart of(String text) {
        return new TextPart(text);
    }
}
