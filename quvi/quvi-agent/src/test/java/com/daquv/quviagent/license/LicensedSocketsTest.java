package com.daquv.quviagent.license;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 기한이 지나기 전에 열린 WebSocket 도 기한이 지나면 거절 문구와 함께 닫히고, 그 뒤에 온 frame 은 안쪽에 닿지
 *          않는다. 모든 WebSocket 은 이 관문을 지나 등록된다 — 휴대폰 연결만 {@code PhoneLinks} 가 스스로 License 를 묻고 놓는다.
 *
 * Rule: DEP-D23
 */
class LicensedSocketsTest {

    private static final String REFUSAL = "License 가 2027-12-31 에 만료됐습니다(Acme) — 새 License 를 .env 의 QUVI_LICENSE 에 넣고 재기동하세요.";
    private static final Pattern UNGATED = Pattern.compile("\\.addHandler\\((?!licensed\\.over\\()");

    private final DeploymentLicense license = mock(DeploymentLicense.class);
    private final LicensedSockets sockets = new LicensedSockets(license, 3_600_000);
    private final List<String> reached = new ArrayList<>();
    private final List<CloseStatus> closed = new ArrayList<>();
    private final WebSocketHandler handler = sockets.over(new TextWebSocketHandler() {
        @Override
        protected void handleTextMessage(WebSocketSession session, TextMessage message) {
            reached.add(message.getPayload());
        }
    });

    @AfterEach
    void stop() {
        sockets.stop();
    }

    @Test
    void aFrameOnAConnectionOpenedBeforeTheLastDayEndedIsNotServedAfterIt() throws Exception {
        WebSocketSession session = opened();
        handler.handleMessage(session, new TextMessage("before"));
        when(license.refusal()).thenReturn(REFUSAL);

        handler.handleMessage(session, new TextMessage("after"));

        assertThat(reached).containsExactly("before");
        assertThat(closed).singleElement().satisfies(LicensedSocketsTest::saysTheRefusal);
    }

    @Test
    void aConnectionThatOnlyListensIsClosedToo() throws Exception {
        opened();
        sockets.look();
        assertThat(closed).as("while serving").isEmpty();
        when(license.refusal()).thenReturn(REFUSAL);

        sockets.look();

        assertThat(closed).singleElement().satisfies(LicensedSocketsTest::saysTheRefusal);
    }

    @Test
    void everyWebSocketIsRegisteredBehindTheGate() throws IOException {
        TreeSet<String> ungated = new TreeSet<>();
        try (Stream<Path> files = Files.walk(Path.of("src", "main", "java"))) {
            for (Path file : (Iterable<Path>) files.filter(p -> p.toString().endsWith(".java"))::iterator) {
                if (UNGATED.matcher(Files.readString(file)).find()) {
                    ungated.add(file.getFileName().toString());
                }
            }
        }
        assertThat(ungated).containsExactly("PushConfig.java");
    }

    private static void saysTheRefusal(CloseStatus status) {
        assertThat(status.getCode()).isEqualTo(1008);
        assertThat(status.getReason()).isNotBlank();
        assertThat(REFUSAL).startsWith(status.getReason());
        assertThat(status.getReason().getBytes(StandardCharsets.UTF_8).length).isLessThanOrEqualTo(123);
    }

    private WebSocketSession opened() throws Exception {
        WebSocketSession session = mock(WebSocketSession.class);
        doAnswer(call -> closed.add(call.getArgument(0))).when(session).close(any());
        handler.afterConnectionEstablished(session);
        return session;
    }
}
