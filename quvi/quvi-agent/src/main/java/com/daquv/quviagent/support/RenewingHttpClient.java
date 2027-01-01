package com.daquv.quviagent.support;

import java.io.IOException;
import java.net.Authenticator;
import java.net.CookieHandler;
import java.net.ProxySelector;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;

import lombok.extern.slf4j.Slf4j;

/**
 * 오래 쥐는 {@link HttpClient} — 안의 셀렉터 스레드가 죽으면 다음 호출부터 새 클라이언트로 간다. JDK 의 클라이언트는 스레드를 만들지
 * 못한 순간 셀렉터가 끝나고, 자원이 돌아온 뒤에도 모든 호출이 실패한다.
 *
 * <p>계약: 죽음을 만난 그 호출은 실패로 돌려준다 — 이미 나간 요청이었을 수 있어 다시 보내지 않는다.
 */
@Slf4j
public final class RenewingHttpClient extends HttpClient {

    // JDK 가 형을 주지 않아 글로만 알 수 있다.
    private static final String DEAD = "selector manager closed";

    private final Supplier<HttpClient> factory;
    private final AtomicReference<HttpClient> current;

    /** @param factory 부를 때마다 같은 설정의 새 클라이언트를 만든다 */
    public RenewingHttpClient(Supplier<HttpClient> factory) {
        this.factory = factory;
        this.current = new AtomicReference<>(factory.get());
    }

    @Override
    public <T> HttpResponse<T> send(HttpRequest request, HttpResponse.BodyHandler<T> handler)
            throws IOException, InterruptedException {
        HttpClient used = current.get();
        try {
            return used.send(request, handler);
        } catch (IOException e) {
            renewIfDead(used, e);
            throw e;
        }
    }

    @Override
    public <T> CompletableFuture<HttpResponse<T>> sendAsync(HttpRequest request, HttpResponse.BodyHandler<T> handler) {
        HttpClient used = current.get();
        return watched(used, used.sendAsync(request, handler));
    }

    @Override
    public <T> CompletableFuture<HttpResponse<T>> sendAsync(HttpRequest request, HttpResponse.BodyHandler<T> handler,
            HttpResponse.PushPromiseHandler<T> pushes) {
        HttpClient used = current.get();
        return watched(used, used.sendAsync(request, handler, pushes));
    }

    // 바꾼 뒤에 끝을 알린다 — 실패를 본 호출자의 다음 요청이 죽은 클라이언트로 가지 않게. whenComplete 의 future 를 그대로 주지 않는
    // 것은 그것의 cancel 이 요청을 끊지 않기 때문이다.
    private <T> CompletableFuture<T> watched(HttpClient used, CompletableFuture<T> pending) {
        CompletableFuture<T> answer = new CompletableFuture<>() {
            @Override
            public boolean cancel(boolean mayInterrupt) {
                pending.cancel(mayInterrupt);
                return super.cancel(mayInterrupt);
            }
        };
        pending.whenComplete((ok, failure) -> {
            renewIfDead(used, failure);
            if (failure == null) {
                answer.complete(ok);
            } else {
                answer.completeExceptionally(failure);
            }
        });
        return answer;
    }

    private void renewIfDead(HttpClient used, Throwable failure) {
        if (!dead(failure) || current.get() != used) {
            return;
        }
        try {
            if (current.compareAndSet(used, factory.get())) {
                log.warn("[http-client] the client's selector thread had ended; the next request uses a new client");
            }
        } catch (RuntimeException | OutOfMemoryError e) {
            // 아직 스레드가 모자라다 — 죽은 것을 둔 채 다음 실패가 다시 시도한다.
            log.warn("[http-client] a new client could not be made yet: {}", e.toString());
        }
    }

    private static boolean dead(Throwable failure) {
        Throwable t = failure;
        for (int depth = 0; t != null && depth < 10; depth++, t = t.getCause()) {
            // 셀렉터를 끝낸 바로 그 요청은 DEAD 라는 말 없이 이 원인만 싣는다.
            if (t instanceof OutOfMemoryError
                    || t instanceof IOException && t.getMessage() != null && t.getMessage().contains(DEAD)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public Optional<CookieHandler> cookieHandler() {
        return current.get().cookieHandler();
    }

    @Override
    public Optional<Duration> connectTimeout() {
        return current.get().connectTimeout();
    }

    @Override
    public Redirect followRedirects() {
        return current.get().followRedirects();
    }

    @Override
    public Optional<ProxySelector> proxy() {
        return current.get().proxy();
    }

    @Override
    public SSLContext sslContext() {
        return current.get().sslContext();
    }

    @Override
    public SSLParameters sslParameters() {
        return current.get().sslParameters();
    }

    @Override
    public Optional<Authenticator> authenticator() {
        return current.get().authenticator();
    }

    @Override
    public Version version() {
        return current.get().version();
    }

    @Override
    public Optional<Executor> executor() {
        return current.get().executor();
    }

    @Override
    public WebSocket.Builder newWebSocketBuilder() {
        return current.get().newWebSocketBuilder();
    }
}
