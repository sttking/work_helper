package com.daquv.quvi.service.workspace.shell;

import java.util.ArrayList;
import java.util.List;

/** 줄 단위 처리의 공통 조각. 줄 끝은 {@code \n} 하나만 — {@code \r} 은 줄의 일부로 남는다(GNU 와 같다). */
final class ShellText {

    private static final int BINARY_SNIFF = 8192;

    private ShellText() {}

    static boolean binary(byte[] bytes) {
        for (int i = 0, n = Math.min(bytes.length, BINARY_SNIFF); i < n; i++) {
            if (bytes[i] == 0) return true;
        }
        return false;
    }

    /** @param newlineAtEnd 마지막 줄이 줄바꿈으로 끝났는지 — 빈 글이면 true */
    record Lines(List<String> lines, boolean newlineAtEnd) {}

    static Lines lines(String text) {
        List<String> lines = new ArrayList<>();
        int start = 0;
        int n = text.length();
        while (start < n) {
            int nl = text.indexOf('\n', start);
            if (nl < 0) {
                lines.add(text.substring(start));
                return new Lines(lines, false);
            }
            lines.add(text.substring(start, nl));
            start = nl + 1;
        }
        return new Lines(lines, true);
    }

    /** 각 줄이 시작하는 글자 위치. 빈 글이면 빈 배열. */
    static int[] lineStarts(String text) {
        int count = 0;
        int n = text.length();
        for (int i = 0; i < n; i++) {
            if (text.charAt(i) == '\n' && i + 1 < n) count++;
        }
        if (n == 0) return new int[0];
        int[] starts = new int[count + 1];
        int k = 1;
        for (int i = 0; i < n; i++) {
            if (text.charAt(i) == '\n' && i + 1 < n) starts[k++] = i + 1;
        }
        return starts;
    }

    /** 앞에서 {@code count} 번째 코드 포인트의 글자 위치(넘으면 길이). 서로게이트 쌍을 가르지 않는다. */
    static int codePointOffset(String text, long count) {
        int i = 0;
        int n = text.length();
        for (long c = 0; c < count && i < n; c++) {
            i += Character.charCount(text.codePointAt(i));
        }
        return i;
    }
}
