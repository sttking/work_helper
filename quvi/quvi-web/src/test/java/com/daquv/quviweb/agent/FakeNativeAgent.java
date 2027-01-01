package com.daquv.quviweb.agent;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.web.socket.BinaryMessage;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.web.socket.handler.AbstractWebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;

/**
 * A stand-in agent with the app's socket at {@code /native/relay}: it refuses like the agent does (403 for another origin, 401
 * for a sign-in cookie other than {@code quvi_login=good}), and keeps the frames it got and the headers the handshake carried.
 */
final class FakeNativeAgent implements AutoCloseable {

    final List<String> texts = new CopyOnWriteArrayList<>();
    final List<byte[]> binaries = new CopyOnWriteArrayList<>();
    final List<String> cookies = new CopyOnWriteArrayList<>();
    final List<String> origins = new CopyOnWriteArrayList<>();
    final BlockingQueue<Integer> closed = new LinkedBlockingQueue<>();
    final BlockingQueue<String> closedWhy = new LinkedBlockingQueue<>();
    /** What the sandbox door asked of this agent: the request line's query and the Authorization header. */
    final List<String> netAsked = new CopyOnWriteArrayList<>();
    final List<byte[]> netBinaries = new CopyOnWriteArrayList<>();
    /** The one phone key this agent knows, and what the phone's link asked: query, Authorization, Cookie. */
    static final String PHONE_KEY = "k".repeat(43);
    final List<String> phoneAsked = new CopyOnWriteArrayList<>();
    final BlockingQueue<String> phoneTexts = new LinkedBlockingQueue<>();
    /** What the voice socket says to {@code speak}, after a text: noise, which compression makes no smaller. */
    static final byte[] LONG_SOUND = new byte[24_000];

    static {
        new Random(1).nextBytes(LONG_SOUND);
    }

    private final Link phoneOpen = new Link();
    private final Link open = new Link();
    private final Link netOpen = new Link();
    private final ConfigurableApplicationContext context;

    /** The caller can hear that it is connected before this side is told so; whoever writes first waits for that. */
    private static final class Link {

        private volatile CompletableFuture<WebSocketSession> session = new CompletableFuture<>();

        void comes() {
            session = new CompletableFuture<>();
        }

        void stands(WebSocketSession opened) {
            session.complete(opened);
        }

        WebSocketSession now() {
            return session.copy().orTimeout(10, TimeUnit.SECONDS).join();
        }
    }

    FakeNativeAgent() {
        AbstractWebSocketHandler handler = new AbstractWebSocketHandler() {
            @Override
            public void afterConnectionEstablished(WebSocketSession session) {
                session.setTextMessageSizeLimit(1024 * 1024);
                open.stands(session);
            }

            @Override
            protected void handleTextMessage(WebSocketSession session, TextMessage message) {
                texts.add(message.getPayload());
            }

            @Override
            protected void handleBinaryMessage(WebSocketSession session, BinaryMessage message) {
                byte[] bytes = new byte[message.getPayload().remaining()];
                message.getPayload().get(bytes);
                binaries.add(bytes);
            }

            @Override
            public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
                closedWhy.add(String.valueOf(status.getReason()));
                closed.add(status.getCode());
            }
        };
        HandshakeInterceptor gate = new HandshakeInterceptor() {
            @Override
            public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response, WebSocketHandler h,
                                           Map<String, Object> attributes) {
                String cookie = request.getHeaders().getFirst("Cookie");
                String origin = request.getHeaders().getFirst("Origin");
                cookies.add(String.valueOf(cookie));
                origins.add(String.valueOf(origin));
                if (!"https://quring.example".equals(origin)) {
                    response.setStatusCode(HttpStatus.FORBIDDEN);
                    return false;
                }
                if (!"quvi_login=good".equals(cookie)) {
                    response.setStatusCode(HttpStatus.UNAUTHORIZED);
                    return false;
                }
                open.comes();
                return true;
            }

