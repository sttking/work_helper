package com.daquv.quviweb.agent;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicInteger;

import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.web.socket.handler.TextWebSocketHandler;

/** A stand-in agent with a socket at {@code /api/ws}: it keeps the frames it got and says what it is told to. */
final class FakeSocketAgent implements AutoCloseable {

    final List<String> received = new CopyOnWriteArrayList<>();
    final BlockingQueue<Integer> closed = new LinkedBlockingQueue<>();
    final AtomicInteger opened = new AtomicInteger();
    private volatile WebSocketSession open;
    private final ConfigurableApplicationContext context;

    FakeSocketAgent() {
        TextWebSocketHandler handler = new TextWebSocketHandler() {
            @Override
            public void afterConnectionEstablished(WebSocketSession session) {
                open = session;
                opened.incrementAndGet();
            }

            @Override
            protected void handleTextMessage(WebSocketSession session, TextMessage message) {
                received.add(message.getPayload());
            }

            @Override
            public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
                closed.add(status.getCode());
            }
        };
        context = new SpringApplicationBuilder(Config.class)
                .properties("server.port=0", "spring.main.banner-mode=off")
                .initializers(c -> c.getBeanFactory().registerSingleton("fakeAgentSocket", handler))
                .run();
    }

    String url() {
        return "http://127.0.0.1:" + ((ServletWebServerApplicationContext) context).getWebServer().getPort();
    }

    void say(String text) throws IOException {
        open.sendMessage(new TextMessage(text));
    }

    void hangUp() throws IOException {
        open.close(CloseStatus.NORMAL);
    }

    @Override
    public void close() {
        context.close();
    }

    @Configuration
    @EnableAutoConfiguration
    @EnableWebSocket
    static class Config implements WebSocketConfigurer {

        private final TextWebSocketHandler handler;

        Config(TextWebSocketHandler fakeAgentSocket) {
            this.handler = fakeAgentSocket;
        }

        @Override
        public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
            registry.addHandler(handler, "/api/ws");
        }
    }
}
