package com.daquv.quviweb.logship;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;

import com.fasterxml.jackson.databind.ObjectMapper;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;

/**
 * Pushes the lines waiting in {@link LogShipQueue} to quring-agent's {@code POST /internal/logs/ingest} in batches, on a timer.
 * Auth is the key the two quring servers share (Bearer) — nothing of quvi-data's.
 *
 * <p>Best effort: a batch that cannot be sent is dropped and no request waits for this road. Sending it again would feed the
 * failure's own log lines back into the queue.
 */
@Component
public class LogPusher {

    private static final Logger log = LoggerFactory.getLogger(LogPusher.class);

    private static final String INGEST_PATH = "/internal/logs/ingest";
    private static final ObjectMapper JSON = new ObjectMapper();

    private final LogShipSettings settings;
    private final HttpClient client;
    private ScheduledExecutorService executor;
    // The failure warning is written once when the outage starts — one every 5 seconds would refill the queue it came from.
    private volatile boolean failing;

    public LogPusher(LogShipSettings settings) {
        this.settings = settings;
        this.client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(settings.pushTimeout()).build();
        if (!settings.enabled()) {
            log.info("Log shipping to quring-agent disabled — set quvi.web.agent-url and log-ship.key to enable");
        }
    }

    @PostConstruct
    void start() {
        if (!settings.enabled()) {
            return;
        }
        executor = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "log-ship");
            t.setDaemon(true);
            return t;
        });
        executor.scheduleWithFixedDelay(this::flushQuietly, settings.interval().toMillis(),
                settings.interval().toMillis(), TimeUnit.MILLISECONDS);
    }

    @PreDestroy
    void stop() {
        if (executor == null) {
            return;
        }
        executor.shutdownNow();
        // The last lines before going down are the most valuable — try once more.
        flushQuietly();
    }

    private void flushQuietly() {
        try {
            flush();
        } catch (RuntimeException e) {
            // A periodic task that ends with an exception never runs again — swallow it; send failures are handled in push.
        }
    }

    // When more than one batch is waiting the same tick keeps sending: one batch per tick would fill the queue, and drop new
    // lines, at any volume above batch-size / interval. A tick holds the thread for at most twice one push's limit.
    void flush() {
        long deadline = System.nanoTime() + settings.pushTimeout().toNanos();
        List<String> batch = new ArrayList<>();
        do {
            batch.clear();
            LogShipQueue.drainTo(batch, settings.batchSize());
            // After drainTo, so the queue has room — before it, a full queue would drop this warning too.
            long dropped = LogShipQueue.drainDropped();
            if (dropped > 0) {
                log.warn("Log ship queue full — {} lines dropped since last flush", dropped);
            }
            if (batch.isEmpty() || !push(batch)) {
                return;
            }
        } while (batch.size() == settings.batchSize() && System.nanoTime() < deadline);
    }

    private boolean push(List<String> batch) {
        try {
            String body = JSON.writeValueAsString(Map.of("lines", batch));
            HttpRequest request = HttpRequest.newBuilder(URI.create(settings.url() + INGEST_PATH))
                    .timeout(settings.pushTimeout())
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + settings.key())
                    .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                    .POST(HttpRequest.BodyPublishers.ofString(body)).build();
            HttpResponse<Void> response = client.send(request, HttpResponse.BodyHandlers.discarding());
            if (response.statusCode() / 100 != 2) {
                throw new IOException("HTTP " + response.statusCode());
            }
            if (failing) {
                failing = false;
                log.info("Log shipping to quring-agent is back");
            }
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } catch (IOException | RuntimeException e) {
            if (!failing) {
                failing = true;
                // The exception text can carry the address, so only its kind is written — the key is never written.
                log.warn("Log ship to quring-agent failed ({} lines dropped): {}", batch.size(), e.getClass().getSimpleName());
            }
            return false;
        }
    }
}
