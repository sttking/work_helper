package com.daquv.quviagent.llm.egress;

import java.io.IOException;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * 이름을 다시 풀지 않고 호출자가 준 IP 로만 붙는 HTTPS/1.1 POST 한 번. SNI·hostname 검증·{@code Host} 는 URL 의 이름 그대로고,
 * 응답은 상태와 본문 앞부분만 읽는다. 리다이렉트는 따라가지 않는다(3xx 를 그대로 준다).
 */
// why: java.net.http 는 붙을 IP 를 받지 않고 연결할 때 이름을 다시 푼다 — 주소를 확인한 뒤 DNS 가 바뀌면(rebinding) 확인하지
// 않은 곳에 붙는다. 그 확인이 뜻을 갖는 호출만 이 길을 탄다.
final class PinnedHttpsExchange {

    private static final int DEFAULT_PORT = 443;

    // 읽기 timeout 은 쓰기를 묶지 못한다 — 받는 쪽이 받기를 멈추면 write 가 끝나지 않으므로 전체 한도에서 소켓을 닫는다.
    static final ScheduledExecutorService DEADLINE = Executors.newSingleThreadScheduledExecutor(runnable -> {
        Thread thread = new Thread(runnable, "egress-pinned-deadline");
        thread.setDaemon(true);
        return thread;
    });

    private PinnedHttpsExchange() {
    }

    /** 계약: {@code addresses} 는 앞에서부터 시도하고 연결이 거절되면 다음으로 간다. 비면 {@link UnknownHostException}. */
    static HttpResponse<String> post(SSLSocketFactory tls, URI uri, List<InetAddress> addresses, byte[] body,
            Map<String, String> headers, long totalTimeoutMs, int maxBodyBytes) throws IOException {
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null) {
            throw new IllegalArgumentException("https URL required: " + EgressHttpClient.shown(uri));
        }
        byte[] head = SocketHttpExchange.requestHead("POST", uri, headers, body);
        if (addresses.isEmpty()) {
            throw new UnknownHostException(uri.getHost());
        }
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(totalTimeoutMs);
        int port = uri.getPort() >= 0 ? uri.getPort() : DEFAULT_PORT;
        ConnectException refused = null;
        for (InetAddress address : addresses) {
            Socket raw = new Socket();
            ScheduledFuture<?> guard = DEADLINE.schedule(() -> closeQuietly(raw), remainingMs(deadline), TimeUnit.MILLISECONDS);
            try {
                raw.connect(new InetSocketAddress(address, port), (int) Math.max(1, remainingMs(deadline)));
                try (SSLSocket socket = SocketHttpExchange.tls(tls, raw, uri, true)) {
                    return SocketHttpExchange.exchange(socket, uri, head, body, maxBodyBytes, () -> { });
                }
            } catch (SocketTimeoutException e) {
                throw timeout(uri, totalTimeoutMs);
            } catch (ConnectException e) {
                if (expired(deadline)) throw timeout(uri, totalTimeoutMs);
                refused = e;
            } catch (IOException e) {
                if (expired(deadline)) throw timeout(uri, totalTimeoutMs);
                throw e;
            } finally {
                guard.cancel(false);
                closeQuietly(raw);
            }
        }
        throw refused;
    }

    private static long remainingMs(long deadline) {
        return Math.max(0, TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime()));
    }

    private static boolean expired(long deadline) {
        return System.nanoTime() - deadline >= 0;
    }

    private static HttpTimeoutException timeout(URI uri, long totalTimeoutMs) {
        return new HttpTimeoutException("egress response not complete within " + totalTimeoutMs + "ms: "
                + EgressHttpClient.shown(uri));
    }

    static void closeQuietly(Socket socket) {
        try {
            socket.close();
        } catch (IOException ignored) {
            // 닫는 중의 실패는 볼 것이 없다
        }
    }
}
