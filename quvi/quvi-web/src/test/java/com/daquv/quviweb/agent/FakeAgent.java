package com.daquv.quviweb.agent;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/** A stand-in agent: what it received is kept, and what it sends is slow on purpose. */
final class FakeAgent implements AutoCloseable {

    final HttpServer server;
    final AtomicReference<Map<String, String>> receivedHeaders = new AtomicReference<>();
    final AtomicReference<String> receivedRequestLine = new AtomicReference<>();
    final AtomicReference<String> receivedBody = new AtomicReference<>();
    /** What {@code GET /api/settings} answers, how long it waits first, and what it was asked. */
    volatile int settingsStatus = 200;
    volatile String settingsBody = "{\"settings\":{},\"applied\":{\"language\":\"ko\",\"theme\":\"light\"}}";
    volatile long settingsDelayMs = 0;
    final AtomicInteger settingsCalls = new AtomicInteger();
    final AtomicReference<Map<String, String>> settingsHeaders = new AtomicReference<>();
    /** What {@code GET /api/apps} answers and what it was asked; {@code GET /api/app-bundles/<hash>} answers from {@link #bundles}. */
    volatile int appsStatus = 200;
    volatile String appsBody = "{\"items\":[]}";
    /** How long the app list, the person's marks and the person's roles each wait before they answer. */
    volatile long appsDelayMs = 0;
    volatile long personDelayMs = 0;
    volatile long meDelayMs = 0;
    final AtomicInteger appsCalls = new AtomicInteger();
    final AtomicReference<Map<String, String>> appsHeaders = new AtomicReference<>();
    final AtomicReference<String> appsRequestLine = new AtomicReference<>();
    final AtomicReference<String> appsRequestBody = new AtomicReference<>();
    final Map<String, String> bundles = new java.util.concurrent.ConcurrentHashMap<>();
    final AtomicInteger bundleCalls = new AtomicInteger();
    final AtomicReference<Map<String, String>> bundleHeaders = new AtomicReference<>();
    /** What {@code GET /api/app-person} answers and what it was asked. */
    volatile int personStatus = 200;
    volatile String personBody = "{\"userId\":\"person-1\",\"starred\":null,\"marks\":[],\"picked\":[],\"folders\":[]}";
    final AtomicInteger personCalls = new AtomicInteger();
    final AtomicReference<Map<String, String>> personHeaders = new AtomicReference<>();
    final AtomicReference<String> personRequestLine = new AtomicReference<>();
    /** What {@code GET /api/me} answers and what it was asked. */
    volatile int meStatus = 200;
    volatile String meBody = "{\"id\":\"person-1\",\"name\":\"Person One\",\"roles\":[]}";
    final AtomicInteger meCalls = new AtomicInteger();
    final AtomicReference<Map<String, String>> meHeaders = new AtomicReference<>();
    /** Every request whose path names the agent's service-to-service door, wherever the proxy sent it. */
    final java.util.List<String> internalRequests = new java.util.concurrent.CopyOnWriteArrayList<>();
    /** Counted down when a write to the browser's side of an open stream fails — the proxy cancelled. */
    final CountDownLatch streamCancelled = new CountDownLatch(1);
    /** The stream sends its second event only after this is counted down. */
    final CountDownLatch releaseSecondEvent = new CountDownLatch(1);

