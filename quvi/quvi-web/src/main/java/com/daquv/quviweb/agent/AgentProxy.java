package com.daquv.quviweb.agent;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.daquv.quviweb.requestid.RequestIdFilter;
import com.fasterxml.jackson.databind.ObjectMapper;

import jakarta.annotation.PreDestroy;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Hands one request on a path the agent answers ({@link AgentProxyController}) to the agent and streams its answer back
 * without reading it. The body is never interpreted; a stream is written and flushed as it arrives, and anything that
 * ends the browser's side closes the agent's answer, which cancels that request.
 */
@Component
public class AgentProxy {

    private static final Logger log = LoggerFactory.getLogger(AgentProxy.class);

    private static final String EVENT_STREAM = "text/event-stream";

    /** 64 KB a second — a phone on a weak line. */
    private static final long SLOW_LINE_BYTES_PER_MS = 64;

    private final AgentProxySettings settings;
    private final ObjectMapper json;
    private final HttpClient client;
    private final ScheduledExecutorService watchdogs = Executors.newSingleThreadScheduledExecutor(task -> {
        Thread thread = new Thread(task, "agent-proxy-watchdog");
        thread.setDaemon(true);
        return thread;
    });

    public AgentProxy(AgentProxySettings settings, ObjectMapper json) {
        this.settings = settings;
        this.json = json;
        // HTTP/1.1 only: an upgrade offer to h2c on a plain-http agent address buys nothing for one hop.
        this.client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofMillis(settings.connectTimeoutMs()))
                .build();
        if (settings.agentUrl().isEmpty()) {
            log.warn("quvi.web.agent-url is not set: every /api request will be answered 502");
        }
    }

    @PreDestroy
    void stop() {
        watchdogs.shutdownNow();
    }

    public void forward(HttpServletRequest request, HttpServletResponse response) throws IOException {
        forward(request, response, settings.maxRequestBytes());
    }

    /** As {@link #forward(HttpServletRequest, HttpServletResponse)}, with a body bound of its own for a path that carries a file. */
    public void forward(HttpServletRequest request, HttpServletResponse response, long maxRequestBytes) throws IOException {
        if (settings.agentUrl().isEmpty()) {
            fail(request, response, HttpServletResponse.SC_BAD_GATEWAY, "agent.unreachable", "no agent address is configured", true);
            return;
        }
        if (!isPlainPath(request.getRequestURI())) {
            fail(request, response, HttpServletResponse.SC_NOT_FOUND, "agent.pathInvalid", "no such path", false);
            return;
        }
        long declared = request.getContentLengthLong();
        if (declared > maxRequestBytes) {
            fail(request, response, HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE, "agent.requestTooLarge",
                    "request body exceeds the limit", false);
            return;
        }
        HttpRequest upstreamRequest;
        try {
            upstreamRequest = upstreamRequest(request, declared, maxRequestBytes);
        } catch (IllegalArgumentException e) {
            fail(request, response, HttpServletResponse.SC_BAD_REQUEST, "agent.requestInvalid", "request cannot be forwarded", false);
            return;
        }

        HttpResponse<InputStream> upstream;
        try {
            upstream = client.send(upstreamRequest, HttpResponse.BodyHandlers.ofInputStream());
        } catch (HttpTimeoutException e) {
            fail(request, response, HttpServletResponse.SC_GATEWAY_TIMEOUT, "agent.timeout", "the agent did not answer in time", true);
            return;
        } catch (IOException e) {
            if (causedBy(e, RequestTooLargeException.class)) {
                fail(request, response, HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE, "agent.requestTooLarge",
                        "request body exceeds the limit", false);
            } else {
                log.warn("agent unreachable: {}", e.getClass().getSimpleName());
                fail(request, response, HttpServletResponse.SC_BAD_GATEWAY, "agent.unreachable", "the agent could not be reached", true);
            }
            return;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            fail(request, response, HttpServletResponse.SC_BAD_GATEWAY, "agent.unreachable", "interrupted while waiting for the agent", true);
            return;
        }
        relay(upstream, response);
    }

    // The agent's own server resolves "." and ".." and path parameters, so a path that holds one would leave the prefix this
    // proxy matched and arrive at a door it never forwards (the service-to-service /internal/** among them).
    static boolean isPlainPath(String requestUri) {
        String decoded;
        try {
            decoded = URLDecoder.decode(requestUri.replace("+", "%2B"), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            return false;
        }
        if (decoded.indexOf(';') >= 0 || decoded.indexOf('\\') >= 0 || decoded.indexOf('\0') >= 0) {
            return false;
        }
        for (String segment : decoded.split("/", -1)) {
            if (segment.equals(".") || segment.equals("..")) {
                return false;
            }
        }
        return true;
    }

    private HttpRequest upstreamRequest(HttpServletRequest request, long declared, long maxRequestBytes) throws IOException {
        String query = request.getQueryString();
        URI target = URI.create(settings.agentUrl() + request.getRequestURI() + (query == null ? "" : "?" + query));
        HttpRequest.Builder builder = HttpRequest.newBuilder(target)
                // This clock also runs while the body goes up, so a large file from a slow line gets the time its size takes.
                .timeout(Duration.ofMillis(settings.responseTimeoutMs() + Math.max(0, declared) / SLOW_LINE_BYTES_PER_MS))
                .method(request.getMethod(), body(request, declared, maxRequestBytes));
        Set<String> dropped = AgentProxyHeaders.droppedFromRequest(Collections.list(request.getHeaders("Connection")));
        for (String name : Collections.list(request.getHeaderNames())) {
            if (dropped.contains(name.toLowerCase(Locale.ROOT))) {
                continue;
            }
            for (String value : Collections.list(request.getHeaders(name))) {
                builder.header(name, value);
            }
        }
        String cookies = AgentProxyHeaders.signInCookies(request.getRequestURI(),
                Collections.list(request.getHeaders("Cookie")));
        if (cookies != null) {
            builder.header("Cookie", cookies);
        }
        return builder.build();
    }

    private HttpRequest.BodyPublisher body(HttpServletRequest request, long declared, long maxRequestBytes) throws IOException {
        boolean chunked = request.getHeader("Transfer-Encoding") != null;
        if (declared == 0 || (declared < 0 && !chunked)) {
            return HttpRequest.BodyPublishers.noBody();
        }
        InputStream limited = new LimitedInputStream(request.getInputStream(), maxRequestBytes);
        HttpRequest.BodyPublisher stream = HttpRequest.BodyPublishers.ofInputStream(() -> limited);
        return declared > 0 ? HttpRequest.BodyPublishers.fromPublisher(stream, declared) : stream;
    }

    private void relay(HttpResponse<InputStream> upstream, HttpServletResponse response) throws IOException {
        String contentType = upstream.headers().firstValue("Content-Type").orElse("");
        boolean stream = contentType.toLowerCase(Locale.ROOT).startsWith(EVENT_STREAM);
        long silenceMs = stream ? settings.streamSilenceTimeoutMs() : settings.responseTimeoutMs();

        response.setStatus(upstream.statusCode());
        Set<String> dropped = AgentProxyHeaders.droppedFromResponse(upstream.headers().allValues("Connection"));
        for (Map.Entry<String, List<String>> header : upstream.headers().map().entrySet()) {
            if (!dropped.contains(header.getKey().toLowerCase(Locale.ROOT))) {
                header.getValue().forEach(value -> response.addHeader(header.getKey(), value));
            }
        }
        // A buffering hop in front (nginx's default) would hold the events back; this header tells it not to.
        if (stream && !response.containsHeader("X-Accel-Buffering")) {
            response.setHeader("X-Accel-Buffering", "no");
        }

        try (InputStream in = upstream.body(); Watchdog watchdog = new Watchdog(in, silenceMs)) {
            OutputStream out = response.getOutputStream();
            if (stream) {
                response.flushBuffer();
            }
            byte[] buffer = new byte[8192];
            for (;;) {
                int read;
                try {
                    read = in.read(buffer);
                } catch (IOException e) {
                    // The agent went away or stayed silent too long. The headers are out, so all that is left is to end
                    // the answer; the screen opens the stream again from its last event.
                    log.info("agent answer ended early: {}", watchdog.fired() ? "silent" : e.getClass().getSimpleName());
                    return;
                }
                if (read < 0) {
                    return;
                }
                watchdog.touch();
                out.write(buffer, 0, read);
                if (stream) {
                    out.flush();
                }
            }
        }
        // Leaving here closes `in`, which cancels the request to the agent — also when the write above threw because
        // the browser was gone.
    }

    private void fail(HttpServletRequest request, HttpServletResponse response, int status, String code, String message,
            boolean retryable) throws IOException {
        String errorId = RequestIdFilter.of(request);
        log.warn("agent request not carried: {} {} [error ID: {}]", status, code, errorId);
        if (response.isCommitted()) {
            return;
        }
        response.resetBuffer();
        response.setStatus(status);
        response.setContentType("application/json");
        response.setCharacterEncoding("UTF-8");
        String shown = status >= 500 ? message + " (error ID: " + errorId + ")" : message;
        json.writeValue(response.getOutputStream(),
                Map.of("code", code, "message", shown, "retryable", retryable, "errorId", errorId));
    }

    private static boolean causedBy(Throwable error, Class<? extends Throwable> type) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (type.isInstance(cause)) {
                return true;
            }
        }
        return false;
    }

    /** Closes the agent's answer when nothing has been read from it for the whole limit. */
    private final class Watchdog implements AutoCloseable {

        private final InputStream in;
        private final long limitMs;
        private final AtomicBoolean fired = new AtomicBoolean();
        private volatile long lastReadNanos = System.nanoTime();
        private volatile ScheduledFuture<?> pending;

        Watchdog(InputStream in, long limitMs) {
            this.in = in;
            this.limitMs = limitMs;
            this.pending = limitMs > 0 ? watchdogs.schedule(this::check, limitMs, TimeUnit.MILLISECONDS) : null;
        }

        void touch() {
            lastReadNanos = System.nanoTime();
        }

        boolean fired() {
            return fired.get();
        }

        private void check() {
            long silentMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - lastReadNanos);
            if (silentMs >= limitMs) {
                fired.set(true);
                try {
                    in.close();
                } catch (IOException e) {
                    // the answer is being abandoned either way
                }
            } else {
                pending = watchdogs.schedule(this::check, limitMs - silentMs, TimeUnit.MILLISECONDS);
            }
        }

        @Override
        public void close() {
            ScheduledFuture<?> task = pending;
            if (task != null) {
                task.cancel(false);
            }
        }
    }

    static final class RequestTooLargeException extends IOException {
        private static final long serialVersionUID = 1L;

        RequestTooLargeException() {
            super("request body exceeds the limit");
        }
    }

    private static final class LimitedInputStream extends FilterInputStream {

        private final long limit;
        private long count;

        LimitedInputStream(InputStream in, long limit) {
            super(in);
            this.limit = limit;
        }

        @Override
        public int read() throws IOException {
            int value = super.read();
            if (value >= 0) {
                add(1);
            }
            return value;
        }

        @Override
        public int read(byte[] bytes, int off, int len) throws IOException {
            int read = super.read(bytes, off, len);
            if (read > 0) {
                add(read);
            }
            return read;
        }

        private void add(long bytes) throws IOException {
            count += bytes;
            if (count > limit) {
                throw new RequestTooLargeException();
            }
        }
    }
}
