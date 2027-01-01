package com.daquv.quvi.dto.tool;

import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.ToString;

@Getter
@AllArgsConstructor
@EqualsAndHashCode
@ToString
public class TextPart implements MessageContent {

    private final String text;

    public static TextPart of(String text) {
        return new TextPart(text);
    }
}
