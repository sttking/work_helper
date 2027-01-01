package com.daquv.quviagent.mcp;

import java.util.Locale;

import com.fasterxml.jackson.databind.JsonNode;

/** MCP {@code CallToolResult} 를 글로 읽는다 — 바이너리(base64)는 글에 싣지 않는다. */
public final class McpResultText {

    private McpResultText() {
    }

    /**
     * text 블록은 이어 붙이고, 글이 없는 블록(image·audio·blob)은 크기만 적은 자리표시로 적는다. 글이 하나도 없으면 {@code structuredContent}
     * 가 먼저다.
     *
     * @return 읽을 것이 하나도 없으면 null
     */
    public static String of(JsonNode result) {
        JsonNode content = result.path("content");
        StringBuilder sb = new StringBuilder();
        boolean hasText = false;
        if (content.isArray()) {
            for (JsonNode block : content) {
                String text = blockText(block);
                if (text != null) {
                    hasText = true;
                } else {
                    text = blockMarker(block);
                }
                if (sb.length() > 0) {
                    sb.append('\n');
                }
                sb.append(text);
            }
        }
        if (hasText) {
            return sb.toString();
        }
        JsonNode structured = result.get("structuredContent");
        if (structured != null && !structured.isNull()) {
            return structured.toString();
        }
        return sb.length() > 0 ? sb.toString() : null;
    }

    private static String blockText(JsonNode block) {
        String text = block.path("text").asText(null);
        return text != null ? text : block.path("resource").path("text").asText(null);
    }

    private static String blockMarker(JsonNode block) {
        String type = block.path("type").asText("unknown").toUpperCase(Locale.ROOT);
        JsonNode resource = block.path("resource");
        String base64 = block.path("data").asText(resource.path("blob").asText(null));
        String mimeType = block.path("mimeType").asText(resource.path("mimeType").asText(null));
        if (base64 != null) {
            long chars = base64.chars().filter(c -> c != '=' && !Character.isWhitespace(c)).count();
            return "[" + type + " " + (mimeType == null ? "unknown" : mimeType) + ", " + chars * 3 / 4 + " bytes]";
        }
        String uri = block.path("uri").asText(resource.path("uri").asText(null));
        return uri == null ? "[" + type + "]" : "[" + type + " " + uri + "]";
    }
}