            @Override
            public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response, WebSocketHandler h, Exception e) {
            }
        };
        AbstractWebSocketHandler netHandler = new AbstractWebSocketHandler() {
            @Override
            public void afterConnectionEstablished(WebSocketSession session) {
                netOpen.stands(session);
            }

            @Override
            protected void handleBinaryMessage(WebSocketSession session, BinaryMessage message) {
                byte[] bytes = new byte[message.getPayload().remaining()];
                message.getPayload().get(bytes);
                netBinaries.add(bytes);
            }
        };
        HandshakeInterceptor netGate = new HandshakeInterceptor() {
            @Override
            public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response, WebSocketHandler h,
                                           Map<String, Object> attributes) {
                netAsked.add(request.getURI().getRawQuery() + " | " + request.getHeaders().getFirst("Authorization"));
                String refusal = null;
                if (!"Bearer good".equals(request.getHeaders().getFirst("Authorization"))) {
                    response.setStatusCode(HttpStatus.UNAUTHORIZED);
                    refusal = "this token does not carry the network";
                } else if (String.valueOf(request.getURI().getRawQuery()).matches(".*host=(example\\.com|refuse\\.invalid).*")) {
                    response.setStatusCode(HttpStatus.FORBIDDEN);
                    refusal = "public addresses do not go through the PC";
                }
                if (refusal == null) {
                    netOpen.comes();
                    return true;
                }
                try {
                    response.getHeaders().add("Content-Type", "text/plain; charset=utf-8");
                    response.getBody().write((refusal + "\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
                } catch (IOException e) {
                    // The status is what matters.
                }
                return false;
            }

            @Override
            public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response, WebSocketHandler h, Exception e) {
            }
        };
        AbstractWebSocketHandler phoneHandler = new AbstractWebSocketHandler() {
            @Override
            public void afterConnectionEstablished(WebSocketSession session) {
                phoneOpen.stands(session);
            }

            @Override
            protected void handleTextMessage(WebSocketSession session, TextMessage message) {
                phoneTexts.add(message.getPayload());
            }
        };
        HandshakeInterceptor phoneGate = new HandshakeInterceptor() {
            @Override
            public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response, WebSocketHandler h,
                                           Map<String, Object> attributes) {
                String key = request.getHeaders().getFirst("Authorization");
                phoneAsked.add(request.getURI().getRawQuery() + " | " + key + " | " + request.getHeaders().getFirst("Cookie"));
                if (("Bearer " + PHONE_KEY).equals(key)) {
                    phoneOpen.comes();
                    return true;
                }
                response.setStatusCode(HttpStatus.UNAUTHORIZED);
                return false;
            }

            @Override
            public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response, WebSocketHandler h, Exception e) {
            }
        };
        AbstractWebSocketHandler voiceHandler = new AbstractWebSocketHandler() {
            @Override
            protected void handleTextMessage(WebSocketSession session, TextMessage message) throws IOException {
                if ("bye".equals(message.getPayload())) {
                    session.close(CloseStatus.NORMAL);
                    return;
                }
                if ("speak".equals(message.getPayload())) {
                    session.sendMessage(new TextMessage("words"));
                    session.sendMessage(new BinaryMessage(LONG_SOUND));
                    return;
                }
                session.sendMessage(new TextMessage("cookie=" + session.getHandshakeHeaders().getFirst("Cookie") + " "
                        + message.getPayload()));
            }

            @Override
            protected void handleBinaryMessage(WebSocketSession session, BinaryMessage message) throws IOException {
                session.sendMessage(message);
            }
        };
        context = new SpringApplicationBuilder(Config.class)
                .properties("server.port=0", "spring.main.banner-mode=off")
                .initializers(c -> {
                    c.getBeanFactory().registerSingleton("fakeNativeHandler", handler);
                    c.getBeanFactory().registerSingleton("fakeNativeGate", gate);
                    c.getBeanFactory().registerSingleton("fakeNetHandler", netHandler);
                    c.getBeanFactory().registerSingleton("fakeNetGate", netGate);
                    c.getBeanFactory().registerSingleton("fakePhoneHandler", phoneHandler);
                    c.getBeanFactory().registerSingleton("fakePhoneGate", phoneGate);
                    c.getBeanFactory().registerSingleton("fakeVoiceHandler", voiceHandler);
                })
                .run();
    }

    String url() {
        return "http://127.0.0.1:" + ((ServletWebServerApplicationContext) context).getWebServer().getPort();
    }

    void say(String text) throws IOException {
        open.now().sendMessage(new TextMessage(text));
    }

    void sayBytes(byte[] bytes) throws IOException {
        open.now().sendMessage(new BinaryMessage(bytes));
    }

    void netSayBytes(byte[] bytes) throws IOException {
        netOpen.now().sendMessage(new BinaryMessage(bytes));
    }

    void netHangUp() throws IOException {
        netOpen.now().close(CloseStatus.NORMAL);
    }

    void phoneSay(String text) throws IOException {
        phoneOpen.now().sendMessage(new TextMessage(text));
    }

    void phoneHangUp(int code) throws IOException {
        phoneOpen.now().close(new CloseStatus(code));
    }

    void hangUp() throws IOException {
        open.now().close(CloseStatus.NORMAL);
    }

    @Override
    public void close() {
        context.close();
    }

    @Configuration
    @EnableAutoConfiguration
    @EnableWebSocket
    static class Config implements WebSocketConfigurer {

        private final ApplicationContext context;

        // The main application's scan finds this class too; there the stand-in's beans do not exist and nothing is registered.
        Config(ApplicationContext context) {
            this.context = context;
        }

        @Override
        public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
            if (context.containsBean("fakeNativeHandler")) {
                registry.addHandler((AbstractWebSocketHandler) context.getBean("fakeNativeHandler"), "/native/relay")
                        .addInterceptors((HandshakeInterceptor) context.getBean("fakeNativeGate")).setAllowedOriginPatterns("*");
                registry.addHandler((AbstractWebSocketHandler) context.getBean("fakeNetHandler"), "/net-relay")
                        .addInterceptors((HandshakeInterceptor) context.getBean("fakeNetGate")).setAllowedOriginPatterns("*");
                registry.addHandler((AbstractWebSocketHandler) context.getBean("fakePhoneHandler"), "/native/phone")
                        .addInterceptors((HandshakeInterceptor) context.getBean("fakePhoneGate")).setAllowedOriginPatterns("*");
                registry.addHandler((AbstractWebSocketHandler) context.getBean("fakeVoiceHandler"), "/api/voice");
            }
        }
    }
}