    FakeAgent() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newCachedThreadPool());
        server.createContext("/api/echo", this::echo);
        server.createContext("/api/sessions/", this::echo);
        server.createContext("/api/auth/", this::echo);
        server.createContext("/api/mcp-oauth/", this::echo);
        server.createContext("/api/native/login-code", this::echo);
        server.createContext("/oauth/", this::echo);
        server.createContext("/mcp/quring", this::echo);
        server.createContext("/ui-probe-accounts", this::echo);
        server.createContext("/ui-probe-entry", this::uiProbeEntry);
        server.createContext("/.well-known/", this::echo);
        server.createContext("/scim/v2", this::scim);
        server.createContext("/native/versions", this::echo);
        server.createContext("/native/update/", this::echo);
        server.createContext("/native/download/", this::echo);
        server.createContext("/native/session", this::echo);
        server.createContext("/native/browser", this::echo);
        server.createContext("/native/remote/", this::echo);
        server.createContext("/relay/", this::echo);
        server.createContext("/api/settings", this::settings);
        server.createContext("/api/apps", this::apps);
        server.createContext("/api/app-person", this::person);
        server.createContext("/api/app-pins", this::echo);
        server.createContext("/api/app-hides", this::echo);
        server.createContext("/api/app-folders", this::echo);
        server.createContext("/api/app-stars", this::echo);
        server.createContext("/api/me", this::me);
        server.createContext("/api/app-bundles/", this::appBundle);
        server.createContext("/api/canvas-frames/", this::canvasFrame);
        server.createContext("/api/slow-stream", this::slowStream);
        server.createContext("/api/ping-stream", this::pingStream);
        server.createContext("/api/silent-stream", this::silentStream);
        server.createContext("/api/slow-headers", this::slowHeaders);
        server.createContext("/", this::stray);
        server.start();
    }

    String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    // What no other context takes — kept only when it reaches for the service-to-service door, which must not arrive through the proxy.
    private void stray(HttpExchange exchange) throws IOException {
        String line = exchange.getRequestMethod() + " " + exchange.getRequestURI();
        if (line.toLowerCase(Locale.ROOT).contains("internal")) {
            internalRequests.add(line);
        }
        exchange.getRequestBody().readAllBytes();
        exchange.sendResponseHeaders(404, -1);
        exchange.close();
    }

    private void echo(HttpExchange exchange) throws IOException {
        Map<String, String> headers = new TreeMap<>();
        exchange.getRequestHeaders().forEach((name, values) -> headers.put(name.toLowerCase(Locale.ROOT), String.join(",", values)));
        receivedHeaders.set(headers);
        receivedRequestLine.set(exchange.getRequestMethod() + " " + exchange.getRequestURI());
        receivedBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.getResponseHeaders().add("Proxy-Authenticate", "Basic");
        exchange.getResponseHeaders().add("Keep-Alive", "timeout=5");
        exchange.getResponseHeaders().add("X-Agent", "yes");
        byte[] body = "{\"ok\":true}".getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(201, body.length);
        exchange.getResponseBody().write(body);
        exchange.close();
    }

    // The SCIM door answers in SCIM's own media type, with the body it was sent, so a test sees both come back untouched.
    private void scim(HttpExchange exchange) throws IOException {
        receivedHeaders.set(headersOf(exchange));
        receivedRequestLine.set(exchange.getRequestMethod() + " " + exchange.getRequestURI());
        String sent = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        receivedBody.set(sent);
        exchange.getResponseHeaders().add("Content-Type", "application/scim+json");
        byte[] body = sent.getBytes(StandardCharsets.UTF_8);
        if ("DELETE".equals(exchange.getRequestMethod()) || body.length == 0) {
            exchange.sendResponseHeaders(204, -1);
        } else {
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
        }
        exchange.close();
    }

    // The screen-check entry answers with a redirect and a sign-in cookie; what it was sent is kept like echo does.
    private void uiProbeEntry(HttpExchange exchange) throws IOException {
        Map<String, String> headers = new TreeMap<>();
        exchange.getRequestHeaders().forEach((name, values) -> headers.put(name.toLowerCase(Locale.ROOT), String.join(",", values)));
        receivedHeaders.set(headers);
        receivedRequestLine.set(exchange.getRequestMethod() + " " + exchange.getRequestURI());
        exchange.getResponseHeaders().add("Location", "/");
        exchange.getResponseHeaders().add("Set-Cookie", "quvi_login=qls.abc.def; Path=/api; HttpOnly");
        exchange.sendResponseHeaders(302, -1);
        exchange.close();
    }

    private void settings(HttpExchange exchange) throws IOException {
        settingsCalls.incrementAndGet();
        Map<String, String> headers = new TreeMap<>();
        exchange.getRequestHeaders().forEach((name, values) -> headers.put(name.toLowerCase(Locale.ROOT), String.join(",", values)));
        settingsHeaders.set(headers);
        try {
            Thread.sleep(settingsDelayMs);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        byte[] body = settingsBody.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(settingsStatus, body.length);
        exchange.getResponseBody().write(body);
        exchange.close();
    }

    private void apps(HttpExchange exchange) throws IOException {
        appsCalls.incrementAndGet();
        appsHeaders.set(headersOf(exchange));
        appsRequestLine.set(exchange.getRequestMethod() + " " + exchange.getRequestURI());
        appsRequestBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
        pause(appsDelayMs);
        reply(exchange, appsStatus, appsBody);
    }

    private void person(HttpExchange exchange) throws IOException {
        personCalls.incrementAndGet();
        personHeaders.set(headersOf(exchange));
        personRequestLine.set(exchange.getRequestMethod() + " " + exchange.getRequestURI());
        pause(personDelayMs);
        reply(exchange, personStatus, personBody);
    }

    private void me(HttpExchange exchange) throws IOException {
        meCalls.incrementAndGet();
        meHeaders.set(headersOf(exchange));
        pause(meDelayMs);
        reply(exchange, meStatus, meBody);
    }

    private void appBundle(HttpExchange exchange) throws IOException {
        bundleCalls.incrementAndGet();
        bundleHeaders.set(headersOf(exchange));
        String hash = exchange.getRequestURI().getPath().substring("/api/app-bundles/".length());
        String body = bundles.get(hash);
        // What a real agent adds to a bundle, so a test sees that none of it reaches the browser.
        exchange.getResponseHeaders().add("Cache-Control", "public, max-age=31536000, immutable");
        exchange.getResponseHeaders().add("Content-Security-Policy", "default-src *");
        exchange.getResponseHeaders().add("Set-Cookie", "agent=1");
        reply(exchange, body == null ? 404 : 200, body == null ? "{\"code\":\"app.notFound\"}" : body);
    }

    private void canvasFrame(HttpExchange exchange) throws IOException {
        exchange.getResponseHeaders().add("Content-Security-Policy", "sandbox allow-scripts; default-src 'none'");
        exchange.getResponseHeaders().add("Content-Type", "text/html;charset=UTF-8");
        reply(exchange, 200, "<html><script>run()</script></html>");
    }

    private static Map<String, String> headersOf(HttpExchange exchange) {
        Map<String, String> headers = new TreeMap<>();
        exchange.getRequestHeaders().forEach((name, values) -> headers.put(name.toLowerCase(Locale.ROOT), String.join(",", values)));
        return headers;
    }

    private static void pause(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void reply(HttpExchange exchange, int status, String text) throws IOException {
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        byte[] body = text.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, body.length);
        exchange.getResponseBody().write(body);
        exchange.close();
    }

    private void slowStream(HttpExchange exchange) throws IOException {
        sseHeaders(exchange);
        OutputStream out = exchange.getResponseBody();
        write(out, "id: 1\ndata: first\n\n");
        try {
            releaseSecondEvent.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        write(out, "id: 2\ndata: second\n\n");
        exchange.close();
    }

    private void pingStream(HttpExchange exchange) throws IOException {
        sseHeaders(exchange);
        OutputStream out = exchange.getResponseBody();
        try {
            for (;;) {
                write(out, "event: ping\ndata: {}\n\n");
                Thread.sleep(20);
            }
        } catch (IOException e) {
            streamCancelled.countDown();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            exchange.close();
        }
    }

    private void silentStream(HttpExchange exchange) throws IOException {
        sseHeaders(exchange);
        write(exchange.getResponseBody(), "id: 1\ndata: only\n\n");
        try {
            Thread.sleep(30_000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        exchange.close();
    }

    private void slowHeaders(HttpExchange exchange) throws IOException {
        try {
            Thread.sleep(3_000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        exchange.sendResponseHeaders(200, -1);
        exchange.close();
    }

    private static void sseHeaders(HttpExchange exchange) throws IOException {
        exchange.getResponseHeaders().add("Content-Type", "text/event-stream");
        exchange.sendResponseHeaders(200, 0);
    }

    private static void write(OutputStream out, String text) throws IOException {
        out.write(text.getBytes(StandardCharsets.UTF_8));
        out.flush();
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
