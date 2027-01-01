package com.daquv.quviagent.support;

import java.nio.charset.StandardCharsets;
import java.util.Optional;

/** 사람이 화면에 걸 그림으로 받는 것 — PNG·JPEG·WebP·SVG·ICO. 이름이 아니라 내용으로 가린다. */
public final class Pictures {

    public static final int MAX_BYTES = 1024 * 1024;

    private Pictures() {
    }

    public static boolean fits(byte[] b) {
        return b != null && b.length > 0 && b.length <= MAX_BYTES;
    }

    /** @return 확장자. 받는 그림이 아니면 비어 있다 */
    public static Optional<String> type(byte[] b) {
        String head = new String(b, 0, Math.min(b.length, 1024), StandardCharsets.ISO_8859_1);
        if (head.startsWith("\u0089PNG\r\n")) {
            return Optional.of("png");
        }
        if (head.startsWith("\u00ff\u00d8\u00ff")) {
            return Optional.of("jpg");
        }
        if (head.startsWith("RIFF") && head.startsWith("WEBP", 8)) {
            return Optional.of("webp");
        }
        if (head.startsWith("\0\0\1\0")) {
            return Optional.of("ico");
        }
        boolean markup = head.stripLeading().startsWith("<") || head.startsWith("\u00ef\u00bb\u00bf<");
        return markup && head.contains("<svg") ? Optional.of("svg") : Optional.empty();
    }

    /** @param type {@link #type} 이 낸 확장자 */
    public static String mediaType(String type) {
        return switch (type) {
            case "png" -> "image/png";
            case "jpg" -> "image/jpeg";
            case "webp" -> "image/webp";
            case "svg" -> "image/svg+xml";
            default -> "image/x-icon";
        };
    }
}
