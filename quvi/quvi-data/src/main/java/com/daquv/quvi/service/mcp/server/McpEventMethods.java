package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.service.mcpevent.McpEventEvaluator;
import com.daquv.quvi.service.mcpevent.McpEventException;
import com.daquv.quvi.service.mcpevent.McpEventSubscriptions;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * Events 확장({@code io.modelcontextprotocol/events})의 method 다섯 — 데이터 표면에서, session 없는 revision 으로만 낸다. 확장이
 * 그 revision 에만 정의돼 있어서다. 무엇을 허락하고 무엇을 돌려줄지는 {@link McpEventSubscriptions} 가 정하고 여기는 wire 를 싼다.
 *
 * <p>신원은 요청의 access token 이 세운 사람이고, 구독은 그 사람의 것이다. 그 사람의 token 이 실어 온 Request Attribute 를 구독에
 * 옮겨 두어 확인 tick 이 같은 Access Rule 로 돌게 한다.
 */
@Component
@ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
public class McpEventMethods {

    public static final String EXTENSION = "io.modelcontextprotocol/events";

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;

    private final McpEventSubscriptions subscriptions;
    private final boolean enabled;

    public McpEventMethods(McpEventSubscriptions subscriptions,
                           @Value("${quvi.mcp-event.enabled:false}") boolean enabled) {
        this.subscriptions = subscriptions;
        this.enabled = enabled;
    }

    public static boolean isEventMethod(String method) {
        return method != null && method.startsWith("events/");
    }

    /** 이 표면이 확장을 내는가 — 끈 배포와 데이터 표면 밖에서는 {@code events/*} 가 없는 method 다. */
    public boolean serves(McpSurface surface) {
        return enabled && surface.servesData();
    }

    /** {@code server/discover} 의 capabilities 에 얹는 확장 선언 — 목록이 바뀌었다는 알림은 보내지 않는다. */
    public void advertise(ObjectNode extensions) {
        extensions.set(EXTENSION, MAPPER.createObjectNode());
    }

    /**
     * 한 요청의 답 — 셋 중 하나만 있다. {@code stream} 은 {@code events/stream} 의 SSE 응답이다.
     */
    public record Answer(JsonNode result, McpEventException error, SseEmitter stream, boolean unknownMethod) {}

    public Answer handle(String method, JsonNode id, JsonNode params, String userId) {
        String name = params.path("name").asText(null);
        JsonNode arguments = params.get("arguments");
        String cursor = params.path("cursor").isTextual() ? params.get("cursor").asText() : null;
        try {
            switch (method) {
                case "events/list": {
                    ObjectNode result = MAPPER.createObjectNode();
                    result.set("events", subscriptions.list(userId));
                    return new Answer(result, null, null, false);
                }
                case "events/poll": {
                    Integer max = params.path("maxEvents").isInt() ? params.get("maxEvents").asInt() : null;
                    return new Answer(subscriptions.poll(userId, name, arguments, cursor, max,
                            McpEventEvaluator.snapshotOfCurrentAttributes()), null, null, false);
                }
                case "events/stream":
                    return new Answer(null, null, subscriptions.stream(userId, name, arguments, cursor, id,
                            McpEventEvaluator.snapshotOfCurrentAttributes()), false);
                case "events/subscribe": {
                    JsonNode delivery = params.path("delivery");
                    String mode = delivery.path("mode").asText("webhook");
                    // 끈 배포에서는 mode 가 무엇이든 subscribe 가 "webhook 전달 없음" 한 답을 먼저 낸다 — 청한 mode 는 켠 배포에서만 되돌려 준다.
                    if (!"webhook".equals(mode) && subscriptions.clientWebhookOn()) {
                        ObjectNode data = MAPPER.createObjectNode();
                        data.put("feature", "deliveryMode");
                        data.put("value", mode);
                        throw new McpEventException(McpEventException.UNSUPPORTED,
                                "events/subscribe is for webhook delivery; use events/poll or events/stream", data);
                    }
                    Long ttl = params.path("ttlMs").isNumber() ? params.get("ttlMs").asLong() : null;
                    return new Answer(subscriptions.subscribe(userId, name, arguments, delivery.path("url").asText(null),
                            delivery.path("secret").asText(null), cursor, ttl,
                            McpEventEvaluator.snapshotOfCurrentAttributes()), null, null, false);
                }
                case "events/unsubscribe":
                    subscriptions.unsubscribe(userId, name, arguments, params.path("delivery").path("url").asText(null));
                    return new Answer(MAPPER.createObjectNode(), null, null, false);
                default:
                    return new Answer(null, null, null, true);
            }
        } catch (McpEventException e) {
            return new Answer(null, e, null, false);
        }
    }
}
