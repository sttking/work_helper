package com.daquv.quviagent.license;

import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.WebSocketHandlerDecorator;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * 열려 있는 WebSocket 의 관문. {@link LicenseGateFilter} 는 연결을 여는 요청만 보므로, 기한을 넘긴 순간 이미 열려 있던 연결은 여기서
 * 거절 문구와 함께 닫는다 — 그 뒤에 온 frame 은 안쪽에 닿지 않는다.
 *
 * <p>계약: WebSocket 을 등록하는 자리는 handler 를 {@link #over} 로 감싼다.
 */
@Slf4j
@Component
public class LicensedSockets {

    private static final long LOOK_MS = 1_000;
    private static final int CLOSE_REASON_MAX_BYTES = 123;

    private final DeploymentLicense license;
    private final Set<WebSocketSession> open = ConcurrentHashMap.newKeySet();
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "licensed-sockets");
        t.setDaemon(true);
        return t;
    });

    @Autowired
    public LicensedSockets(DeploymentLicense license) {
        this(license, LOOK_MS);
    }

    LicensedSockets(DeploymentLicense license, long lookMs) {
        this.license = license;
        timer.scheduleWithFixedDelay(this::look, lookMs, lookMs, TimeUnit.MILLISECONDS);
    }

    @PreDestroy
    void stop() {
        timer.shutdownNow();
    }

    public WebSocketHandler over(WebSocketHandler handler) {
        return new WebSocketHandlerDecorator(handler) {
            @Override
            public void afterConnectionEstablished(WebSocketSession session) throws Exception {
                open.add(session);
                super.afterConnectionEstablished(session);
            }

            @Override
            public void handleMessage(WebSocketSession session, WebSocketMessage<?> message) throws Exception {
                String refusal = license.refusal();
                if (refusal != null) {
                    close(session, refusal);
                    return;
                }
                super.handleMessage(session, message);
            }

            @Override
            public void afterConnectionClosed(WebSocketSession session, CloseStatus status) throws Exception {
                open.remove(session);
                super.afterConnectionClosed(session, status);
            }
        };
    }

    // 말없이 받기만 하는 연결도 닫혀야 하므로 frame 을 기다리지 않는다.
    void look() {
        try {
            String refusal = open.isEmpty() ? null : license.refusal();
            if (refusal != null) {
                open.forEach(session -> close(session, refusal));
            }
        } catch (RuntimeException e) {
            log.warn("License: 열린 연결을 살피지 못했다 — {}", e.toString());
        }
    }

    private static void close(WebSocketSession session, String refusal) {
        try {
            session.close(new CloseStatus(CloseStatus.POLICY_VIOLATION.getCode(), reasonOf(refusal)));
        } catch (IOException | RuntimeException e) {
            // 이미 닫혔다.
        }
    }

    // 닫는 frame 에 들어가는 만큼만, 글자 중간에서 끊지 않는다 — encoder 는 다 들어가지 않는 글자 앞에서 멈춘다.
    private static String reasonOf(String refusal) {
        ByteBuffer cut = ByteBuffer.allocate(CLOSE_REASON_MAX_BYTES);
        StandardCharsets.UTF_8.newEncoder().encode(CharBuffer.wrap(refusal), cut, true);
        return StandardCharsets.UTF_8.decode(cut.flip()).toString();
    }
}
