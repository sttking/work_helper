package com.daquv.quviagent.mcp;

import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * 구독 하나가 듣는 알림 스트림(SSE) — 한 줄씩 비동기로 받아 구독마다 스레드를 물지 않는다.
 *
 * <p>함정: 요청에 timeout 을 걸지 않는다 — 스트림은 몇 분이고 조용할 수 있다. 여는 데 걸리는 때만 {@link #open} 이 잰다.
 */
final class NotificationStream implements McpClient.Subscription {

    private static final String ACKNOWLEDGED = "notifications/subscriptions/acknowledged";
    private static final String UPDATED = "notifications/resources/updated";
    private static final String CANCELLED = "notifications/cancelled";
    // 알림 하나의 상한 — 알림은 주소만 든다.
    private static final int MAX_EVENT_CHARS = 1024 * 1024;

    private final String uri;
    private final String listenId;
    private final McpClient.Updates updates;
    private final CompletableFuture<Void> opened = new CompletableFuture<>();
    private final AtomicBoolean ended = new AtomicBoolean();
    private volatile Flow.Subscription lines;
    private volatile CompletableFuture<HttpResponse<Void>> exchange;

    /** @param listenId {@code subscriptions/listen} 요청의 id — 서버의 받아들임을 기다린다. null 이면 스트림이 열린 것으로 충분하다 */
    NotificationStream(String uri, String listenId, McpClient.Updates updates) {
        this.uri = uri;
        this.listenId = listenId;
        this.updates = updates;
    }

    /** @throws McpClientException {@code within} 안에 열리지 않았거나 서버가 받아들이지 않았다 */
    void open(HttpClient http, HttpRequest request, Duration within) {
        exchange = http.sendAsync(request, info -> {
            String type = info.headers().firstValue("Content-Type").orElse("");
            if (info.statusCode() != 200 || !type.startsWith("text/event-stream")) {
                fail(info.statusCode() == 200 || info.statusCode() == 405
                        ? new McpClientException("the server offers no notification stream")
                        : new McpClientException("the server refused the subscription (status=" + info.statusCode() + ")")
                                .withHttpStatus(info.statusCode()));
                return HttpResponse.BodySubscribers.replacing(null);
            }
            if (listenId == null) {
                opened.complete(null);
            }
            return HttpResponse.BodySubscribers.fromLineSubscriber(new Lines());
        });
        exchange.whenComplete((done, error) -> end(error == null ? "the server closed the notification stream"
                : "the notification stream broke: " + error.getMessage(), error));
        try {
            opened.get(within.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            close();
            Thread.currentThread().interrupt();
            throw new McpClientException("the subscription was interrupted", e);
        } catch (TimeoutException e) {
            close();
            throw new McpClientException("the server did not acknowledge the subscription within " + within.toSeconds()
                    + " seconds", e);
        } catch (ExecutionException e) {
            close();
            throw e.getCause() instanceof McpClientException refused ? refused
                    : new McpClientException("the subscription failed: " + e.getCause().getMessage(), e.getCause());
        }
    }

    @Override
    public void close() {
        ended.set(true);
        stop();
    }

    private void stop() {
        Flow.Subscription current = lines;
        if (current != null) {
            current.cancel();
        }
        CompletableFuture<HttpResponse<Void>> running = exchange;
        if (running != null) {
            running.cancel(true);
        }
    }

    private void fail(McpClientException reason) {
        ended.set(true);
        opened.completeExceptionally(reason);
    }

    // 열리기 전의 끝은 open 이 던지는 실패이고, 열린 뒤의 끝만 듣는 쪽에 알린다.
    private void end(String reason) {
        end(reason, null);
    }

    // 여는 쪽이 cause 로 서버에 닿지 못했는지를 가른다(McpEndpoints#unreached).
    private void end(String reason, Throwable cause) {
        if (!ended.compareAndSet(false, true)) {
            return;
        }
        if (!opened.completeExceptionally(new McpClientException(reason, cause))) {
            updates.closed(reason);
        }
    }

    private void event(String data) {
        JsonNode message;
        try {
            message = JsonMappers.DEFAULT.readTree(data);
        } catch (JsonProcessingException e) {
            return;
        }
        String method = message.path("method").asText("");
        JsonNode params = message.path("params");
        if (UPDATED.equals(method)) {
            // 알림의 uri 는 구독한 자원의 아래 자원일 수도 있다 — 이 스트림의 구독은 하나라 가리지 않는다.
            if (!ended.get()) {
                updates.updated();
            }
        } else if (ACKNOWLEDGED.equals(method)) {
            for (JsonNode honored : params.path("notifications").path("resourceSubscriptions")) {
                if (uri.equals(honored.asText())) {
                    opened.complete(null);
                    return;
                }
            }
            fail(new McpClientException("the server did not accept a subscription to " + uri));
            stop();
        } else if (listenId != null && (CANCELLED.equals(method) && listenId.equals(params.path("requestId").asText())
                || method.isEmpty() && listenId.equals(message.path("id").asText()))) {
            JsonNode error = message.path("error");
            end(error.isObject() ? "the server refused the subscription: " + error.path("message").asText("")
                    : "the server ended the subscription");
            stop();
        }
    }

    private final class Lines implements Flow.Subscriber<String> {

        private final StringBuilder data = new StringBuilder();

        @Override
        public void onSubscribe(Flow.Subscription subscription) {
            lines = subscription;
            if (ended.get()) {
                subscription.cancel();
                return;
            }
            subscription.request(Long.MAX_VALUE);
        }

        @Override
        public void onNext(String line) {
            if (line.isEmpty()) {
                if (data.length() > 0) {
                    String whole = data.toString();
                    data.setLength(0);
                    event(whole);
                }
            } else if (line.startsWith("data:")) {
                if (data.length() + line.length() > MAX_EVENT_CHARS) {
                    end("the server sent a notification that is too large");
                    stop();
                    return;
                }
                if (data.length() > 0) {
                    data.append('\n');
                }
                data.append(line.substring("data:".length()).trim());
            }
        }

        @Override
        public void onError(Throwable error) {
            end("the notification stream broke: " + error.getMessage());
        }

        @Override
        public void onComplete() {
            end("the server closed the notification stream");
        }
    }
}
