package com.daquv.quviagent.mcpregistry;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.UnknownHostException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * 사람이 스스로 등록할 MCP Server 하나를 사내망의 이름 {@value #HOST} 에 세운다 — 다른 패키지의 시험이 {@code @Import} 로 쓴다. 이름 풀이만 바꿔
 * 끼우고, 주소를 보는 문과 HTTP 는 진짜 그대로 지난다.
 */
@TestConfiguration
public class OutsidePersonalServers {

    public static final String HOST = "notes.corp.example";
    public static final String ADDRESS = "http://" + HOST + "/mcp";
    public static final String KEY = "ghp_only-the-person-types-this";

    @Bean(destroyMethod = "stop")
    Handle outsidePersonalServer(PersonalRoutes routes, JdbcTemplate jdbc) throws IOException {
        return new Handle(routes, jdbc);
    }

    public static final class Handle {
        private final HttpServer server;
        private final JdbcTemplate jdbc;
        private final Map<String, String> names = new ConcurrentHashMap<>();
        /** 서버가 받은 {@code Authorization} — 없으면 빈 글. */
        public final List<String> authorizations = new CopyOnWriteArrayList<>();
        public final List<String> called = new CopyOnWriteArrayList<>();
        /** 이 키만 받는다. null 이면 아무것도 묻지 않는다. */
        public volatile String accepts;

        private Handle(PersonalRoutes routes, JdbcTemplate jdbc) throws IOException {
            this.jdbc = jdbc;
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", this::handle);
            server.start();
            routes.network(new PersonalRoutes.Network() {
                @Override
                public InetAddress[] resolve(String host) throws UnknownHostException {
                    String ip = names.get(host);
                    if (ip == null) {
                        throw new UnknownHostException(host);
                    }
                    return new InetAddress[] {InetAddress.getByName(ip)};
                }

                @Override
                public Socket connect(InetAddress address, int port) throws IOException {
                    return new Socket("127.0.0.1", server.getAddress().getPort());
                }
            });
        }

        public void reset() {
            names.clear();
            names.put(HOST, "10.1.2.3");
            authorizations.clear();
            called.clear();
            accepts = null;
            clear();
        }

        /** 이 시험이 남긴 등록과 설정을 지운다. */
        public void clear() {
            jdbc.update("DELETE FROM quring_personal_mcp_server");
            jdbc.update("DELETE FROM quring_deployment_setting WHERE setting_key LIKE 'personalMcpServer.%'");
        }

        public void named(String host, String ip) {
            names.put(host, ip);
        }

        public void setting(String key, String value) {
            jdbc.update("DELETE FROM quring_deployment_setting WHERE setting_key = ?", "personalMcpServer." + key);
            jdbc.update("INSERT INTO quring_deployment_setting (setting_key, setting_value, updated_by, updated_at)"
                    + " VALUES (?, ?, 'admin', ?)", "personalMcpServer." + key, value, Timestamp.from(Instant.now()));
        }

        void stop() {
            server.stop(0);
        }

        private void handle(HttpExchange ex) throws IOException {
            try (ex) {
                String sent = ex.getRequestHeaders().getFirst("Authorization");
                byte[] asked = ex.getRequestBody().readAllBytes();
                if (!ex.getRequestURI().getPath().equals("/mcp")) {
                    ex.sendResponseHeaders(404, -1);
                    return;
                }
                authorizations.add(sent == null ? "" : sent);
                if (accepts != null && !("Bearer " + accepts).equals(sent)) {
                    ex.sendResponseHeaders(401, -1);
                    return;
                }
                JsonNode request = JsonMappers.DEFAULT.readTree(asked);
                Object result = Map.of();
                switch (request.path("method").asText()) {
                    case "tools/list" -> result = Map.of("tools", List.of(tool("read_note", true), tool("write_note", false)));
                    case "tools/call" -> {
                        String name = request.path("params").path("name").asText();
                        called.add(name);
                        result = Map.of("content", List.of(Map.of("type", "text", "text", "served " + name)));
                    }
                    default -> { }
                }
                byte[] body = JsonMappers.DEFAULT.writeValueAsBytes(
                        Map.of("jsonrpc", "2.0", "id", request.path("id"), "result", result));
                ex.getResponseHeaders().add("Content-Type", "application/json");
                ex.sendResponseHeaders(200, body.length);
                try (OutputStream out = ex.getResponseBody()) {
                    out.write(body);
                }
            } catch (UncheckedIOException e) {
                throw e.getCause();
            }
        }

        private static Map<String, Object> tool(String name, boolean readOnly) {
            return Map.of("name", name, "description", name, "inputSchema", Map.of("type", "object"),
                    "annotations", Map.of("readOnlyHint", readOnly));
        }

        /** 저장된 것 가운데 이 글이 그대로 든 칸 — 비밀이 봉인됐는지 본다. */
        public List<String> storedWith(String text) {
            List<String> found = new ArrayList<>();
            jdbc.queryForList("SELECT * FROM quring_personal_mcp_server").forEach(row -> row.forEach((column, value) -> {
                if (String.valueOf(value).contains(text)) {
                    found.add(column);
                }
            }));
            return found;
        }
    }
}
