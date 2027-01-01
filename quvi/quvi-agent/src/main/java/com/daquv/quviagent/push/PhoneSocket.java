package com.daquv.quviagent.push;

import java.io.IOException;
import java.util.Map;
import java.util.Optional;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;
import org.springframework.web.util.UriComponentsBuilder;

import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * 휴대폰 앱의 연결. 앱이 지닌 열쇠({@code Authorization: Bearer})로만 연다 — 앱의 로그인 쿠키는 쉬는 한도로 끝나므로 주머니 속에서는 쓸 수 없다.
 * 열쇠로 할 수 있는 것은 이 연결 하나뿐이고, 여기로는 종류와 주소만 나간다. 브라우저의 페이지는 이 header 를 붙일 수 없어 {@code Origin} 을 보지 않는다.
 *
 * <p>계약: 등록이 없거나 계정이 막혔으면 401 이다 — 앱은 사람이 다시 열 때까지 그만둔다. 서버가 지금 답할 수 없는 것은 401 로 답하지 않는다.
 */
final class PhoneSocket extends TextWebSocketHandler implements HandshakeInterceptor {

    static final String PATH = "/native/phone";
    private static final String PHONE = "quring.phone";
    private static final String EVERY = "quring.phone.every";
    private static final String LINK = "quring.phone.link";
    private static final int DEFAULT_EVERY_S = 240;
    private static final int MAX_FRAME_CHARS = 1024;
    private static final int SEND_TIME_LIMIT_MS = 10_000;
    private static final int SEND_BUFFER_LIMIT_BYTES = 256 * 1024;

    private final PhoneStore store;
    private final PhoneLinks links;
    private final java.util.function.Predicate<String> usable;

    PhoneSocket(PhoneStore store, PhoneLinks links, java.util.function.Predicate<String> usable) {
        this.store = store;
        this.links = links;
        this.usable = usable;
    }

    @Override
    public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response, WebSocketHandler handler,
                                   Map<String, Object> attributes) {
        String given = request.getHeaders().getFirst(HttpHeaders.AUTHORIZATION);
        Optional<PhoneStore.Phone> phone = given == null || !given.startsWith("Bearer ") ? Optional.empty()
                : store.byKey(given.substring("Bearer ".length()).strip()).filter(p -> usable.test(p.person()));
        if (phone.isEmpty()) {
            response.setStatusCode(HttpStatus.UNAUTHORIZED);
            return false;
        }
        attributes.put(PHONE, phone.get());
        attributes.put(EVERY, everyIn(request));
        return true;
    }

    private static int everyIn(ServerHttpRequest request) {
        try {
            String every = UriComponentsBuilder.fromUri(request.getURI()).build().getQueryParams().getFirst("every");
            return every == null ? DEFAULT_EVERY_S : Integer.parseInt(every);
        } catch (IllegalArgumentException e) {
            return DEFAULT_EVERY_S;
        }
    }

    @Override
    public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response, WebSocketHandler handler, Exception exception) {
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession raw) {
        raw.setTextMessageSizeLimit(MAX_FRAME_CHARS);
        WebSocketSession session = new ConcurrentWebSocketSessionDecorator(raw, SEND_TIME_LIMIT_MS, SEND_BUFFER_LIMIT_BYTES);
        raw.getAttributes().put(LINK, links.add((PhoneStore.Phone) raw.getAttributes().get(PHONE), session,
                (Integer) raw.getAttributes().get(EVERY)));
    }

    @Override
    protected void handleTextMessage(WebSocketSession raw, TextMessage frame) throws IOException {
        if (!(raw.getAttributes().get(LINK) instanceof PhoneLinks.Link link)) {
            return;
        }
        JsonNode message;
        try {
            message = JsonMappers.DEFAULT.readTree(frame.getPayload());
        } catch (IOException e) {
            raw.close(CloseStatus.BAD_DATA);
            return;
        }
        String outcome = message.path("outcome").asText("");
        if ("received".equals(message.path("type").asText()) && (Phones.SHOWN.equals(outcome)
                || Phones.IN_FRONT.equals(outcome) || Phones.NOT_ALLOWED.equals(outcome))) {
            links.received(link, message.path("id").asText(""), outcome);
        } else {
            links.heard(link);
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession raw, CloseStatus status) {
        if (raw.getAttributes().get(LINK) instanceof PhoneLinks.Link link) {
            links.remove(link);
        }
    }

    @Override
    public void handleTransportError(WebSocketSession raw, Throwable error) {
        afterConnectionClosed(raw, CloseStatus.SERVER_ERROR);
    }
}
