package com.daquv.quviagent.store;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** 긴 글을 UTF-8 {@value #MAX_BYTES} 바이트 이하의 조각으로 자른다 — 글자 한가운데서 자르지 않는다. */
public final class TextPieces {

    static final int MAX_BYTES = 4000;

    private TextPieces() {
    }

    public static List<String> split(String text) {
        List<String> pieces = new ArrayList<>();
        if (text == null || text.isEmpty()) {
            return pieces;
        }
        int start = 0;
        int bytes = 0;
        int i = 0;
        while (i < text.length()) {
            int cp = text.codePointAt(i);
            int width = utf8Width(cp);
            if (bytes + width > MAX_BYTES) {
                pieces.add(text.substring(start, i));
                start = i;
                bytes = 0;
            }
            bytes += width;
            i += Character.charCount(cp);
        }
        pieces.add(text.substring(start));
        return pieces;
    }

    private static int utf8Width(int codePoint) {
        if (codePoint < 0x80) {
            return 1;
        }
        if (codePoint < 0x800) {
            return 2;
        }
        return codePoint < 0x10000 ? 3 : 4;
    }

    static int utf8Bytes(String s) {
        return s.getBytes(StandardCharsets.UTF_8).length;
    }
}
