package com.daquv.quviagent.runtime.tool.webpage;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpServer;

/**
 * 시험의 공개 웹 — 이름은 여기 적은 주소로 풀리고, 그 주소로 붙는 연결은 이 JVM 의 서버로 간다. 주소를 확인하는 코드는 실제 것이다.
 */
public final class LocalWeb implements AutoCloseable {

    public static final String PUBLIC = "93.184.215.14";

    /**
     * 제한 시간을 보는 시험은 여기 없다. 서버와 읽는 쪽이 같은 JVM 이라 GC 로 멈춘 시간도 제한에 들어가므로, 그 멈춤보다 넉넉히 길게 둔다.
     */
    private static final int LIMIT_MS = 60_000;

    /** 확인을 지나 실제로 붙은 주소들. */
    public final List<String> connected = new CopyOnWriteArrayList<>();
    public final List<String> resolved = new CopyOnWriteArrayList<>();
    public final List<Headers> requests = new CopyOnWriteArrayList<>();
    private final Map<String, String[]> names = new ConcurrentHashMap<>();
    private final HttpServer server;

    public LocalWeb() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.start();
        name("site.example", PUBLIC);
    }

    public LocalWeb name(String host, String... addresses) {
        names.put(host, addresses);
        return this;
    }

    public LocalWeb page(String path, int status, Map<String, String> headers, byte[] body) {
        server.createContext(path, exchange -> {
            requests.add(exchange.getRequestHeaders());
            headers.forEach((k, v) -> exchange.getResponseHeaders().add(k, v));
            exchange.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        return this;
    }

    public LocalWeb html(String path, String html) {
        return page(path, 200, Map.of("Content-Type", "text/html; charset=utf-8"), html.getBytes(StandardCharsets.UTF_8));
    }

    public LocalWeb redirect(String path, String location) {
        return page(path, 302, Map.of("Location", location, "Set-Cookie", "session=1"), new byte[0]);
    }

    public WebPages pages(int maxBytes) {
        return new WebPages(LIMIT_MS, maxBytes, host -> {
            resolved.add(host);
            String[] addresses = names.get(host);
            if (addresses == null) {
                if (!host.matches("[0-9.]+|.*:.*")) {
                    throw new UnknownHostException(host);
                }
                return InetAddress.getAllByName(host);
            }
            InetAddress[] out = new InetAddress[addresses.length];
            for (int i = 0; i < out.length; i++) {
                out[i] = InetAddress.getByName(addresses[i]);
            }
            return out;
        }, (address, port, timeoutMs) -> {
            connected.add(address.getHostAddress());
            return new Socket(InetAddress.getLoopbackAddress(), server.getAddress().getPort());
        });
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
