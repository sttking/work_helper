package com.daquv.quvi.service.mcp.server;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 이 표면이 도구의 화면으로 내는 MCP Apps 자원({@code ui://}) — {@code resources/list}·{@code resources/read} 가 이 목록을 그대로 낸다.
 * 본문은 바깥 자원을 하나도 부르지 않는 HTML 한 장이다(host 의 CSP 가 기본으로 막고, 에어갭 배포도 있다).
 *
 * <p>계약: 화면은 사람·데이터와 무관한 정적 본문이다 — 사람마다 다른 것은 화면이 도구를 불러 받는다.
 */
public final class McpUiResources {

    public static final String MIME = "text/html;profile=mcp-app";

    public record Entry(String uri, String name, String description, String path) {
    }

    public static final List<Entry> ALL = List.of(
            new Entry(McpDataResponseTool.UI_URI, "data-response", "The card a MakeDataResponse result is shown in",
                    "/mcp/ui/data-response.html"),
            new Entry(McpShapedSqlTool.UI_URI, "shaped-sql",
                    "The statement a SQL sends to the database with the person's Access Rules applied, read-only",
                    "/mcp/ui/shaped-sql.html"),
            new Entry(McpTablePreviewTool.UI_URI, "table-preview",
                    "One page of a table's rows as the person, sortable and read on page by page, read-only",
                    "/mcp/ui/table-preview.html"));

    private static final Map<String, String> BODIES = new ConcurrentHashMap<>();

    private McpUiResources() {
    }

    public static Optional<Entry> find(String uri) {
        return ALL.stream().filter(e -> e.uri().equals(uri)).findFirst();
    }

    public static String body(Entry entry) {
        return BODIES.computeIfAbsent(entry.uri(), uri -> {
            try (InputStream in = McpUiResources.class.getResourceAsStream(entry.path())) {
                if (in == null) {
                    throw new IllegalStateException(entry.path() + " is missing from the build");
                }
                return new String(in.readAllBytes(), StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
    }
}
